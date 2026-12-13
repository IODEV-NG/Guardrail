package com.guardrail.core.policy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class RuleGrammarAndJsonTest {
    @Test
    fun `rule grammar matches the reference reasons`() {
        assertNull(RuleGrammar.check("example.test"))
        assertNull(RuleGrammar.check("xn--bcher-kva.test"))
        assertNull(RuleGrammar.check("a-b.c1.test"))
        val cases = mapOf(
            "" to "domain_length",
            "test" to "label_count",
            "a..test" to "empty_label",
            "-a.test" to "label_charset",
            "a-.test" to "label_charset",
            "A.test" to "label_charset",
            "_a.test" to "label_charset",
            "ab--c.test" to "reserved_hyphens",
            "xn--99999999.test" to "bad_a_label",
            "xn--abc-.test" to "label_charset",
            "xn--zz.test" to "bad_a_label",
            "1.2.3.4" to "ip_literal",
            "${"a".repeat(64)}.test" to "label_length",
            "é.test" to "non_ascii",
        )
        for ((domain, reason) in cases) assertEquals(domain, reason, RuleGrammar.check(domain))
        // 127 one-byte labels is exactly 253 bytes: the most labels a valid domain can have.
        assertNull(RuleGrammar.check((1..126).joinToString(".") { "a" } + ".b"))
        assertEquals("domain_length", RuleGrammar.check((1..127).joinToString(".") { "a" } + ".b"))
    }

    @Test
    fun `strict json rejects what the reference rejects`() {
        val cases = mapOf(
            """{"a":1,"a":2}""" to "duplicate_key",
            """{"a":1.0}""" to "float_not_permitted",
            """{"a":1e3}""" to "float_not_permitted",
            """{"a":-1}""" to "negative_integer",
            """{"a":null}""" to "null_not_permitted",
            """{"a":9007199254740992}""" to "integer_out_of_range",
            """{"a":"\ud800"}""" to "lone_surrogate",
            "{\"a\":\"é\"}" to "non_nfc_string",
            """{"a":01}""" to "malformed_json",
            """{"a":1} x""" to "malformed_json",
            "[".repeat(18) + "]".repeat(18) to "too_deep",
        )
        for ((text, reason) in cases) {
            try {
                StrictJson.parse(text.toByteArray())
                fail(text)
            } catch (e: JsonRejected) {
                assertEquals(text, reason, e.reason)
            }
        }
        try {
            StrictJson.parse(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), '1'.code.toByte()))
            fail("bom")
        } catch (e: JsonRejected) {
            assertEquals("bom", e.reason)
        }
    }

    @Test
    fun `canonical output sorts keys by UTF-16 units and escapes minimally`() {
        val value = StrictJson.parse("""{"b":[true,false,0],"a":"x\"\n\u0001","é":1,"😀":2,"z":3}""".toByteArray())
        val expected = "{\"a\":\"x\\\"\\n\\u0001\",\"b\":[true,false,0],\"z\":3,\"é\":1,\"😀\":2}"
        assertArrayEquals(expected.toByteArray(), StrictJson.canonicalize(value))
    }
}

class PunycodeDifferentialTest {
    /** 400 random label bodies, each marked valid or not by Python's RFC 3492 codec. */
    @Test
    fun `punycode validity matches the reference codec`() {
        val lines = requireNotNull(javaClass.getResourceAsStream("/punycode-differential.txt")).bufferedReader().readLines()
        org.junit.Assert.assertEquals(400, lines.size)
        for (line in lines) {
            val (body, flag) = line.split(' ')
            val bytes = body.toByteArray()
            org.junit.Assert.assertEquals(body, flag == "1", Punycode.isValidALabelBody(bytes, 0, bytes.size))
        }
    }
}
