package com.guardrail.service.vpn

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpPacketTest {

    private val query = DnsPacketCodec.query("example.com", 1, 0x1234)

    private fun ipv4UdpRequest(): ByteArray {
        val out = ByteArray(20 + 8 + query.size)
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
        return out
    }

    private fun ipv6UdpRequest(): ByteArray {
        val source = InetAddress.getByName("fd00:1111:2222::3").address
        val destination = InetAddress.getByName("fd00:1111:2222::2").address
        val out = ByteArray(40 + 8 + query.size)
        out[0] = 0x60
        put16(out, 4, 8 + query.size)
        out[6] = 17
        out[7] = 64
        System.arraycopy(source, 0, out, 8, 16)
        System.arraycopy(destination, 0, out, 24, 16)
        put16(out, 40, 40001)
        put16(out, 42, 53)
        put16(out, 44, 8 + query.size)
        System.arraycopy(query, 0, out, 48, query.size)
        return out
    }

    private fun ipv4TcpSyn(): ByteArray {
        val out = ByteArray(40)
        out[0] = 0x45
        put16(out, 2, 40)
        out[8] = 64
        out[9] = 6
        System.arraycopy(byteArrayOf(10, 0, 0, 2), 0, out, 12, 4)
        System.arraycopy(byteArrayOf(10, 111, 222.toByte(), 2), 0, out, 16, 4)
        put16(out, 20, 40002)
        put16(out, 22, 53)
        put32(out, 24, 100)
        out[32] = 0x50
        out[33] = 0x02
        return out
    }

    @Test
    fun `parses ipv4 udp dns request`() {
        val datagram = IpPacketCodec.parse(ipv4UdpRequest(), 20 + 8 + query.size)
        assertNotNull(datagram)
        assertEquals(4, datagram!!.version)
        assertEquals(40000, datagram.sourcePort)
        assertEquals(53, datagram.destinationPort)
        assertEquals(query.size, datagram.payload.size)
    }

    @Test
    fun `writes ipv4 udp response with valid lengths and checksum`() {
        val request = IpPacketCodec.parse(ipv4UdpRequest(), 20 + 8 + query.size)!!
        val response = query.copyOf().also { it[2] = 0x81.toByte() }
        val packet = IpPacketWriter.udpResponse(request, response)!!
        assertEquals(20 + 8 + response.size, packet.size)
        assertEquals(53, u16(packet, 20))
        assertEquals(40000, u16(packet, 22))
        assertEquals(0, completedChecksum(packet, 0, 20))
        val pseudo = pseudo4(packet, 17, 8 + response.size)
        assertEquals(0, transportChecksum(packet, 20, 8 + response.size, pseudo))
    }

    @Test
    fun `writes ipv6 udp response to the client`() {
        val request = IpPacketCodec.parse(ipv6UdpRequest(), 40 + 8 + query.size)!!
        val response = query.copyOf().also { it[2] = 0x81.toByte() }
        val packet = IpPacketWriter.udpResponse(request, response)!!
        assertEquals(40 + 8 + response.size, packet.size)
        assertEquals(17, packet[6].toInt())
        assertEquals(53, u16(packet, 40))
        assertEquals(40001, u16(packet, 42))
        val pseudo = pseudo6(packet, 17, 8 + response.size)
        assertEquals(0, transportChecksum(packet, 40, 8 + response.size, pseudo))
    }

    @Test
    fun `parses tcp syn and writes valid syn ack`() {
        val datagram = IpPacketCodec.parse(ipv4TcpSyn(), 40)!!
        assertTrue(datagram.tcp!!.isSyn)
        assertEquals(100L, datagram.tcp!!.sequence)

        val tuple = IpTuple(4, datagram.sourceAddress, datagram.destinationAddress, 40002)
        val packet = IpPacketWriter.tcpResponse(tuple, 0x12, 500, 101, ByteArray(0))
        assertEquals(40, packet.size)
        assertEquals(0x12, packet[33].toInt() and 0xff)
        assertEquals(101L, u32(packet, 28))
        assertEquals(53, u16(packet, 20))
        val pseudo = pseudo4(packet, 6, 20)
        assertEquals(0, transportChecksum(packet, 20, 20, pseudo))
    }

    @Test
    fun `rejects fragments and truncated transport headers`() {
        val fragmented = ipv4UdpRequest()
        put16(fragmented, 6, 0x2000)
        assertNull(IpPacketCodec.parse(fragmented, fragmented.size))

        val truncated = ipv4UdpRequest()
        assertNull(IpPacketCodec.parse(truncated, 26))
    }

    private fun completedChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        for (i in 0 until length step 2) {
            val high = data[offset + i].toInt() and 0xff
            val low = if (i + 1 < length) data[offset + i + 1].toInt() and 0xff else 0
            sum += (high shl 8) or low
        }
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun transportChecksum(
        packet: ByteArray,
        offset: Int,
        length: Int,
        pseudo: ByteArray,
    ): Int {
        var sum = 0L
        for (i in pseudo.indices step 2) {
            sum += ((pseudo[i].toInt() and 0xff) shl 8) or (pseudo[i + 1].toInt() and 0xff)
        }
        for (i in 0 until length step 2) {
            val high = packet[offset + i].toInt() and 0xff
            val low = if (i + 1 < length) packet[offset + i + 1].toInt() and 0xff else 0
            sum += (high shl 8) or low
        }
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun pseudo4(packet: ByteArray, protocol: Int, length: Int): ByteArray {
        val pseudo = ByteArray(12)
        System.arraycopy(packet, 12, pseudo, 0, 8)
        pseudo[9] = protocol.toByte()
        put16(pseudo, 10, length)
        return pseudo
    }

    private fun pseudo6(packet: ByteArray, protocol: Int, length: Int): ByteArray {
        val pseudo = ByteArray(40)
        System.arraycopy(packet, 8, pseudo, 0, 32)
        put32(pseudo, 32, length.toLong())
        pseudo[39] = protocol.toByte()
        return pseudo
    }

    private fun put16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }

    private fun put32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xff) shl 24) or
            ((data[offset + 1].toLong() and 0xff) shl 16) or
            ((data[offset + 2].toLong() and 0xff) shl 8) or
            (data[offset + 3].toLong() and 0xff)
}
