package com.guardrail.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactedLoggingTest {

    @Test
    fun `allowlisted fields survive and secrets are dropped`() {
        val output = Redaction.render(
            "protection.status",
            mapOf(
                "state" to "protected",
                "policy_version" to "7",
                "access_token" to "secret-token",
                "email" to "person@example.test",
                "url" to "https://example.test/path",
                "raw_body" to "{\"private\":true}",
            ),
        )
        assertEquals("event=protection.status policy_version=7 state=protected", output)
        assertFalse(output.contains("secret-token"))
        assertFalse(output.contains("person@example.test"))
        assertFalse(output.contains("example.test"))
    }

    @Test
    fun `logger adapter uses the same allowlist`() {
        val lines = mutableListOf<String>()
        val logger = AllowlistRedactedLogger(lines::add)
        logger.event(
            "alert.delivery",
            mapOf("delivery_class" to "offline", "attempts" to "3", "token" to "do-not-log"),
        )
        assertEquals(
            "event=alert.delivery attempts=3 delivery_class=offline",
            lines.single(),
        )
    }

    @Test
    fun `event names are bounded and sanitised`() {
        val output = Redaction.render("state\n" + "x".repeat(200), emptyMap())
        assertTrue(output.startsWith("event=statex"))
        assertTrue(output.length <= "event=".length + 80)
    }
}
