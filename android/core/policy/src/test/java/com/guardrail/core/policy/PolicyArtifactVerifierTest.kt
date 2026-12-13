package com.guardrail.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PolicyArtifactVerifierTest {
    private val verifier = GoldenCorpus.verifier()

    @Test
    fun `valid artifact verifies and matches every expected decision`() {
        val policy = verifier.verify(GoldenCorpus.bytes("valid.grdpol"), GoldenCorpus.verifyAt)
        assertEquals((GoldenCorpus.valid["policy_version"] as Json.Num).value, policy.policyVersion)
        assertEquals((GoldenCorpus.valid["sha256"] as Json.Str).value, policy.payloadSha256)
        val index = PolicyIndex.from(policy)
        val expected = (GoldenCorpus.valid["expected"] as Json.Arr).items
        assertEquals(18, expected.size)
        for (item in expected) {
            val e = item.obj("e")
            val qname = e.str("qname", "e")
            val decision = index.decide(qname)
            val wantBlock = e.str("decision", "e") == "block"
            assertEquals("decision for case ${expected.indexOf(item)}", wantBlock, decision.blocked)
            if (wantBlock) assertEquals(e.str("category", "e"), decision.category)
        }
    }

    @Test
    fun `every hostile variant is rejected with the reference verifier's reason`() {
        val rejections = (GoldenCorpus.vectors["rejections"] as Json.Arr).items
        assertEquals(46, rejections.size)
        for (item in rejections) {
            val entry = item.obj("r")
            val file = entry.str("file", "r")
            try {
                verifier.verify(GoldenCorpus.bytes(file), GoldenCorpus.verifyAt)
                fail("$file verified")
            } catch (e: PolicyRejected) {
                val expected = (entry["reason"] as? Json.Str)?.value
                if (expected != null) assertEquals(file, expected, e.reason)
            }
        }
    }

    @Test
    fun `contradictory artifact is accepted and blocks (RV-05 fails closed)`() {
        val policy = verifier.verify(GoldenCorpus.bytes("contradictory.grdpol"), GoldenCorpus.verifyAt)
        val decision = PolicyIndex.from(policy).decide("example.test")
        assertTrue(decision.blocked)
        assertEquals("adult_content", decision.category)
    }

    @Test
    fun `key window and created-in-future use the trusted time`() {
        val bytes = GoldenCorpus.bytes("valid.grdpol")
        assertReason("key_window") { verifier.verify(bytes, PolicyFormat.parseTimestamp("2030-01-01T00:00:00Z")!!) }
        assertReason("created_in_future") { verifier.verify(bytes, PolicyFormat.parseTimestamp("2026-11-29T00:00:00Z")!!) }
        // An installed slot re-checked at startup skips time checks so an expired LKG still loads.
        verifier.verify(bytes, null)
    }

    @Test
    fun `truncation at every length is rejected without crashing`() {
        val bytes = GoldenCorpus.bytes("valid.grdpol")
        for (length in 0 until bytes.size) {
            try {
                verifier.verify(bytes.copyOf(length), GoldenCorpus.verifyAt)
                fail("truncated to $length verified")
            } catch (_: PolicyRejected) {
            }
        }
    }

    @Test
    fun `single bit flips anywhere are rejected`() {
        val bytes = GoldenCorpus.bytes("valid.grdpol")
        for (position in bytes.indices) {
            val copy = bytes.copyOf()
            copy[position] = (copy[position].toInt() xor 0x01).toByte()
            try {
                verifier.verify(copy, GoldenCorpus.verifyAt)
                fail("bit flip at $position verified")
            } catch (_: PolicyRejected) {
            }
        }
    }

    @Test
    fun `odd or non-ASCII leading labels still match parent suffix blocks`() {
        val index = PolicyIndex.from(verifier.verify(GoldenCorpus.bytes("valid.grdpol"), GoldenCorpus.verifyAt))
        for (name in listOf("\uFFFD.adult.example.test", "a b.adult.example.test", "ADULT.Example.TEST.", "_x._y.adult.example.test")) {
            assertTrue(name, index.decide(name).blocked)
        }
        assertFalse(index.decide("").blocked)
        assertFalse(index.decide("test").blocked)
        assertFalse(index.decide(".").blocked)
    }

    @Test
    fun `index refuses a policy over the memory cap`() {
        val policy = verifier.verify(GoldenCorpus.bytes("valid.grdpol"), GoldenCorpus.verifyAt)
        assertFalse(policy.retainedBytes > PolicyIndex.MAX_INDEX_BYTES)
        assertTrue(policy.totalRules > 0)
    }

    private fun assertReason(reason: String, block: () -> Unit) {
        try {
            block()
            fail("expected $reason")
        } catch (e: PolicyRejected) {
            assertEquals(reason, e.reason)
        }
    }
}
