package com.guardrail.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.guardrail.service.vpn.DnsPacketCodec
import com.guardrail.service.vpn.DnsProxy
import com.guardrail.service.vpn.DnsTransport
import com.guardrail.service.vpn.DnsUpstream
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android-runtime checks for the DNS engine with a controlled upstream. */
@RunWith(AndroidJUnit4::class)
class DnsEngineDeviceTest {

    private val query = DnsPacketCodec.query("example.com", DnsPacketCodec.TYPE_AAAA, 0x6161)

    @Test
    fun udpAndTcpUpstreamWorkOnDevice() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { udp ->
            val udpThread = Thread {
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                udp.receive(packet)
                val response = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                response[2] = 0x81.toByte()
                udp.send(DatagramPacket(response, response.size, packet.socketAddress))
            }.apply { start() }
            val upstream = DnsUpstream({ true }, { true }, timeoutMillis = 2_000)
            val udpResponse = upstream.exchangeUdp(
                query,
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), udp.localPort)),
            )
            assertNotNull(udpResponse)
            assertTrue(DnsPacketCodec.isResponseFor(query, udpResponse!!, udpResponse.size))
            udpThread.join(2_000)
        }

        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { tcp ->
            val tcpThread = Thread {
                tcp.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val length = (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
                    val received = ByteArray(length)
                    input.readFully(received)
                    val response = received.copyOf().also { it[2] = 0x81.toByte() }
                    val output = socket.getOutputStream()
                    output.write((response.size ushr 8) and 0xff)
                    output.write(response.size and 0xff)
                    output.write(response)
                    output.flush()
                }
            }.apply { start() }
            val upstream = DnsUpstream({ true }, { true }, timeoutMillis = 2_000)
            val tcpResponse = upstream.exchangeTcp(
                query,
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), tcp.localPort)),
            )
            assertNotNull(tcpResponse)
            assertTrue(DnsPacketCodec.isResponseFor(query, tcpResponse!!, tcpResponse.size))
            tcpThread.join(2_000)
        }
    }

    @Test
    fun proxyForwardsTcpThroughBoundedWorkers() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val thread = Thread {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val length = (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
                    val received = ByteArray(length)
                    input.readFully(received)
                    val response = received.copyOf().also { it[2] = 0x81.toByte() }
                    val output = socket.getOutputStream()
                    output.write((response.size ushr 8) and 0xff)
                    output.write(response.size and 0xff)
                    output.write(response)
                    output.flush()
                }
            }.apply { start() }
            val latch = CountDownLatch(1)
            var answer: ByteArray? = null
            val proxy = DnsProxy(
                upstream = DnsUpstream({ true }, { true }, timeoutMillis = 2_000),
                resolvers = {
                    listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort))
                },
                onHealth = {},
            )
            try {
                assertTrue(
                    proxy.submit(query, DnsTransport.TCP) {
                        answer = it
                        latch.countDown()
                    },
                )
                assertTrue(latch.await(5, TimeUnit.SECONDS))
                assertNotNull(answer)
            } finally {
                proxy.close()
                thread.join(2_000)
            }
        }
    }

    @Test
    fun ipv6LoopbackDnsWorksWhenTheDeviceSupportsIt() {
        val server = try {
            DatagramSocket(0, InetAddress.getByName("::1"))
        } catch (_: Exception) {
            return
        }
        val thread = Thread {
            try {
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                server.receive(packet)
                val response = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                response[2] = 0x81.toByte()
                server.send(DatagramPacket(response, response.size, packet.socketAddress))
            } catch (_: Exception) {
                // The assertion below reports the failure.
            }
        }.apply { start() }
        try {
            val upstream = DnsUpstream({ true }, { true }, timeoutMillis = 2_000)
            val response = upstream.exchangeUdp(
                query,
                listOf(InetSocketAddress(InetAddress.getByName("::1"), server.localPort)),
            )
            assertNotNull(response)
        } finally {
            server.close()
            thread.join(2_000)
        }
    }
}
