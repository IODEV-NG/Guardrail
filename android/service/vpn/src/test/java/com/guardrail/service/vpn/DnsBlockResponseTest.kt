package com.guardrail.service.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsBlockResponseTest {
    private fun answer(query: ByteArray): DnsBlockResponse.Outcome.Answer {
        val outcome = DnsBlockResponse.nxdomain(query)
        assertTrue(outcome is DnsBlockResponse.Outcome.Answer)
        return outcome as DnsBlockResponse.Outcome.Answer
    }

    private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    /** Appends an OPT record: root name, type 41, class = UDP size, TTL = ext-rcode|version|DO. */
    private fun withOpt(query: ByteArray, udpSize: Int, version: Int = 0, dnssecOk: Boolean = false, count: Int = 1): ByteArray {
        val opt = byteArrayOf(
            0, 0, 41, (udpSize ushr 8).toByte(), udpSize.toByte(),
            0, version.toByte(), if (dnssecOk) 0x80.toByte() else 0, 0, 0, 0,
        )
        var out = query.copyOf()
        repeat(count) { out += opt }
        out[11] = count.toByte()
        return out
    }

    @Test
    fun `NXDOMAIN keeps id, question and RD and CD bits`() {
        val query = DnsPacketCodec.query("adult.example.test", DnsPacketCodec.TYPE_A, 0xBEEF)
        query[3] = (query[3].toInt() or 0x10 or 0x20).toByte() // CD and AD set by the client
        val response = answer(query)
        assertEquals(DnsBlockResponse.RCODE_NXDOMAIN, response.rcode)
        val r = response.bytes
        assertEquals(0xBEEF, u16(r, 0))
        val flags = u16(r, 2)
        assertEquals(1, flags ushr 15) // QR
        assertEquals(0, (flags ushr 11) and 0xF) // opcode
        assertEquals(0, (flags ushr 10) and 1) // AA
        assertEquals(0, (flags ushr 9) and 1) // TC
        assertEquals(1, (flags ushr 8) and 1) // RD copied
        assertEquals(1, (flags ushr 7) and 1) // RA
        assertEquals(0, (flags ushr 5) and 1) // AD cleared
        assertEquals(1, (flags ushr 4) and 1) // CD copied
        assertEquals(3, flags and 0xF)
        assertEquals(listOf(1, 0, 0, 0), listOf(u16(r, 4), u16(r, 6), u16(r, 8), u16(r, 10)))
        assertArrayEquals(query.copyOfRange(12, query.size), r.copyOfRange(12, r.size))
        assertTrue(DnsPacketCodec.isResponseFor(query, r, r.size))
    }

    @Test
    fun `EDNS query gets a minimal OPT with a clamped size and DO cleared`() {
        val query = withOpt(DnsPacketCodec.query("adult.example.test", DnsPacketCodec.TYPE_AAAA, 7), 4096, dnssecOk = true)
        val r = answer(query).bytes
        assertEquals(1, u16(r, 10))
        val opt = r.copyOfRange(r.size - 11, r.size)
        assertArrayEquals(byteArrayOf(0, 0, 41, 0x04, 0xD0.toByte(), 0, 0, 0, 0, 0, 0), opt)
        val small = answer(withOpt(DnsPacketCodec.query("adult.example.test", 1, 8), 100)).bytes
        assertEquals(512, u16(small, small.size - 8))
    }

    @Test
    fun `EDNS version above zero gets BADVERS, not a block`() {
        val response = answer(withOpt(DnsPacketCodec.query("adult.example.test", 1, 9), 1232, version = 1))
        assertEquals(DnsBlockResponse.EXTENDED_BADVERS, response.rcode)
        val r = response.bytes
        assertEquals(0, u16(r, 2) and 0xF)
        assertEquals(1, r[r.size - 6].toInt()) // extended RCODE high bits
    }

    @Test
    fun `malformed or repeated OPT gets FORMERR without OPT`() {
        val twice = answer(withOpt(DnsPacketCodec.query("adult.example.test", 1, 10), 1232, count = 2))
        assertEquals(DnsBlockResponse.RCODE_FORMERR, twice.rcode)
        assertEquals(0, u16(twice.bytes, 10))
        val truncated = withOpt(DnsPacketCodec.query("adult.example.test", 1, 11), 1232).let { it.copyOf(it.size - 3) }
        assertEquals(DnsBlockResponse.RCODE_FORMERR, answer(truncated).rcode)
        val trailing = DnsPacketCodec.query("adult.example.test", 1, 12) + byteArrayOf(0)
        assertEquals(DnsBlockResponse.RCODE_FORMERR, answer(trailing).rcode)
    }

    @Test
    fun `unreadable question is dropped`() {
        assertEquals(DnsBlockResponse.Outcome.Drop, DnsBlockResponse.nxdomain(ByteArray(5)))
        val query = DnsPacketCodec.query("adult.example.test", 1, 13)
        assertEquals(DnsBlockResponse.Outcome.Drop, DnsBlockResponse.nxdomain(query.copyOf(20)))
    }
}
