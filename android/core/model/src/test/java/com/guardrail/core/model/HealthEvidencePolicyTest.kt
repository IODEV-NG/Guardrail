package com.guardrail.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthEvidencePolicyTest {

    private val sessionStart = Instant.parse("2026-11-18T12:00:00Z")

    @Test
    fun `fresh evidence within the threshold is accepted`() {
        assertEquals(
            HealthEvidenceFreshness.FRESH,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart.plusSeconds(60),
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(120),
            ),
        )
    }

    @Test
    fun `evidence at exactly the threshold is still fresh`() {
        assertEquals(
            HealthEvidenceFreshness.FRESH,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart,
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS),
            ),
        )
    }

    @Test
    fun `evidence older than the threshold is stale`() {
        assertEquals(
            HealthEvidenceFreshness.STALE,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart,
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS + 1),
            ),
        )
    }

    @Test
    fun `missing evidence is not fresh`() {
        assertEquals(
            HealthEvidenceFreshness.MISSING,
            HealthEvidencePolicy.freshness(
                observedAt = null,
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(60),
            ),
        )
    }

    @Test
    fun `a future timestamp is invalid`() {
        assertEquals(
            HealthEvidenceFreshness.INVALID,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart.plusSeconds(1),
                sessionStartedAt = sessionStart,
                now = sessionStart,
            ),
        )
    }

    @Test
    fun `a timestamp from before this session is invalid`() {
        assertEquals(
            HealthEvidenceFreshness.INVALID,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart.minusSeconds(1),
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(60),
            ),
        )
    }

    @Test
    fun `a backwards clock cannot make old evidence current`() {
        assertEquals(
            HealthEvidenceFreshness.INVALID,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart.plusSeconds(120),
                sessionStartedAt = sessionStart,
                now = sessionStart.plusSeconds(60),
            ),
        )
    }

    @Test
    fun `a missing session boundary is invalid rather than trusted`() {
        assertEquals(
            HealthEvidenceFreshness.INVALID,
            HealthEvidencePolicy.freshness(
                observedAt = sessionStart,
                sessionStartedAt = null,
                now = sessionStart.plusSeconds(60),
            ),
        )
    }
}
