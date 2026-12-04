package com.guardrail.service.vpn

import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.HealthEvidencePolicy
import com.guardrail.core.model.LocalProtectionEvidence
import com.guardrail.core.model.ProtectionReason
import com.guardrail.core.model.ProtectionState
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LocalProtectionStatus(
    val state: ProtectionState,
    val reason: ProtectionReason,
    val evidence: LocalProtectionEvidence,
    val evaluatedAt: Instant,
    val healthEvidenceAt: Instant?,
    val healthFreshness: HealthEvidenceFreshness,
    val sessionStartedAt: Instant,
    val serviceActive: Boolean,
    val tunnelOwned: Boolean,
    val foregroundService: Boolean,
) {
    /**
     * True only when the last successful local health check is fresh. Tunnel
     * ownership and service liveness are represented separately.
     */
    val isLive: Boolean
        get() = healthFreshness == HealthEvidenceFreshness.FRESH

    fun freshnessAt(now: Instant): HealthEvidenceFreshness =
        HealthEvidencePolicy.freshness(healthEvidenceAt, sessionStartedAt, now)

    companion object {
        fun processStart(now: Instant) = LocalProtectionStatus(
            state = ProtectionState.UNVERIFIED,
            reason = ProtectionReason.PROCESS_START,
            evidence = LocalProtectionEvidence(false, false, false, false),
            evaluatedAt = now,
            healthEvidenceAt = null,
            healthFreshness = HealthEvidenceFreshness.MISSING,
            sessionStartedAt = now,
            serviceActive = false,
            tunnelOwned = false,
            foregroundService = false,
        )
    }
}

data class ProtectionEvaluation(
    val state: ProtectionState,
    val reason: ProtectionReason,
)

/**
 * The only local state evaluation. No server acknowledgement or persisted value
 * can call this with [ProtectionState.PROTECTED]; a policy must be explicitly
 * verified, all evidence must pass, and the health observation must be fresh.
 */
object ProtectionEvaluator {
    fun evaluate(
        evidence: LocalProtectionEvidence,
        healthFresh: Boolean = true,
    ): ProtectionEvaluation = when {
        !evidence.freshTun -> ProtectionEvaluation(
            ProtectionState.UNVERIFIED,
            ProtectionReason.TUNNEL_LOST,
        )
        !healthFresh -> ProtectionEvaluation(
            ProtectionState.DEGRADED,
            ProtectionReason.HEALTH_EVIDENCE_STALE,
        )
        !evidence.resolverHealthy || !evidence.dnsForwardingHealthy -> ProtectionEvaluation(
            ProtectionState.DEGRADED,
            ProtectionReason.UPSTREAM_FAILURE,
        )
        !evidence.policyVerified -> ProtectionEvaluation(
            ProtectionState.DEGRADED,
            ProtectionReason.PASS_THROUGH_NO_POLICY,
        )
        else -> ProtectionEvaluation(
            ProtectionState.PROTECTED,
            ProtectionReason.HEALTHY_POLICY,
        )
    }
}

