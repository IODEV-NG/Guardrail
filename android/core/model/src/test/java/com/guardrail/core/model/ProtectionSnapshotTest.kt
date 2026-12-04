package com.guardrail.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionSnapshotTest {

    private val now = Instant.parse("2026-11-16T12:00:00Z")
    private val evidence = LocalProtectionEvidence(
        freshTun = true,
        policyVerified = true,
        resolverHealthy = true,
        dnsForwardingHealthy = true,
    )

    private fun snapshot(
        state: ProtectionState = ProtectionState.PROTECTED,
        localEvidence: LocalProtectionEvidence? = evidence,
        live: Boolean = true,
        acknowledged: Boolean = false,
        cachedAt: Instant? = null,
        freshness: HealthEvidenceFreshness =
            if (live) HealthEvidenceFreshness.FRESH else HealthEvidenceFreshness.MISSING,
        healthEvidenceAt: Instant? = if (live) now.minusSeconds(30) else null,
    ) = ProtectionSnapshot(
        state = state,
        evidence = localEvidence,
        lastHeartbeatAt = now,
        evaluatedAt = now,
        policyVersion = 7,
        policyVersionLatest = 7,
        isLive = live,
        cachedAt = cachedAt,
        healthEvidenceAt = healthEvidenceAt,
        healthFreshness = freshness,
        backendAcknowledged = acknowledged,
    )

    @Test
    fun `protected is displayed only from live local evidence`() {
        assertEquals(ProtectionState.PROTECTED, snapshot().displayState)
    }

    @Test
    fun `cached protected fails closed to unverified`() {
        assertEquals(ProtectionState.UNVERIFIED, snapshot(live = false).displayState)
    }

    @Test
    fun `backend acknowledgement alone can never produce protected`() {
        val result = snapshot(localEvidence = null, acknowledged = true).displayState
        assertEquals(ProtectionState.UNVERIFIED, result)
    }

    @Test
    fun `a cached protected state plus acknowledgement stays unverified`() {
        val result = snapshot(
            live = false,
            acknowledged = true,
            cachedAt = now.minusSeconds(300),
        ).displayState
        assertEquals(ProtectionState.UNVERIFIED, result)
        assertTrue(snapshot(live = false, cachedAt = now.minusSeconds(300)).isCached)
    }

    @Test
    fun `each failed local check fails closed`() {
        val failedChecks = listOf(
            evidence.copy(freshTun = false),
            evidence.copy(policyVerified = false),
            evidence.copy(resolverHealthy = false),
            evidence.copy(dnsForwardingHealthy = false),
        )
        failedChecks.forEach { partial ->
            assertEquals(ProtectionState.UNVERIFIED, snapshot(localEvidence = partial).displayState)
        }
    }

    @Test
    fun `non-protected states are not rewritten by provenance`() {
        ProtectionState.entries
            .filterNot { it == ProtectionState.PROTECTED }
            .forEach { state ->
                assertEquals(state, snapshot(state = state, live = false).displayState)
            }
    }

    @Test
    fun `stale health evidence cannot produce protected`() {
        val result = snapshot(
            live = false,
            freshness = HealthEvidenceFreshness.STALE,
            healthEvidenceAt = now.minusSeconds(600),
        ).displayState
        assertEquals(ProtectionState.UNVERIFIED, result)
    }

    @Test
    fun `missing and invalid health evidence cannot produce protected`() {
        listOf(HealthEvidenceFreshness.MISSING, HealthEvidenceFreshness.INVALID).forEach { freshness ->
            assertEquals(
                ProtectionState.UNVERIFIED,
                snapshot(live = false, freshness = freshness, healthEvidenceAt = null).displayState,
            )
        }
    }

    @Test
    fun `cached provenance is visible to the UI`() {
        assertTrue(snapshot(live = false, cachedAt = now.minusSeconds(300)).isCached)
        assertFalse(snapshot(live = false).isCached)
        assertFalse(snapshot().isCached)
    }

    @Test
    fun `unknown wire state is not guessed`() {
        assertEquals(null, ProtectionState.fromWire("future_state"))
        assertEquals(ProtectionState.DISABLED, ProtectionState.fromWire("DISABLED"))
    }
}
