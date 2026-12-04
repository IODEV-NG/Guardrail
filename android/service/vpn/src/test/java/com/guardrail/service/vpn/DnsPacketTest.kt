package com.guardrail.service.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsPacketTest {

    @Test
    fun `accepts A and AAAA questions`() {
        val a = DnsPacketCodec.parseQuery(DnsPacketCodec.query("example.com", 1, 7))
        assertEquals(1, (a as DnsPacketCodec.ParseResult.Valid).question.type)
        assertEquals("example.com", a.question.canonicalName)
        assertEquals(7, a.question.id)

        val aaaa = DnsPacketCodec.parseQuery(DnsPacketCodec.query("Example.COM", 28, 9))
        assertTrue(aaaa is DnsPacketCodec.ParseResult.Valid)
        assertEquals(28, (aaaa as DnsPacketCodec.ParseResult.Valid).question.type)
        assertEquals("example.com", aaaa.question.canonicalName)
    }

    @Test
    fun `rejects malformed and truncated questions`() {
        assertTrue(DnsPacketCodec.parseQuery(ByteArray(0)) is DnsPacketCodec.ParseResult.Malformed)
        assertTrue(DnsPacketCodec.parseQuery(ByteArray(11)) is DnsPacketCodec.ParseResult.Malformed)

        val query = DnsPacketCodec.query("example.com", 1, 1)
        assertTrue(
            DnsPacketCodec.parseQuery(query, query.size - 2) is
                DnsPacketCodec.ParseResult.Malformed,
        )
    }

    @Test
    fun `rejects responses and non standard opcodes`() {
        val query = DnsPacketCodec.query("example.com", 1, 1)
        query[2] = 0x80.toByte()
        assertTrue(DnsPacketCodec.parseQuery(query) is DnsPacketCodec.ParseResult.Malformed)

        val opcode = DnsPacketCodec.query("example.com", 1, 1)
        opcode[2] = 0x08.toByte()
        assertTrue(DnsPacketCodec.parseQuery(opcode) is DnsPacketCodec.ParseResult.Unsupported)
    }

    @Test
    fun `rejects compressed question names and unsupported types`() {
        val compressed = DnsPacketCodec.query("example.com", 1, 1)
        compressed[12] = 0xc0.toByte()
        compressed[13] = 0x0c
        assertTrue(DnsPacketCodec.parseQuery(compressed) is DnsPacketCodec.ParseResult.Malformed)

        val mx = DnsPacketCodec.query("example.com", 1, 1)
        mx[mx.size - 4] = 0
        mx[mx.size - 3] = 15
        assertTrue(DnsPacketCodec.parseQuery(mx) is DnsPacketCodec.ParseResult.Unsupported)
    }

    @Test
    fun `bounds message size`() {
        val huge = ByteArray(DnsPacketCodec.MAX_MESSAGE_BYTES + 1)
        assertTrue(DnsPacketCodec.parseQuery(huge) is DnsPacketCodec.ParseResult.TooLarge)
    }

    @Test
    fun `matches only a valid response with the query id`() {
        val query = DnsPacketCodec.query("example.com", 1, 99)
        val response = query.copyOf()
        response[2] = 0x81.toByte()
        response[3] = 0x80.toByte()
        assertTrue(DnsPacketCodec.isResponseFor(query, response, response.size))
        assertFalse(DnsPacketCodec.isResponseFor(query, response.copyOf().also { it[1] = 0 }, response.size))
        assertFalse(DnsPacketCodec.isResponseFor(query, response.copyOf().also { it[2] = 1 }, response.size))
    }

    @Test
    fun `question string cannot leak a domain through toString`() {
        val query = DnsPacketCodec.query("private.example", 1, 5)
        val parsed = DnsPacketCodec.parseQuery(query) as DnsPacketCodec.ParseResult.Valid
        assertFalse(parsed.question.toString().contains("private"))
    }
}
