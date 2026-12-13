package com.guardrail.core.policy

/**
 * Time model for policy freshness (PO-05). The device clock is not trusted on
 * its own: a persisted wall-clock floor catches rollback, and elapsed realtime
 * within one boot catches a wall clock moved backwards.
 */
interface PolicyClock {
    /** Wall clock, epoch seconds. */
    fun wallSeconds(): Long

    /** Monotonic time since boot, milliseconds (`SystemClock.elapsedRealtime()` on Android). */
    fun elapsedMillis(): Long

    /** Identifies the current boot; a change means elapsed time restarted. */
    fun bootId(): String
}

enum class Freshness {
    /** Within the signed lifetime on a trusted clock. */
    FRESH,

    /** Past `expires_at`: still enforced as the last known good, but not PROTECTED. */
    EXPIRED,

    /** The clock cannot be trusted (rollback or far-off wall time). Enforce; not PROTECTED. */
    TIME_UNTRUSTED,
}

/** Persisted clock evidence, kept in the policy state file. */
data class ClockEvidence(
    /** Highest wall time ever observed as trusted (epoch seconds). */
    val wallFloor: Long,
    val bootId: String,
    /** Wall and elapsed time sampled together on [bootId]. */
    val anchorWall: Long,
    val anchorElapsedMillis: Long,
)

object PolicyTime {
    const val SKEW_SECONDS = 24L * 3600

    /**
     * Whether a newly downloaded artifact may be accepted now. First use (TOFU)
     * needs wall time within ±24h of `created_at` and not past `expires_at`.
     */
    fun checkInstall(created: Long, expires: Long, wall: Long, evidence: ClockEvidence?, clock: PolicyClock) {
        val trusted = trustedWall(wall, evidence, clock) ?: throw PolicyRejected("policy_time_untrusted")
        ensure(created <= trusted + SKEW_SECONDS, "created_in_future")
        ensure(trusted <= created + SKEW_SECONDS || evidence != null, "policy_time_untrusted")
        ensure(trusted <= expires, "policy_expired")
    }

    /** Freshness of the active policy; expiry is strict (`W > E`), with no grace. */
    fun freshness(expires: Long, evidence: ClockEvidence?, clock: PolicyClock): Freshness {
        val trusted = trustedWall(clock.wallSeconds(), evidence, clock) ?: return Freshness.TIME_UNTRUSTED
        return if (trusted > expires) Freshness.EXPIRED else Freshness.FRESH
    }

    /** New evidence after a trusted observation; the floor never moves back. */
    fun advance(evidence: ClockEvidence?, clock: PolicyClock): ClockEvidence {
        val wall = clock.wallSeconds()
        val floor = maxOf(evidence?.wallFloor ?: wall, wall)
        return ClockEvidence(floor, clock.bootId(), wall, clock.elapsedMillis())
    }

    /**
     * Returns the wall time to use, or null when the clock looks rolled back:
     * more than 24h under the persisted floor, or, on the same boot, more than
     * 24h behind what elapsed realtime says it must be.
     */
    internal fun trustedWall(wall: Long, evidence: ClockEvidence?, clock: PolicyClock): Long? {
        if (evidence == null) return wall
        if (wall < evidence.wallFloor - SKEW_SECONDS) return null
        if (evidence.bootId == clock.bootId()) {
            val elapsed = (clock.elapsedMillis() - evidence.anchorElapsedMillis) / 1000
            if (elapsed < 0) return null
            val expected = evidence.anchorWall + elapsed
            if (wall < expected - SKEW_SECONDS) return null
            return maxOf(wall, expected)
        }
        return maxOf(wall, evidence.wallFloor)
    }
}
