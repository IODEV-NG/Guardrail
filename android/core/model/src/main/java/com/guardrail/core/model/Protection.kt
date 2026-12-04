package com.guardrail.core.model

import java.time.Instant

/**
 * The five user-visible protection states. The wire vocabulary is separate from
 * the server's persisted enum so an unknown future value fails closed instead of
 * being rendered as a safe-looking state.
 */
enum class ProtectionReason {
    PROCESS_START,
    STARTING,
    PASS_THROUGH_NO_POLICY,
    UPSTREAM_FAILURE,
    NETWORK_UNAVAILABLE,
    VPN_REVOKED,
    PERMISSION_DENIED,
    SERVICE_START_FAILED,
    USER_STOPPED,
    TUNNEL_LOST,
    HEALTH_EVIDENCE_STALE,
    HEALTHY_POLICY,
}

enum class ProtectionState(val wireToken: String) {
    PROTECTED("protected"),
    DEGRADED("degraded"),
    UNVERIFIED("unverified"),
    DISABLED("disabled"),
    OFFLINE_OR_UNREACHABLE("offline_or_unreachable");

    companion object {
        fun fromWire(value: String): ProtectionState? =
            entries.firstOrNull { it.wireToken == value.lowercase() }
    }
}

/**
 * Evidence observed on this device. A server response alone is not evidence.
 */
data class LocalProtectionEvidence(
    val freshTun: Boolean,
    val policyVerified: Boolean,
    val resolverHealthy: Boolean,
    val dnsForwardingHealthy: Boolean,
) {
    val allPassed: Boolean
        get() = freshTun && policyVerified && resolverHealthy && dnsForwardingHealthy
}

/**
 * A status read plus its provenance. [isLive] is true only when this process has
 * fresh local health evidence; a value restored from disk is never live.
 * [displayState] is the authoritative state for every UI component.
 */
data class ProtectionSnapshot(
    val state: ProtectionState,
    val evidence: LocalProtectionEvidence?,
    val lastHeartbeatAt: Instant?,
    val evaluatedAt: Instant,
    val policyVersion: Int?,
    val policyVersionLatest: Int?,
    val isLive: Boolean,
    val cachedAt: Instant? = null,
    /** Last successful local DNS/upstream health observation, if any. */
    val healthEvidenceAt: Instant? = null,
    val healthFreshness: HealthEvidenceFreshness = HealthEvidenceFreshness.MISSING,
    val backendAcknowledged: Boolean = false,
    /** True only for the labelled M1 preview repository; never a server field. */
    val isDemo: Boolean = false,
    /** Local-only explanation of why the state was chosen. Never a server field. */
    val localReason: ProtectionReason? = null,
) {
    /**
     * The state the UI may render. `PROTECTED` requires a live read and all four
     * local checks. A persisted value or a backend acknowledgement alone can
     * never produce it.
     */
    val displayState: ProtectionState
        get() = when {
            state == ProtectionState.PROTECTED &&
                (
                    !isLive ||
                        healthFreshness != HealthEvidenceFreshness.FRESH ||
                        evidence?.allPassed != true
                    ) -> ProtectionState.UNVERIFIED
            else -> state
        }

    /** A persisted snapshot is cached; a live local status with no evidence is not. */
    val isCached: Boolean
        get() = cachedAt != null && !isLive
}

data class ProtectionPolicy(
    val adultContent: Boolean,
    val adultAds: Boolean,
    val safeSearch: Boolean,
    val youtubeRestrictedMode: Boolean,
    val knownProxies: Boolean,
    val policyVersion: Int,
    val updatedAt: Instant,
)
