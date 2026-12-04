package com.guardrail.core.model

import java.time.Duration
import java.time.Instant

/**
 * Freshness of the last successful local DNS/upstream health check.
 *
 * This is deliberately separate from tunnel ownership: owning a live TUN does
 * not prove that its DNS path is currently healthy.
 */
enum class HealthEvidenceFreshness {
    FRESH,
    STALE,
    MISSING,
    INVALID,
}

/**
 * One policy for every consumer of local health evidence.
 *
 * The service schedules a health check every 60 seconds, with a 3 second
 * timeout. Three intervals (180 seconds) tolerate two delayed or missed
 * attempts before evidence is labelled stale. That is long enough to avoid
 * flicker from normal scheduling jitter and short enough to catch a silently
 * stopped health path well before the 17-minute stale window observed in the
 * M4.1 runtime validation.
 */
object HealthEvidencePolicy {
    const val MAX_AGE_SECONDS: Long = 180L
    const val MAX_AGE_MINUTES: Int = 3

    val MAX_AGE: Duration = Duration.ofSeconds(MAX_AGE_SECONDS)

    fun freshness(
        observedAt: Instant?,
        sessionStartedAt: Instant?,
        now: Instant,
    ): HealthEvidenceFreshness {
        if (observedAt == null) return HealthEvidenceFreshness.MISSING
        if (sessionStartedAt == null) return HealthEvidenceFreshness.INVALID
        // A timestamp from the future, or from before this service session,
        // cannot be current evidence. This also covers a wall clock that moved
        // backwards after the observation.
        if (now.isBefore(sessionStartedAt)) return HealthEvidenceFreshness.INVALID
        if (observedAt.isBefore(sessionStartedAt)) return HealthEvidenceFreshness.INVALID
        if (observedAt.isAfter(now)) return HealthEvidenceFreshness.INVALID
        val age = Duration.between(observedAt, now)
        return if (age <= MAX_AGE) HealthEvidenceFreshness.FRESH else HealthEvidenceFreshness.STALE
    }
}
