package com.guardrail.service.vpn

import com.guardrail.core.policy.FetchResult
import com.guardrail.core.policy.PolicyArtifactVerifier
import com.guardrail.core.policy.PolicyClock
import com.guardrail.core.policy.PolicyDescriptors
import com.guardrail.core.policy.PolicyFormat
import com.guardrail.core.policy.PolicyKeyring
import com.guardrail.core.policy.PolicyRuntime
import com.guardrail.core.policy.PolicyStore
import com.guardrail.core.policy.UpdateResult
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The whole M5.4 path on the JVM: synthetic signed artifact → descriptor check →
 * verify → two-slot install → index → DnsProxy → NXDOMAIN inside an IPv4/IPv6
 * UDP or TCP reply, with no upstream query for a blocked name.
 */
class PolicyDnsEndToEndTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun resource(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/grdpol/$name")) { name }.use { it.readBytes() }

    private val upstreamQueries = AtomicInteger()
    private lateinit var server: DatagramSocket
    private lateinit var runtime: PolicyRuntime
    private lateinit var proxy: DnsProxy

    @Before
    fun setUp() {
        server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        Thread {
            val buffer = ByteArray(4096)
            while (!server.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    server.receive(packet)
                    upstreamQueries.incrementAndGet()
                    val reply = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                    reply[2] = 0x81.toByte()
                    reply[3] = 0x80.toByte()
                    server.send(DatagramPacket(reply, reply.size, packet.socketAddress))
                } catch (_: Exception) {
                    return@Thread
                }
            }
        }.apply { isDaemon = true }.start()

        val valid = resource("valid.grdpol")
        val verifyAt = PolicyFormat.parseTimestamp("2026-12-02T00:00:00Z")!!
        val clock = object : PolicyClock {
            override fun wallSeconds() = verifyAt
            override fun elapsedMillis() = 1_000L
            override fun bootId() = "boot"
        }
        val verifier = PolicyArtifactVerifier(PolicyKeyring.parse(resource("keyring.json")))
        runtime = PolicyRuntime(PolicyStore(File(temp.root, "policy"), verifier), { _, _ -> FetchResult.Success(valid) }, clock)
        runtime.start()
        val policy = verifier.verify(valid, verifyAt)
        val response = """{"policy_version":7,"adult_content":"block","adult_ads":"block","artifact":{"schema_version":1,""" +
            """"url":"https://artifacts.example.invalid/policies/7/a.grdpol","sha256":"${policy.payloadSha256}",""" +
            """"size":${policy.payloadSize},"key_id":"${policy.keyId}","expires_at":"${PolicyFormat.formatTimestamp(policy.expiresAt)}",""" +
            """"categories":["malware_phishing","adult_content","adult_ads"]}}"""
        val target = PolicyDescriptors.parseResponse(response.toByteArray(), setOf("artifacts.example.invalid"))
        assertEquals(UpdateResult.INSTALLED, runtime.update(target))
        assertTrue(runtime.evidence().policyVerified)

        proxy = DnsProxy(
            upstream = DnsUpstream({ true }, { true }, timeoutMillis = 1_000),
            resolvers = { listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort)) },
            onHealth = {},
            blocker = { runtime.decide(it).blocked },
        )
    }

    @After
    fun tearDown() {
        proxy.close()
        server.close()
    }

    private fun exchange(query: ByteArray, transport: DnsTransport): ByteArray {
        val result = LinkedBlockingQueue<ByteArray>()
        assertTrue(proxy.submit(query, transport) { result.put(it) })
        return result.poll(5, TimeUnit.SECONDS) ?: error("no DNS response")
    }

    private fun rcode(response: ByteArray) = DnsPacketCodec.rcode(response)

    @Test
    fun `IPv4 UDP query for a blocked name gets NXDOMAIN with no upstream query`() {
        val query = DnsPacketCodec.query("x.adult.example.test", DnsPacketCodec.TYPE_A, 0x2001)
        val request = ipUdp(4, query)
        val datagram = IpPacketCodec.parse(request, request.size)!!
        val dns = exchange(datagram.payload, DnsTransport.UDP)
        assertEquals(3, rcode(dns))
        val reply = IpPacketWriter.udpResponse(datagram, dns)!!
        val parsed = IpPacketCodec.parse(reply, reply.size)!!
        assertEquals(53, parsed.sourcePort)
        assertArrayEquals(dns, parsed.payload)
        assertEquals(0, upstreamQueries.get())
    }

    @Test
    fun `IPv6 UDP AAAA query for a blocked name gets NXDOMAIN`() {
        val query = DnsPacketCodec.query("tracker.ads-network.test", DnsPacketCodec.TYPE_AAAA, 0x2002)
        val request = ipUdp(6, query)
        val datagram = IpPacketCodec.parse(request, request.size)!!
        val dns = exchange(datagram.payload, DnsTransport.UDP)
        assertEquals(3, rcode(dns))
        val reply = IpPacketWriter.udpResponse(datagram, dns)!!
        assertArrayEquals(dns, IpPacketCodec.parse(reply, reply.size)!!.payload)
        assertEquals(0, upstreamQueries.get())
    }

    @Test
    fun `TCP queries over IPv4 and IPv6 are blocked the same way`() {
        for (version in listOf(4, 6)) {
            val query = DnsPacketCodec.query("phish.example.test", DnsPacketCodec.TYPE_A, 0x2003 + version)
            val dns = exchange(query, DnsTransport.TCP)
            assertEquals(3, rcode(dns))
            val framed = byteArrayOf((dns.size ushr 8).toByte(), dns.size.toByte()) + dns
            val address = if (version == 4) byteArrayOf(10, 0, 0, 2) else InetAddress.getByName("fd00::3").address
            val server = if (version == 4) byteArrayOf(10, 111, 222.toByte(), 2) else InetAddress.getByName("fd00::2").address
            val segment = IpPacketWriter.tcpResponse(IpTuple(version, address, server, 40000), 0x18, 1, 1, framed)
            val parsed = IpPacketCodec.parse(segment, segment.size)!!
            assertArrayEquals(framed, parsed.payload)
        }
        assertEquals(0, upstreamQueries.get())
    }

    @Test
    fun `allowed and unlisted names still go upstream`() {
        for ((index, name) in listOf("safe.adult.example.test", "unrelated.test").withIndex()) {
            val dns = exchange(DnsPacketCodec.query(name, DnsPacketCodec.TYPE_A, 0x3000 + index), DnsTransport.UDP)
            assertEquals(0, rcode(dns))
        }
        assertEquals(2, upstreamQueries.get())
    }

    private fun ipUdp(version: Int, query: ByteArray): ByteArray {
        return if (version == 4) {
            ByteArray(28 + query.size).also { out ->
                out[0] = 0x45
                put16(out, 2, out.size)
                out[8] = 64
                out[9] = 17
                System.arraycopy(byteArrayOf(10, 0, 0, 2), 0, out, 12, 4)
                System.arraycopy(byteArrayOf(10, 111, 222.toByte(), 2), 0, out, 16, 4)
                put16(out, 20, 40000)
                put16(out, 22, 53)
                put16(out, 24, 8 + query.size)
                System.arraycopy(query, 0, out, 28, query.size)
            }
        } else {
            ByteArray(48 + query.size).also { out ->
                out[0] = 0x60
                put16(out, 4, 8 + query.size)
                out[6] = 17
                out[7] = 64
                System.arraycopy(InetAddress.getByName("fd00::3").address, 0, out, 8, 16)
                System.arraycopy(InetAddress.getByName("fd00::2").address, 0, out, 24, 16)
                put16(out, 40, 40001)
                put16(out, 42, 53)
                put16(out, 44, 8 + query.size)
                System.arraycopy(query, 0, out, 48, query.size)
            }
        }
    }

    private fun put16(data: ByteArray, at: Int, value: Int) {
        data[at] = (value ushr 8).toByte()
        data[at + 1] = value.toByte()
    }
}
