package com.guardrail.service.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.guardrail.core.data.ApiPolicySource
import com.guardrail.core.data.AuthSessionManager
import com.guardrail.core.data.DeviceIdentityStore
import com.guardrail.core.data.HeartbeatCoordinator
import com.guardrail.core.data.HeartbeatSignal
import com.guardrail.core.data.PolicyRefreshOutcome
import com.guardrail.core.data.PolicyUpdater
import com.guardrail.core.data.ProtectionApi
import com.guardrail.core.policy.PolicyRuntime
import dagger.hilt.android.AndroidEntryPoint
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * DNS-only VPN. It owns the TUN descriptor, forwards valid A/AAAA queries over
 * protected UDP/TCP sockets, and never installs a default route.
 *
 * M4 has no approved filtering policy. A healthy tunnel therefore reports
 * DEGRADED with a pass-through reason, never PROTECTED.
 */
@AndroidEntryPoint
class GuardrailVpnService : VpnService() {

    @Inject
    lateinit var monitor: LocalProtectionMonitor

    @Inject
    lateinit var heartbeat: HeartbeatCoordinator

    @Inject
    lateinit var protectionApi: ProtectionApi

    @Inject
    lateinit var sessions: AuthSessionManager

    @Inject
    lateinit var identityStore: DeviceIdentityStore

    private val random = SecureRandom()
    private var heartbeatScope: CoroutineScope? = null
    private val writeLock = Any()
    private val flows = ConcurrentHashMap<String, TcpFlow>()

