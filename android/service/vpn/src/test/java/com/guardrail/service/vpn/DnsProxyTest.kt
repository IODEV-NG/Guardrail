package com.guardrail.service.vpn

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsProxyTest {

    @Test
    fun `concurrent valid queries are forwarded and matched`() {
        val server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val serverThread = Thread {
            val buffer = ByteArray(4096)
            while (!server.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    server.receive(packet)
                    val response = packet.data.copyOfRange(
                        packet.offset,
                        packet.offset + packet.length,
                    )
                    response[2] = 0x81.toByte()
                    server.send(DatagramPacket(response, response.size, packet.socketAddress))
                } catch (_: Exception) {
                    return@Thread
                }
            }
        }.apply { start() }

        val total = 40
        val responses = ConcurrentHashMap<Int, ByteArray>()
        val latch = CountDownLatch(total)
        val health = AtomicInteger()
        val proxy = DnsProxy(
            upstream = DnsUpstream({ true }, { true }, timeoutMillis = 1_000),
            resolvers = {
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort))
            },
            onHealth = { if (it) health.incrementAndGet() },
        )
        try {
            repeat(total) { index ->
                val query = DnsPacketCodec.query("example.com", 1, index + 1)
                assertTrue(
                    proxy.submit(query, DnsTransport.UDP) { response ->
                        responses[index + 1] = response
                        latch.countDown()
                    },
                )
            }
            assertTrue(latch.await(8, TimeUnit.SECONDS))
            assertEquals(total, responses.size)
            responses.forEach { (id, response) ->
                assertEquals(id, ((response[0].toInt() and 0xff) shl 8) or (response[1].toInt() and 0xff))
            }
            assertEquals(total, health.get())
        } finally {
            proxy.close()
            server.close()
            serverThread.join(1_000)
        }
    }

    @Test
    fun `forwards tcp and preserves the dns payload`() {
        val server = java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val thread = Thread {
            server.accept().use { socket ->
                val input = java.io.DataInputStream(socket.getInputStream())
                val length = (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
                val query = ByteArray(length)
                input.readFully(query)
                val response = query.copyOf().also { it[2] = 0x81.toByte() }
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
            upstream = DnsUpstream({ true }, { true }, timeoutMillis = 1_000),
            resolvers = {
                listOf(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort))
            },
            onHealth = {},
        )
        try {
            val query = DnsPacketCodec.query("example.com", 28, 0x2222)
            assertTrue(
                proxy.submit(query, DnsTransport.TCP) {
                    answer = it
                    latch.countDown()
                },
            )
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            assertEquals(0x2222, ((answer!![0].toInt() and 0xff) shl 8) or (answer!![1].toInt() and 0xff))
        } finally {
            proxy.close()
            server.close()
            thread.join(1_000)
        }
    }

    @Test
    fun `malformed packets are dropped without degrading upstream health`() {
        val health = AtomicInteger()
        val proxy = DnsProxy(
            upstream = DnsUpstream({ true }, { true }, timeoutMillis = 100),
            resolvers = { emptyList() },
            onHealth = { health.incrementAndGet() },
        )
        try {
            assertFalse(proxy.submit(ByteArray(3), DnsTransport.UDP) { })
            assertEquals(0, health.get())
        } finally {
            proxy.close()
        }
    }
}