@Singleton
class LocalProtectionMonitor @Inject constructor(
    private val clock: Clock,
) {
    private val mutableStatus = MutableStateFlow(
        LocalProtectionStatus.processStart(clock.instant()),
    )
    val status: StateFlow<LocalProtectionStatus> = mutableStatus.asStateFlow()

    private var activeSessionId = 0L

    /**
     * Starts a monitor session. The service passes its own generation so a late
     * result from an older tunnel cannot be accepted into this session.
     */
    fun starting(foreground: Boolean, sessionId: Long? = null): Long {
        val session = sessionId ?: (activeSessionId + 1)
        activeSessionId = session
        val now = clock.instant()
        mutableStatus.value = LocalProtectionStatus(
            state = ProtectionState.UNVERIFIED,
            reason = ProtectionReason.STARTING,
            evidence = LocalProtectionEvidence(false, false, false, false),
            evaluatedAt = now,
            healthEvidenceAt = null,
            healthFreshness = HealthEvidenceFreshness.MISSING,
            sessionStartedAt = now,
            serviceActive = true,
            tunnelOwned = false,
            foregroundService = foreground,
        )
        return session
    }

    fun established(sessionId: Long? = null) {
        if (!accepts(sessionId)) return
        mutableStatus.update {
            it.copy(
                state = ProtectionState.UNVERIFIED,
                reason = ProtectionReason.STARTING,
                evidence = LocalProtectionEvidence(true, false, false, false),
                evaluatedAt = clock.instant(),
                healthEvidenceAt = null,
                healthFreshness = HealthEvidenceFreshness.MISSING,
                serviceActive = true,
                tunnelOwned = true,
            )
        }
    }

    fun forwardingHealthy(policyVerified: Boolean = false, sessionId: Long? = null) {
        if (!accepts(sessionId) || !hasCurrentTunnel()) return
        val now = clock.instant()
        // A clock anomaly or a timestamp before this session is not usable
        // evidence. Leave the existing conservative status untouched.
        if (HealthEvidencePolicy.freshness(now, mutableStatus.value.sessionStartedAt, now) !=
            HealthEvidenceFreshness.FRESH
        ) {
            return
        }
        updateEvidence(
            LocalProtectionEvidence(
                freshTun = true,
                policyVerified = policyVerified,
                resolverHealthy = true,
                dnsForwardingHealthy = true,
            ),
            healthEvidenceAt = now,
        )
    }

    fun upstreamFailure(sessionId: Long? = null) {
        if (!accepts(sessionId) || !hasCurrentTunnel()) return
        mutableStatus.update {
            val evidence = it.evidence.copy(
                freshTun = it.tunnelOwned,
                policyVerified = false,
                resolverHealthy = false,
                dnsForwardingHealthy = false,
            )
            it.copy(
                state = ProtectionState.DEGRADED,
                reason = ProtectionReason.UPSTREAM_FAILURE,
                evidence = evidence,
                evaluatedAt = clock.instant(),
                healthEvidenceAt = null,
                healthFreshness = HealthEvidenceFreshness.MISSING,
                serviceActive = true,
            )
        }
    }

    fun networkUnavailable(sessionId: Long? = null) {
        if (!accepts(sessionId) || !hasCurrentTunnel()) return
        mutableStatus.update {
            it.copy(
                state = ProtectionState.OFFLINE_OR_UNREACHABLE,
                reason = ProtectionReason.NETWORK_UNAVAILABLE,
                evidence = it.evidence.copy(
                    freshTun = it.tunnelOwned,
                    policyVerified = false,
                    resolverHealthy = false,
                    dnsForwardingHealthy = false,
                ),
                evaluatedAt = clock.instant(),
                healthEvidenceAt = null,
                healthFreshness = HealthEvidenceFreshness.MISSING,
                serviceActive = it.serviceActive,
            )
        }
    }

    /**
     * Moves a fresh health observation to stale without inventing a new DNS
     * result. Only a new successful health callback can make it fresh again.
     */
    fun refreshHealthFreshness(sessionId: Long? = null) {
        if (!accepts(sessionId)) return
        val current = mutableStatus.value
        if (!current.serviceActive || !current.tunnelOwned) return
        if (current.healthFreshness == HealthEvidenceFreshness.STALE ||
            current.healthFreshness == HealthEvidenceFreshness.INVALID
        ) {
            // A backwards clock jump must not restore stale evidence.
            return
        }
        val freshness = current.freshnessAt(clock.instant())
        if (freshness == HealthEvidenceFreshness.FRESH ||
            freshness == current.healthFreshness
        ) {
            return
        }
        val wasProtected = current.state == ProtectionState.PROTECTED
        mutableStatus.update {
            it.copy(
                state = if (wasProtected) ProtectionState.DEGRADED else it.state,
                reason = if (wasProtected) {
                    ProtectionReason.HEALTH_EVIDENCE_STALE
                } else {
                    it.reason
                },
                evaluatedAt = clock.instant(),
                healthFreshness = freshness,
            )
        }
    }

    fun tunnelLost(sessionId: Long? = null) {
        if (!accepts(sessionId)) return
        mutableStatus.update {
            it.copy(
                state = ProtectionState.UNVERIFIED,
                reason = ProtectionReason.TUNNEL_LOST,
                evidence = LocalProtectionEvidence(false, false, false, false),
                evaluatedAt = clock.instant(),
                healthEvidenceAt = null,
                healthFreshness = HealthEvidenceFreshness.MISSING,
                tunnelOwned = false,
                foregroundService = false,
                serviceActive = false,
            )
        }
    }

    fun revoked() {
        serviceInactive(ProtectionReason.VPN_REVOKED)
    }

    fun stopped() {
        serviceInactive(ProtectionReason.USER_STOPPED)
    }

    fun permissionDenied() {
        serviceInactive(ProtectionReason.PERMISSION_DENIED)
    }

    fun startFailed() {
        serviceInactive(ProtectionReason.SERVICE_START_FAILED)
    }

    private fun serviceInactive(reason: ProtectionReason) {
        mutableStatus.value = LocalProtectionStatus(
            state = ProtectionState.DISABLED,
            reason = reason,
            evidence = LocalProtectionEvidence(false, false, false, false),
            evaluatedAt = clock.instant(),
            healthEvidenceAt = null,
            healthFreshness = HealthEvidenceFreshness.MISSING,
            sessionStartedAt = clock.instant(),
            serviceActive = false,
            tunnelOwned = false,
            foregroundService = false,
        )
    }

    /**
     * A health result may refine evidence only while this process still owns a
     * live service/tunnel and the result belongs to the active session.
     */
    private fun hasCurrentTunnel(): Boolean =
        mutableStatus.value.serviceActive && mutableStatus.value.tunnelOwned

    private fun accepts(sessionId: Long?): Boolean =
        sessionId == null || sessionId == activeSessionId

    private fun updateEvidence(evidence: LocalProtectionEvidence, healthEvidenceAt: Instant) {
        val evaluation = ProtectionEvaluator.evaluate(evidence, healthFresh = true)
        mutableStatus.update {
            it.copy(
                state = evaluation.state,
                reason = evaluation.reason,
                evidence = evidence,
                evaluatedAt = clock.instant(),
                healthEvidenceAt = healthEvidenceAt,
                healthFreshness = HealthEvidenceFreshness.FRESH,
                serviceActive = true,
                tunnelOwned = evidence.freshTun,
            )
        }
    }
}