    @Volatile
    private var running = false
    @Volatile
    private var readerAlive = false
    @Volatile
    private var tun: ParcelFileDescriptor? = null
    @Volatile
    private var tunOut: FileOutputStream? = null
    private var dnsProxy: DnsProxy? = null
    @Volatile
    private var policyRuntime: PolicyRuntime? = null
    @Volatile
    private var policyUpdater: PolicyUpdater? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var tunnelThread: Thread? = null
    private var watchdogThread: Thread? = null
    private var lastHealthCheckAt = 0L
    private var lastReportedAt = 0L
    @Volatile
    private var healthInFlight = false
    @Volatile
    private var healthGeneration = 0L
    private var lastReportedHealth: Boolean? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopProtection()
                return START_NOT_STICKY
            }
            ACTION_CHECK -> {
                if (running) {
                    requestHealthCheck()
                } else {
                    monitor.stopped()
                }
                return START_NOT_STICKY
            }
        }

        if (!running) {
            promoteToForeground()
            if (!startTunnel()) {
                return START_NOT_STICKY
            }
        } else {
            requestHealthCheck()
        }
        return START_STICKY
    }

    private fun promoteToForeground(): Boolean {
        return try {
            startForeground(NOTIFICATION_ID, buildNotification())
            true
        } catch (failure: Throwable) {
            Log.e(TAG, "foreground_start_failed", failure)
            monitor.permissionDenied()
            stopSelf()
            false
        }
    }

    @Synchronized
    private fun startTunnel(): Boolean {
        if (prepare(this) != null) {
            monitor.permissionDenied()
            removeForeground()
            stopSelf()
            return false
        }
        running = true
        healthGeneration += 1
        healthInFlight = false
        lastHealthCheckAt = 0L
        lastReportedAt = 0L
        lastReportedHealth = null
        monitor.starting(foreground = true, sessionId = healthGeneration)
        val generation = healthGeneration
        tunnelThread = Thread({ establishTunnel(generation) }, "guardrail-tun").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun establishTunnel(generation: Long) {
        if (policyRuntime == null) {
            policyRuntime = PolicyHost.create(applicationContext)
        }
        val pfd = try {
            val builder = Builder()
                .setSession("Guardrail DNS-only")
                .setMtu(1500)
                .addAddress(TUN_ADDRESS_V4, 32)
                .addRoute(DNS_ADDRESS_V4, 32)
                .addDnsServer(DNS_ADDRESS_V4)
                .addAddress(TUN_ADDRESS_V6, 128)
                .addRoute(DNS_ADDRESS_V6, 128)
                .addDnsServer(DNS_ADDRESS_V6)
                .setBlocking(true)
            builder.establish()
        } catch (failure: Throwable) {
            Log.e(TAG, "tunnel_establish_failed", failure)
            null
        }

        if (pfd == null) {
            failClosed()
            return
        }
        if (!attachTunnel(pfd, generation)) {
            closeQuietly(pfd)
            return
        }

        if (!hasPhysicalNetwork()) {
            monitor.networkUnavailable(sessionId = generation)
        }

        synchronized(this) {
            if (!running || generation != healthGeneration) return
            Thread({ readTunnel(pfd) }, "guardrail-tun-reader").apply {
                isDaemon = true
                start()
            }
            startWatchdog(generation)
            registerNetworkCallback(generation)
        }
        requestHealthCheck()
        startHeartbeatReporting()
        startPolicyUpdates(generation)
    }

    /**
     * Fetches the signed policy on a schedule while the tunnel runs. Without a
     * shipped keyring there is no runtime and nothing to update. Stopping (in
     * [cleanup]) never clears the active policy.
     */
    @Synchronized
    private fun startPolicyUpdates(generation: Long) {
        if (!running || generation != healthGeneration || policyUpdater != null) return
        val runtime = policyRuntime ?: return
        policyUpdater = PolicyUpdater(
            source = ApiPolicySource(protectionApi, sessions, identityStore),
            runtime = runtime,
            allowedHosts = PolicyHost.ARTIFACT_HOSTS,
            onInstalled = { onPolicyInstalled(generation) },
            // Fixed codes only; no URL, domain or token is ever logged.
            onEvent = { outcome, reason ->
                if (outcome == PolicyRefreshOutcome.INSTALLED || reason == null) {
                    Log.i(TAG, "policy_update:${outcome.name.lowercase()}")
                } else {
                    Log.w(TAG, "policy_update:${outcome.name.lowercase()}:$reason")
                }
            },
        ).also { it.start() }
    }

    /** A new verified policy may change PROTECTED: publish fresh evidence now. */
    @Synchronized
    private fun onPolicyInstalled(generation: Long) {
        if (!running || generation != healthGeneration) return
        lastReportedHealth = null
        requestHealthCheck()
    }

    private fun startHeartbeatReporting() {
        if (heartbeatScope != null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        heartbeatScope = scope
        heartbeat.start(::currentHeartbeatSignal)
        scope.launch {
            monitor.status
                .drop(1)
                .distinctUntilChangedBy {
                    listOf(it.state, it.reason, it.healthFreshness, it.serviceActive, it.tunnelOwned)
                }
                .collect { heartbeat.requestImmediate() }
        }
    }

    private fun stopHeartbeatReporting(sendFinalDisabled: Boolean) {
        heartbeatScope?.cancel()
        heartbeatScope = null
        heartbeat.stop(sendFinalDisabled)
    }

    private fun currentHeartbeatSignal(): HeartbeatSignal {
        val local = monitor.status.value
        return HeartbeatSignal(
            localState = local.state,
            serviceActive = local.serviceActive,
            tunnelOwned = local.tunnelOwned,
            networkAvailable = hasPhysicalNetwork(),
            policyVersion = 0,
        )
    }

    /**
     * Attach only this session's descriptor. A stop/restart that happened while
     * [Builder.establish] was blocking must not let the older thread own the new
     * session or publish stale TUN evidence.
     */
    @Synchronized
    private fun attachTunnel(pfd: ParcelFileDescriptor, generation: Long): Boolean {
        if (!running || generation != healthGeneration) return false

        tun = pfd
        tunOut = FileOutputStream(pfd.fileDescriptor)
        readerAlive = true
        dnsProxy = DnsProxy(
            upstream = DnsUpstream(
                datagramProtector = { socket: DatagramSocket -> protect(socket) },
                streamProtector = { socket: Socket -> protect(socket) },
            ),
            resolvers = ::configuredResolvers,
            onHealth = { healthy -> reportHealth(healthy, generation) },
            blocker = policyRuntime?.let { runtime -> DnsBlockDecider { name -> runtime.decide(name).blocked } }
                ?: NoBlocking,
        )
        monitor.established(sessionId = generation)
        return true
    }

    private fun readTunnel(descriptor: ParcelFileDescriptor) {
        try {
            FileInputStream(descriptor.fileDescriptor).use { input ->
                val buffer = ByteArray(MAX_TUN_PACKET)
                while (running) {
                    val length = input.read(buffer)
                    if (length <= 0) break
                    handlePacket(buffer, length)
                }
            }
        } catch (failure: Throwable) {
            if (running) Log.w(TAG, "tunnel_read_stopped")
        } finally {
            readerAlive = false
            if (running) failClosed()
        }
    }

    private fun handlePacket(packet: ByteArray, length: Int) {
        val datagram = IpPacketCodec.parse(packet, length) ?: return
        if (datagram.destinationPort != 53) return
        when (datagram.protocol) {
            IpPacketCodec.PROTOCOL_UDP -> {
                dnsProxy?.submit(datagram.payload, DnsTransport.UDP) { response ->
                    IpPacketWriter.udpResponse(datagram, response)?.let(::writeTunnel)
                }
            }
            IpPacketCodec.PROTOCOL_TCP -> handleTcp(datagram)
        }
    }

    private fun handleTcp(datagram: IpDatagram) {
        val tcp = datagram.tcp ?: return
        val tuple = IpTuple(
            version = datagram.version,
            clientAddress = datagram.sourceAddress,
            serverAddress = datagram.destinationAddress,
            clientPort = datagram.sourcePort,
        )
        val key = flowKey(datagram)
        if (tcp.isSyn && !tcp.isAck) {
            if (flows.size >= MAX_TCP_FLOWS) {
                writeTunnel(IpPacketWriter.tcpResponse(tuple, FLAG_RST or FLAG_ACK, 0, tcp.sequence + 1, EMPTY))
                return
            }
            flows.remove(key)?.close()
            val flow = TcpFlow(tuple, tcp.sequence + 1)
            flows[key] = flow
            writeTunnel(
                IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_SYN or FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    EMPTY,
                ),
            )
            flow.serverSequence = (flow.serverSequence + 1) and 0xffffffffL
            return
        }

        val flow = flows[key] ?: return
        if (tcp.isRst) {
            flows.remove(key)
            flow.close()
            return
        }
        if (tcp.isFin) {
            writeTunnel(
                IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_FIN or FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    EMPTY,
                ),
            )
            flows.remove(key)
            flow.close()
            return
        }
        if (datagram.payload.isEmpty()) return
        if (tcp.sequence != flow.clientSequence) {
            writeTunnel(
                IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    EMPTY,
                ),
            )
            return
        }

        flow.clientSequence = (flow.clientSequence + datagram.payload.size) and 0xffffffffL
        val query = try {
            flow.append(datagram.payload)
        } catch (_: IllegalArgumentException) {
            flows.remove(key)
            flow.close()
            writeTunnel(
                IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_RST or FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    EMPTY,
                ),
            )
            return
        }
        if (query == null) {
            writeTunnel(
                IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    EMPTY,
                ),
            )
            return
        }
        dnsProxy?.submit(query, DnsTransport.TCP) { response ->
            val framed = frameDns(response)
            val packet = synchronized(flow) {
                val outgoing = IpPacketWriter.tcpResponse(
                    tuple,
                    FLAG_PSH or FLAG_ACK,
                    flow.serverSequence,
                    flow.clientSequence,
                    framed,
                )
                flow.serverSequence = (flow.serverSequence + framed.size) and 0xffffffffL
                outgoing
            }
            writeTunnel(packet)
        }
    }

    private fun writeTunnel(packet: ByteArray) {
        val output = tunOut ?: return
        synchronized(writeLock) {
            try {
                output.write(packet)
                output.flush()
            } catch (_: Throwable) {
                if (running) failClosed()
            }
        }
    }

    private fun frameDns(response: ByteArray): ByteArray {
        require(response.size <= DnsPacketCodec.MAX_MESSAGE_BYTES)
        return ByteArray(2 + response.size).also {
            it[0] = (response.size ushr 8).toByte()
            it[1] = response.size.toByte()
            System.arraycopy(response, 0, it, 2, response.size)
        }
    }

    private fun startWatchdog(generation: Long) {
        watchdogThread = Thread({
            while (running) {
                try {
                    Thread.sleep(1_000)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
                if (!running || generation != healthGeneration) return@Thread
                monitor.refreshHealthFreshness(sessionId = generation)
                val descriptor = tun
                // Ownership-bound checks: only this service's descriptor and
                // reader count as evidence. No interface-name or any-VPN check.
                if (descriptor == null || !descriptor.fileDescriptor.valid() || !readerAlive) {
                    if (running) failClosed()
                    return@Thread
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastHealthCheckAt >= HEALTH_INTERVAL_MILLIS) {
                    requestHealthCheck()
                }
            }
        }, "guardrail-tun-watchdog").apply {
            isDaemon = true
            start()
        }
    }

    private fun requestHealthCheck() {
        if (!running || healthInFlight) return
        healthInFlight = true
        lastHealthCheckAt = SystemClock.elapsedRealtime()
        val generation = healthGeneration
        Thread({
            try {
                runHealthCheck(generation)
            } finally {
                if (generation == healthGeneration) healthInFlight = false
            }
        }, "guardrail-dns-health").apply {
            isDaemon = true
            start()
        }
    }

    private fun runHealthCheck(generation: Long) {
        if (!running || generation != healthGeneration) return
        if (!hasPhysicalNetwork()) {
            monitor.networkUnavailable(sessionId = generation)
            return
        }
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.soTimeout = HEALTH_TIMEOUT_MILLIS
            val id = random.nextInt(0x10000)
            val query = DnsPacketCodec.query("example.com", DnsPacketCodec.TYPE_A, id)
            socket.send(
                DatagramPacket(
                    query,
                    query.size,
                    InetAddress.getByName(DNS_ADDRESS_V4),
                    53,
                ),
            )
            val buffer = ByteArray(DnsPacketCodec.MAX_MESSAGE_BYTES)
            val response = DatagramPacket(buffer, buffer.size)
            socket.receive(response)
            reportHealth(
                DnsPacketCodec.isResponseFor(
                    query,
                    response.data,
                    response.length,
                ),
                generation,
            )
        } catch (_: Throwable) {
            reportHealth(false, generation)
        } finally {
            socket?.close()
        }
    }

    @Synchronized
    private fun reportHealth(healthy: Boolean, generation: Long) {
        if (!running || generation != healthGeneration) return
        val now = SystemClock.elapsedRealtime()
        if (healthy) {
            if (lastReportedHealth != true || now - lastReportedAt >= HEALTH_REPORT_INTERVAL_MILLIS) {
                monitor.forwardingHealthy(
                    policyVerified = policyRuntime?.evidence()?.policyVerified == true,
                    sessionId = generation,
                )
                lastReportedAt = now
            }
        } else {
            monitor.upstreamFailure(sessionId = generation)
            lastReportedAt = now
        }
        lastReportedHealth = healthy
    }

    private fun registerNetworkCallback(generation: Long) {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (running && generation == healthGeneration) {
                    requestHealthCheck()
                    heartbeat.requestImmediate()
                    policyUpdater?.requestNow()
                }
            }

            override fun onLost(network: Network) {
                if (running && generation == healthGeneration && !hasPhysicalNetwork()) {
                    monitor.networkUnavailable(sessionId = generation)
                }
            }
        }
        networkCallback = callback
        try {
            manager.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                callback,
            )
        } catch (_: Throwable) {
            networkCallback = null
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private fun hasPhysicalNetwork(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return false
        return manager.allNetworks.any { network ->
            val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    private fun configuredResolvers(): List<InetSocketAddress> {
        val manager = getSystemService(ConnectivityManager::class.java)
        val resolved = ArrayList<InetSocketAddress>(4)
        if (manager != null) {
            manager.allNetworks.forEach { network ->
                val capabilities = manager.getNetworkCapabilities(network) ?: return@forEach
                if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ) {
                    return@forEach
                }
                val link: LinkProperties = manager.getLinkProperties(network) ?: return@forEach
                link.dnsServers.take(4).forEach { address ->
                    resolved += InetSocketAddress(address, 53)
                }
            }
        }
        // Network resolvers are tried first. The bounded fallback keeps DNS
        // working when a network advertises a resolver that rejects TCP or is
        // temporarily unreachable.
        FALLBACK_RESOLVERS.forEach { address ->
            resolved += InetSocketAddress(InetAddress.getByName(address), 53)
        }
        return resolved.distinct().take(MAX_UPSTREAM_RESOLVERS)
    }

    private fun failClosed() {
        if (!running) return
        running = false
        monitor.tunnelLost()
        stopHeartbeatReporting(sendFinalDisabled = true)
        stopSelf()
        cleanup(removeNotification = true)
    }

    private fun stopProtection() {
        if (!running) {
            monitor.stopped()
            stopHeartbeatReporting(sendFinalDisabled = true)
            removeForeground()
            stopSelf()
            return
        }
        running = false
        monitor.stopped()
        // This call returns immediately; the final disabled report is best
        // effort and never delays tunnel teardown.
        stopHeartbeatReporting(sendFinalDisabled = true)
        stopSelf()
        cleanup(removeNotification = true)
    }

    @Synchronized
    private fun cleanup(removeNotification: Boolean) {
        running = false
        healthGeneration += 1
        healthInFlight = false
        readerAlive = false
        unregisterNetworkCallback()
        policyUpdater?.stop()
        policyUpdater = null
        dnsProxy?.close()
        dnsProxy = null
        flows.values.forEach { it.close() }
        flows.clear()
        try {
            tunOut?.close()
        } catch (_: Throwable) {
            // Best effort.
        }
        tunOut = null
        val descriptor = tun
        tun = null
        descriptor?.let(::closeQuietly)
        watchdogThread?.interrupt()
        watchdogThread = null
        tunnelThread?.interrupt()
        tunnelThread = null
        if (removeNotification) removeForeground()
    }

    private fun removeForeground() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    override fun onRevoke() {
        running = false
        monitor.revoked()
        stopHeartbeatReporting(sendFinalDisabled = true)
        cleanup(removeNotification = true)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (running) {
            monitor.tunnelLost()
        }
        // No final report here: the OS did not prove a clean user stop, and a
        // refused promise is better than claiming a delivery that did not happen.
        stopHeartbeatReporting(sendFinalDisabled = false)
        cleanup(removeNotification = true)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.vpn_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.vpn_channel_description)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val pending = launch?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_guardrail)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(getString(R.string.vpn_notification_text))
            .setContentIntent(pending)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
    }

    private fun flowKey(datagram: IpDatagram): String =
        buildString {
            append(datagram.version)
            append(':')
            datagram.sourceAddress.forEach { append(String.format("%02x", it.toInt() and 0xff)) }
            append(':')
            append(datagram.sourcePort)
        }

    private class TcpFlow(
        val tuple: IpTuple,
        startClientSequence: Long,
    ) {
        @Volatile
        var clientSequence: Long = startClientSequence and 0xffffffffL
        @Volatile
        var serverSequence: Long = SecureRandom().nextInt(Int.MAX_VALUE).toLong()
        private val pending = ByteArrayOutputStream()
        private var invalid = false

        @Synchronized
        fun append(fragment: ByteArray): ByteArray? {
            if (invalid) throw IllegalArgumentException("invalid DNS TCP flow")
            if (pending.size() + fragment.size > MAX_TCP_PENDING) {
                invalid = true
                pending.reset()
                throw IllegalArgumentException("DNS TCP buffer exceeded")
            }
            pending.write(fragment)
            if (pending.size() < 2) return null
            val buffer = pending.toByteArray()
            val length = ((buffer[0].toInt() and 0xff) shl 8) or
                (buffer[1].toInt() and 0xff)
            if (length < 12 || length > DnsPacketCodec.MAX_MESSAGE_BYTES) {
                invalid = true
                pending.reset()
                throw IllegalArgumentException("invalid DNS TCP frame")
            }
            if (buffer.size < 2 + length) return null
            pending.reset()
            if (buffer.size > 2 + length) {
                pending.write(buffer, 2 + length, buffer.size - 2 - length)
            }
            return buffer.copyOfRange(2, 2 + length)
        }

        fun close() {
            pending.reset()
        }
    }

    companion object {
        const val ACTION_START = "com.guardrail.service.vpn.action.START"
        const val ACTION_STOP = "com.guardrail.service.vpn.action.STOP"
        const val ACTION_CHECK = "com.guardrail.service.vpn.action.CHECK"

        private const val TAG = "GuardrailVpn"
        private const val CHANNEL_ID = "guardrail-dns-protection"
        private const val NOTIFICATION_ID = 4101
        private const val TUN_ADDRESS_V4 = "10.111.222.1"
        private const val DNS_ADDRESS_V4 = "10.111.222.2"
        private const val TUN_ADDRESS_V6 = "fd00:1111:2222::1"
        private const val DNS_ADDRESS_V6 = "fd00:1111:2222::2"
        private const val MAX_TUN_PACKET = 32767
        private const val MAX_UPSTREAM_RESOLVERS = 4
        private const val MAX_TCP_FLOWS = 64
        private const val MAX_TCP_PENDING = 8192
        private const val HEALTH_INTERVAL_MILLIS = 60_000L
        private const val HEALTH_REPORT_INTERVAL_MILLIS = 15_000L
        private const val HEALTH_TIMEOUT_MILLIS = 3_000
        private const val FLAG_FIN = 0x01
        private const val FLAG_SYN = 0x02
        private const val FLAG_RST = 0x04
        private const val FLAG_ACK = 0x10
        private const val FLAG_PSH = 0x08
        private val EMPTY = ByteArray(0)
        private val FALLBACK_RESOLVERS = listOf("1.1.1.1", "8.8.8.8")

        fun start(context: Context) {
            val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        fun check(context: Context) {
            val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_CHECK)
            context.startService(intent)
        }
    }
}

private fun closeQuietly(descriptor: ParcelFileDescriptor) {
    try {
        descriptor.close()
    } catch (_: Throwable) {
        // Best effort.
    }
}
