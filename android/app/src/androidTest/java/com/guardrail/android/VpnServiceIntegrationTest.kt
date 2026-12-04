package com.guardrail.android

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.guardrail.service.vpn.DnsPacketCodec
import com.guardrail.service.vpn.GuardrailVpnService
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real platform VpnService. The instrumentation runner must have
 * VPN consent pre-granted for the target package; otherwise these tests fail
 * rather than silently claiming coverage.
 */
@RunWith(AndroidJUnit4::class)
class VpnServiceIntegrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun requireConsent() {
        assertNull(
            "VPN consent is not granted. Run: adb shell appops set " +
                context.packageName + " ACTIVATE_VPN allow",
            VpnService.prepare(context),
        )
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario?.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        stopExistingService()
    }

    @After
    fun stopService() {
        stopExistingService()
        scenario?.close()
    }

    /**
     * Do not call [GuardrailVpnService.stop] here: it sends ACTION_STOP through
     * startService and can create a foreground-service start requirement before
     * this test has started the service. stopService only tears down an existing
     * instance and never starts one.
     */
    private fun stopExistingService() {
        context.stopService(Intent(context, GuardrailVpnService::class.java))
        Thread.sleep(500)
    }

    @Test
    fun foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp() {
        GuardrailVpnService.start(context)
        val ipv4 = awaitDns(InetAddress.getByName("10.111.222.2"), useTcp = false)
        assertNotNull("IPv4 UDP DNS did not traverse the owned tunnel", ipv4)
        assertTrue(DnsPacketCodec.rcode(ipv4!!) in 0..5)
        assertTrue("VPN service is not running in the foreground", foregroundServiceRunning())

        val ipv6 = awaitDns(InetAddress.getByName("fd00:1111:2222::2"), useTcp = false)
        assertNotNull("IPv6 UDP DNS did not traverse the owned tunnel", ipv6)

        val tcp = awaitDns(InetAddress.getByName("10.111.222.2"), useTcp = true)
        assertNotNull("DNS over TCP did not traverse the owned tunnel", tcp)
    }

    @Test
    fun stoppingProtectionClosesTheTunnel() {
        GuardrailVpnService.start(context)
        assertNotNull(awaitDns(InetAddress.getByName("10.111.222.2"), useTcp = false))
        GuardrailVpnService.stop(context)

        var answeredAfterStop = false
        repeat(6) {
            Thread.sleep(500)
            if (queryDns(InetAddress.getByName("10.111.222.2"), useTcp = false) != null) {
                answeredAfterStop = true
            }
        }
        assertTrue("Tunnel still answered DNS after stop", !answeredAfterStop)
    }

    // getRunningServices is deprecated for third-party apps but still returns this
    // app's own services; it is the only in-process way to assert foreground state.
    @Suppress("DEPRECATION")
    private fun foregroundServiceRunning(): Boolean =
        context.getSystemService(ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .any {
                it.service.className == GuardrailVpnService::class.java.name && it.foreground
            }

    private fun awaitDns(address: InetAddress, useTcp: Boolean): ByteArray? {
        repeat(30) {
            val response = queryDns(address, useTcp)
            if (response != null) return response
            Thread.sleep(500)
        }
        return null
    }

    private fun queryDns(address: InetAddress, useTcp: Boolean): ByteArray? {
        val query = DnsPacketCodec.query("example.com", DnsPacketCodec.TYPE_A, 0x5151)
        return try {
            if (useTcp) queryTcp(address, query) else queryUdp(address, query)
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryUdp(address: InetAddress, query: ByteArray): ByteArray? {
        DatagramSocket().use { socket ->
            socket.soTimeout = 1_000
            socket.connect(InetSocketAddress(address, 53))
            socket.send(DatagramPacket(query, query.size))
            val buffer = ByteArray(DnsPacketCodec.MAX_MESSAGE_BYTES)
            val response = DatagramPacket(buffer, buffer.size)
            socket.receive(response)
            return response.data.copyOfRange(0, response.length)
        }
    }

    private fun queryTcp(address: InetAddress, query: ByteArray): ByteArray? {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, 53), 6_000)
            socket.soTimeout = 6_000
            val output = socket.getOutputStream()
            output.write((query.size ushr 8) and 0xff)
            output.write(query.size and 0xff)
            output.write(query)
            output.flush()
            val input = DataInputStream(socket.getInputStream())
            val length = (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
            if (length < 12 || length > DnsPacketCodec.MAX_MESSAGE_BYTES) return null
            return ByteArray(length).also(input::readFully)
        }
    }
}
