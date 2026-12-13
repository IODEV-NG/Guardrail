package com.guardrail.core.policy

import java.util.concurrent.atomic.AtomicReference

/** Facts the protection state machine may use. */
data class PolicyEvidence(
    /** A verified policy is loaded and answering DNS lookups. */
    val enforcing: Boolean,
    /** Enforcing, fresh on a trusted clock, and covering the backend's required categories. */
    val policyVerified: Boolean,
    val freshness: Freshness?,
    val policyVersion: Long?,
)

enum class UpdateResult {
    /** No descriptor (DT-01), or the descriptor names the policy already active. */
    UNCHANGED,
    INSTALLED,

    /** Lower version than already accepted (DT-21): ignored, LKG kept. */
    DOWNGRADE_IGNORED,

    /** Artifact gone (DT-14) or temporarily unavailable (DT-15): LKG kept. */
    RETRY_LATER,

    /** Descriptor, download or artifact failed a check: LKG kept. */
    REJECTED,
}

/**
 * The live policy for the DNS path. [decide] reads one immutable snapshot from
 * an [AtomicReference], so lookups never block and an install swaps the whole
 * index at once (DT-22: the old snapshot serves DNS until the new one is ready).
 *
 * With no snapshot every name is forwarded and nothing claims PROTECTED.
 */
class PolicyRuntime(
    private val store: PolicyStore,
    private val fetcher: ArtifactFetcher,
    private val clock: PolicyClock,
    private val onRejected: (String) -> Unit = {},
) {
    private val current = AtomicReference<InstalledPolicy?>(null)

    /** Loads the last known good from disk. Call once at service start, off the main thread. */
    fun start() {
        current.set(store.load())
    }

    fun decide(qname: String): PolicyDecision =
        current.get()?.index?.decide(qname) ?: PolicyDecision.FORWARD

    fun evidence(): PolicyEvidence {
        val installed = current.get() ?: return PolicyEvidence(false, false, null, null)
        val freshness = PolicyTime.freshness(installed.policy.expiresAt, installed.state.clock, clock)
        return PolicyEvidence(
            enforcing = true,
            policyVerified = freshness == Freshness.FRESH && installed.state.requiredCategoriesMet,
            freshness = freshness,
            policyVersion = installed.policy.policyVersion,
        )
    }

    /**
     * Applies the artifact the authenticated policy response names. Never
     * blocks DNS: lookups keep using the current snapshot throughout.
     */
    fun update(target: PolicyTarget): UpdateResult {
        val descriptor = target.descriptor ?: return UpdateResult.UNCHANGED
        val active = current.get()
        val state = active?.state
        if (state != null && target.policyVersion < state.highestAcceptedVersion) return UpdateResult.DOWNGRADE_IGNORED
        if (state != null && target.policyVersion == state.activeVersion && active.policy.payloadSha256 == descriptor.sha256) {
            return UpdateResult.UNCHANGED
        }
        val maxBytes = (descriptor.size + 12 + PolicyFormat.MAX_MANIFEST_BYTES)
            .coerceAtMost(PolicyFormat.MAX_CONTAINER_BYTES.toLong()).toInt()
        val bytes = when (val result = fetcher.fetch(descriptor, maxBytes)) {
            is FetchResult.Success -> result.bytes
            FetchResult.Gone, FetchResult.RetryLater -> return UpdateResult.RETRY_LATER
            is FetchResult.Refused -> return rejected("fetch_${result.reason}")
        }
        return try {
            val evidence = state?.clock
            val wall = clock.wallSeconds()
            val installed = store.install(
                container = bytes,
                current = state,
                precheck = { policy ->
                    PolicyTime.checkInstall(policy.createdAt, policy.expiresAt, wall, evidence, clock)
                    PolicyDescriptors.checkAgainstManifest(target, policy)
                    true
                },
                clock = PolicyTime.advance(evidence, clock),
                nowEpochSeconds = PolicyTime.trustedWall(wall, evidence, clock) ?: throw PolicyRejected("policy_time_untrusted"),
            )
            current.set(installed)
            UpdateResult.INSTALLED
        } catch (e: PolicyRejected) {
            rejected(e.reason)
        }
    }

    /** Records a trusted clock observation so rollback can be detected later. */
    fun recordClock() {
        val installed = current.get() ?: return
        if (PolicyTime.trustedWall(clock.wallSeconds(), installed.state.clock, clock) == null) return
        val state = store.recordClock(installed.state, PolicyTime.advance(installed.state.clock, clock))
        current.compareAndSet(installed, InstalledPolicy(state, installed.policy, installed.index))
    }

    private fun rejected(reason: String): UpdateResult {
        onRejected(reason)
        return UpdateResult.REJECTED
    }
}
