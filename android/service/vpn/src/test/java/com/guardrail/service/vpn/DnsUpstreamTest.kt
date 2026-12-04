package com.guardrail.service.vpn

import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsUpstreamTest {

    private val query = DnsPacketCodec.query("example.com", 1, 0x4242)

    @Test
    fun `forwards udp to a controlled resolver and protects the socket`() {
        val server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val protected = AtomicInteger()
        val thread = Thread {
            val buffer = ByteArray(4096)
            val packet = DatagramPacket(buffer, buffer.size)
            server.receive(packet)
            val response = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
            response[2] = 0x81.toByte()
            server.send(DatagramPacket(response, response.size, packet.socketAddress))
        }.apply { start() }

        try {
            val upstream = DnsUpstream(
                datagramProtector = { protected.incrementAndGet(); true },
                streamProtector = { true },
                timeoutMillis = 1_000,
            )
            val response = upstream.exchangeUdp(
                query,
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort)),
            )
            assertTrue(response != null)
            assertTrue(DnsPacketCodec.isResponseFor(query, response!!, response.size))
            assertEquals(1, protected.get())
        } finally {
            server.close()
            thread.join(1_000)
        }
    }

    @Test
    fun `refuses to send when socket protection fails`() {
        val upstream = DnsUpstream(
            datagramProtector = { false },
            streamProtector = { false },
            timeoutMillis = 200,
        )
        val response = upstream.exchangeUdp(
            query,
            listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), 9)),
        )
        assertNull(response)
    }

    @Test
    fun `udp timeout returns no response`() {
        val server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        try {
            val upstream = DnsUpstream(
                datagramProtector = { true },
                streamProtector = { true },
                timeoutMillis = 150,
            )
            val response = upstream.exchangeUdp(
                query,
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort)),
            )
            assertNull(response)
        } finally {
            server.close()
        }
    }

    @Test
    fun `forwards tcp with a two byte length frame`() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val protected = AtomicInteger()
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

        try {
            val upstream = DnsUpstream(
                datagramProtector = { true },
                streamProtector = { protected.incrementAndGet(); true },
                timeoutMillis = 1_000,
            )
            val response = upstream.exchangeTcp(
                query,
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort)),
            )
            assertTrue(response != null)
            assertTrue(DnsPacketCodec.isResponseFor(query, response!!, response.size))
            assertEquals(1, protected.get())
        } finally {
            server.close()
            thread.join(1_000)
        }
    }

    @Test
    fun `forwards udp over ipv6 loopback when available`() {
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
                // Best effort; the assertion below fails if the datagram never arrives.
            }
        }.apply { start() }
        try {
            val upstream = DnsUpstream({ true }, { true }, timeoutMillis = 1_000)
            val response = upstream.exchangeUdp(
                query,
                listOf(InetSocketAddress(InetAddress.getByName("::1"), server.localPort)),
            )
            assertTrue(response != null)
        } finally {
            server.close()
            thread.join(1_000)
        }
    }
}
