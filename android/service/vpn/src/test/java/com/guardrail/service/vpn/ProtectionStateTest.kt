package com.guardrail.service.vpn

import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.HealthEvidencePolicy
import com.guardrail.core.model.LocalProtectionEvidence
import com.guardrail.core.model.ProtectionReason
import com.guardrail.core.model.ProtectionState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionStateTest {

    private val clock = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `a new process is unverified and owns no tunnel`() {
        val monitor = LocalProtectionMonitor(clock)
        val status = monitor.status.value
        assertEquals(ProtectionState.UNVERIFIED, status.state)
        assertEquals(ProtectionReason.PROCESS_START, status.reason)
        assertFalse(status.tunnelOwned)
        assertFalse(status.serviceActive)
    }

    @Test
    fun `starting and establishing do not claim protection`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.starting(foreground = true)
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        monitor.established()
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertTrue(monitor.status.value.tunnelOwned)
        assertTrue(monitor.status.value.foregroundService)
    }

    @Test
    fun `healthy dns without a policy is degraded not protected`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.starting(foreground = true)
        monitor.established()
        monitor.forwardingHealthy(policyVerified = false)
        assertEquals(ProtectionState.DEGRADED, monitor.status.value.state)
        assertEquals(ProtectionReason.PASS_THROUGH_NO_POLICY, monitor.status.value.reason)
        assertFalse(monitor.status.value.evidence.allPassed)
    }

    @Test
    fun `upstream failure degrades and network loss is offline`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.established()
        monitor.upstreamFailure()
        assertEquals(ProtectionState.DEGRADED, monitor.status.value.state)
        assertEquals(ProtectionReason.UPSTREAM_FAILURE, monitor.status.value.reason)

        monitor.networkUnavailable()
        assertEquals(ProtectionState.OFFLINE_OR_UNREACHABLE, monitor.status.value.state)
        assertEquals(ProtectionReason.NETWORK_UNAVAILABLE, monitor.status.value.reason)
    }

    @Test
    fun `revocation and user stop fail closed`() {
        val revoked = LocalProtectionMonitor(clock)
        revoked.established()
        revoked.revoked()
        assertEquals(ProtectionState.DISABLED, revoked.status.value.state)
        assertFalse(revoked.status.value.tunnelOwned)

        val stopped = LocalProtectionMonitor(clock)
        stopped.established()
        stopped.stopped()
        assertEquals(ProtectionState.DISABLED, stopped.status.value.state)
        assertEquals(ProtectionReason.USER_STOPPED, stopped.status.value.reason)
    }

    @Test
    fun `permission denial and start failure stay disabled`() {
        val denied = LocalProtectionMonitor(clock)
        denied.permissionDenied()
        assertEquals(ProtectionState.DISABLED, denied.status.value.state)
        assertEquals(ProtectionReason.PERMISSION_DENIED, denied.status.value.reason)

        val failed = LocalProtectionMonitor(clock)
        failed.startFailed()
        assertEquals(ProtectionState.DISABLED, failed.status.value.state)
        assertEquals(ProtectionReason.SERVICE_START_FAILED, failed.status.value.reason)
    }

    @Test
    fun `tunnel loss is unverified and clears ownership`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.established()
        monitor.tunnelLost()
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(ProtectionReason.TUNNEL_LOST, monitor.status.value.reason)
        assertFalse(monitor.status.value.tunnelOwned)
    }

    @Test
    fun `late health reports cannot restore ownership after tunnel loss`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.starting(foreground = true)
        monitor.established()
        monitor.forwardingHealthy(policyVerified = false)
        monitor.tunnelLost()

        monitor.forwardingHealthy(policyVerified = false)
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(ProtectionReason.TUNNEL_LOST, monitor.status.value.reason)
        assertFalse(monitor.status.value.tunnelOwned)
        assertFalse(monitor.status.value.serviceActive)

        monitor.upstreamFailure()
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(ProtectionReason.TUNNEL_LOST, monitor.status.value.reason)

        monitor.networkUnavailable()
        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(ProtectionReason.TUNNEL_LOST, monitor.status.value.reason)
    }

    @Test
    fun `revocation keeps its neutral reason`() {
        val monitor = LocalProtectionMonitor(clock)
        monitor.established()
        monitor.revoked()
        assertEquals(ProtectionState.DISABLED, monitor.status.value.state)
        assertEquals(ProtectionReason.VPN_REVOKED, monitor.status.value.reason)
    }

    @Test
    fun `only a verified policy plus all local checks can be protected`() {
        val all = LocalProtectionEvidence(true, true, true, true)
        assertEquals(ProtectionState.PROTECTED, ProtectionEvaluator.evaluate(all).state)
        assertEquals(
            ProtectionState.DEGRADED,
            ProtectionEvaluator.evaluate(all.copy(policyVerified = false)).state,
        )
        assertEquals(
            ProtectionState.DEGRADED,
            ProtectionEvaluator.evaluate(all.copy(resolverHealthy = false)).state,
        )
        assertEquals(
            ProtectionState.UNVERIFIED,
            ProtectionEvaluator.evaluate(all.copy(freshTun = false)).state,
        )
        assertEquals(
            ProtectionState.DEGRADED,
            ProtectionEvaluator.evaluate(all, healthFresh = false).state,
        )
        assertEquals(
            ProtectionReason.HEALTH_EVIDENCE_STALE,
            ProtectionEvaluator.evaluate(all, healthFresh = false).reason,
        )
    }

    @Test
    fun `established tunnel has no live health evidence until a check succeeds`() {
        val mutableClock = TestClock(Instant.parse("2026-11-17T12:00:00Z"))
        val monitor = LocalProtectionMonitor(mutableClock)
        monitor.starting(foreground = true)
        monitor.established()

        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(HealthEvidenceFreshness.MISSING, monitor.status.value.healthFreshness)
        assertFalse(monitor.status.value.isLive)
        assertEquals(null, monitor.status.value.healthEvidenceAt)
    }

    @Test
    fun `health evidence becomes stale without changing tunnel ownership`() {
        val start = Instant.parse("2026-11-17T12:00:00Z")
        val mutableClock = TestClock(start)
        val monitor = LocalProtectionMonitor(mutableClock)
        monitor.starting(foreground = true)
        monitor.established()
        monitor.forwardingHealthy(policyVerified = true)
        assertEquals(ProtectionState.PROTECTED, monitor.status.value.state)
        assertTrue(monitor.status.value.isLive)
        assertTrue(monitor.status.value.tunnelOwned)

        mutableClock.now = start.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS)
        monitor.refreshHealthFreshness()
        assertEquals(ProtectionState.PROTECTED, monitor.status.value.state)

        mutableClock.now = start.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS + 1)
        monitor.refreshHealthFreshness()
        assertEquals(ProtectionState.DEGRADED, monitor.status.value.state)
        assertEquals(ProtectionReason.HEALTH_EVIDENCE_STALE, monitor.status.value.reason)
        assertEquals(HealthEvidenceFreshness.STALE, monitor.status.value.healthFreshness)
        assertFalse(monitor.status.value.isLive)
        assertTrue(monitor.status.value.tunnelOwned)
        assertTrue(monitor.status.value.serviceActive)
    }

    @Test
    fun `stale evidence stays stale when the clock moves backwards`() {
        val start = Instant.parse("2026-11-17T12:00:00Z")
        val mutableClock = TestClock(start)
        val monitor = LocalProtectionMonitor(mutableClock)
        monitor.starting(foreground = true)
        monitor.established()
        monitor.forwardingHealthy(policyVerified = true)

        mutableClock.now = start.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS + 1)
        monitor.refreshHealthFreshness()
        assertEquals(HealthEvidenceFreshness.STALE, monitor.status.value.healthFreshness)

        mutableClock.now = start
        monitor.refreshHealthFreshness()
        assertEquals(HealthEvidenceFreshness.STALE, monitor.status.value.healthFreshness)
        assertEquals(ProtectionState.DEGRADED, monitor.status.value.state)
        assertFalse(monitor.status.value.isLive)
    }

    @Test
    fun `only a new successful check can refresh stale evidence`() {
        val start = Instant.parse("2026-11-17T12:00:00Z")
        val mutableClock = TestClock(start)
        val monitor = LocalProtectionMonitor(mutableClock)
        monitor.starting(foreground = true)
        monitor.established()
        monitor.forwardingHealthy(policyVerified = true)

        mutableClock.now = start.plusSeconds(HealthEvidencePolicy.MAX_AGE_SECONDS + 1)
        monitor.refreshHealthFreshness()
        assertEquals(HealthEvidenceFreshness.STALE, monitor.status.value.healthFreshness)

        monitor.forwardingHealthy(policyVerified = true)
        assertEquals(HealthEvidenceFreshness.FRESH, monitor.status.value.healthFreshness)
        assertEquals(ProtectionState.PROTECTED, monitor.status.value.state)
        assertTrue(monitor.status.value.isLive)
    }

    @Test
    fun `old session callbacks cannot refresh a newer session`() {
        val start = Instant.parse("2026-11-17T12:00:00Z")
        val monitor = LocalProtectionMonitor(TestClock(start))
        val first = monitor.starting(foreground = true)
        monitor.established(sessionId = first)
        monitor.forwardingHealthy(policyVerified = true, sessionId = first)
        assertEquals(ProtectionState.PROTECTED, monitor.status.value.state)

        val second = monitor.starting(foreground = true)
        assertEquals(second, first + 1)
        monitor.forwardingHealthy(policyVerified = true, sessionId = first)
        monitor.upstreamFailure(sessionId = first)
        monitor.networkUnavailable(sessionId = first)

        assertEquals(ProtectionState.UNVERIFIED, monitor.status.value.state)
        assertEquals(HealthEvidenceFreshness.MISSING, monitor.status.value.healthFreshness)
        assertFalse(monitor.status.value.isLive)

        monitor.established(sessionId = second)
        monitor.forwardingHealthy(policyVerified = true, sessionId = second)
        assertEquals(ProtectionState.PROTECTED, monitor.status.value.state)
        assertTrue(monitor.status.value.isLive)
    }
}

private class TestClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}
