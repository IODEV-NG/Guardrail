package com.guardrail.core.data

import com.guardrail.core.policy.Freshness
import com.guardrail.core.policy.PolicyDescriptors
import com.guardrail.core.policy.PolicyRejected
import com.guardrail.core.policy.PolicyRuntime
import com.guardrail.core.policy.UpdateResult
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** When to ask the backend for the policy again. */
data class PolicyUpdateTiming(
    /** Normal check while a fresh policy is active. */
    val cadenceMillis: Long = 6 * HOUR,
    val jitterMillis: Long = 30 * MINUTE,
    /** Shorter check while no policy is active, or it is expired or the clock is untrusted. */
    val staleCadenceMillis: Long = 15 * MINUTE,
    /** Failed attempts walk this list; the last entry repeats. */
    val retryBackoffMillis: List<Long> = listOf(1 * MINUTE, 5 * MINUTE, 15 * MINUTE, 60 * MINUTE),
    /** A server `Retry-After` is honoured up to this cap. */
    val maxRetryAfterMillis: Long = 6 * HOUR,
    /** An on-demand check (network back, service start) never runs closer than this to the last one. */
    val minGapMillis: Long = 30_000L,
    val debounceMillis: Long = 2_000L,
) {
    fun cadenceDelay(fresh: Boolean, random: Random): Long {
        if (!fresh) return staleCadenceMillis
        val jitter = if (jitterMillis <= 0) 0 else random.nextLong(jitterMillis + 1)
        return cadenceMillis + jitter
    }

    fun retryDelay(attempt: Int, retryAfterSeconds: Long?): Long {
        val backoff = retryBackoffMillis.getOrNull(attempt.coerceIn(0, retryBackoffMillis.lastIndex.coerceAtLeast(0)))
            ?: staleCadenceMillis
        if (retryAfterSeconds == null) return backoff
        // Never sooner than our own backoff, never later than the cap.
        return maxOf(backoff, (retryAfterSeconds.coerceAtLeast(1) * 1_000L).coerceAtMost(maxRetryAfterMillis))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}

/** What one check against the backend came to. */
enum class PolicyRefreshOutcome {
    /** A new signed policy was verified and is now answering DNS. */
    INSTALLED,

    /** The response names the policy already active, or carries no artifact. */
    UNCHANGED,

    /** 304 for the validator of the last applied response. */
    NOT_MODIFIED,

    /** The response names an older version than already accepted; ignored. */
    DOWNGRADE_IGNORED,

    /** Network, server or artifact temporarily unavailable; try again with backoff. */
    RETRY_LATER,

    /** The response or the artifact failed a check; the last known good stays. */
    REJECTED,

    /** Nothing more to do this session (signed out, device revoked, backend not set). */
    STOPPED,
}

/** [nextDelayMillis] is null when the updater should stop. [reason] is a fixed code, safe to log. */
data class PolicyRefreshResult(
    val outcome: PolicyRefreshOutcome,
    val nextDelayMillis: Long?,
    val reason: String? = null,
)

/** One answer from the policy endpoint, already classified. */
sealed interface PolicySourceResult {
    class Document(val body: ByteArray, val etag: String?) : PolicySourceResult
    data object NotModified : PolicySourceResult
    data class Retry(val reason: String, val retryAfterSeconds: Long? = null) : PolicySourceResult
    data class Stop(val reason: String) : PolicySourceResult
}

fun interface PolicySource {
    suspend fun fetch(etag: String?): PolicySourceResult
}

/**
 * Asks the backend for this device's policy on a schedule and hands the signed
 * artifact it names to [PolicyRuntime.update].
 *
 * Fail-closed rules:
 * - Nothing here ever clears or weakens the active policy. Every failure keeps
 *   the last known good answering DNS, and the runtime's own checks (signature,
 *   descriptor match, clock, downgrade) decide what is installed.
 * - A validator (`ETag`) is reused only after its response was fully applied,
 *   so a failed install is always retried against a full document.
 * - Only fixed reason codes reach [onEvent]; no URL, domain or token.
 */
class PolicyUpdater(
    private val source: PolicySource,
    private val runtime: PolicyRuntime,
    private val allowedHosts: Set<String>,
    private val timing: PolicyUpdateTiming = PolicyUpdateTiming(),
    private val onInstalled: () -> Unit = {},
    private val onEvent: (PolicyRefreshOutcome, String?) -> Unit = { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val random: Random = Random.Default,
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val refreshMutex = Mutex()
    private val immediate = Channel<Unit>(Channel.CONFLATED)
    private var scope: CoroutineScope? = null
    private var loopJob: Job? = null

    @Volatile
    private var etag: String? = null

    @Volatile
    private var failures = 0

    @Volatile
    private var lastAttemptAt: Long? = null

    /** Starts the schedule with an immediate first check. Idempotent. */
    @Synchronized
    fun start() {
        if (loopJob?.isActive == true) return
        while (immediate.tryReceive().isSuccess) Unit
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = newScope
        loopJob = newScope.launch { runLoop() }
    }

    /** Asks for a check soon, e.g. when the network comes back. Debounced and rate limited. */
    fun requestNow() {
        immediate.trySend(Unit)
    }

    /** Stops the schedule. The active policy keeps answering DNS. */
    @Synchronized
    fun stop() {
        scope?.cancel()
        scope = null
        loopJob = null
    }

    /** One check: fetch, verify, install. Never throws; concurrent calls run one at a time. */
    suspend fun refreshOnce(): PolicyRefreshResult = refreshMutex.withLock {
        lastAttemptAt = elapsedMillis()
        val result = try {
            refreshLocked()
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            retry(PolicyRefreshOutcome.RETRY_LATER, "unexpected_error", null)
        }
        onEvent(result.outcome, result.reason)
        result
    }

    private suspend fun refreshLocked(): PolicyRefreshResult {
        val sent = etag
        return when (val answer = source.fetch(sent)) {
            is PolicySourceResult.Stop -> PolicyRefreshResult(PolicyRefreshOutcome.STOPPED, null, answer.reason)
            is PolicySourceResult.Retry -> retry(PolicyRefreshOutcome.RETRY_LATER, answer.reason, answer.retryAfterSeconds)
            PolicySourceResult.NotModified -> {
                if (sent == null) return retry(PolicyRefreshOutcome.RETRY_LATER, "unexpected_not_modified", null)
                withContext(ioDispatcher) { runtime.recordClock() }
                success(PolicyRefreshOutcome.NOT_MODIFIED)
            }
            is PolicySourceResult.Document -> apply(answer)
        }
    }

    private suspend fun apply(document: PolicySourceResult.Document): PolicyRefreshResult {
        // Until this response is applied, a 304 against an older validator must not hide it.
        etag = null
        val target = try {
            PolicyDescriptors.parseResponse(document.body, allowedHosts)
        } catch (rejected: PolicyRejected) {
            return retry(PolicyRefreshOutcome.REJECTED, rejected.reason, null)
        }
        val result = withContext(ioDispatcher) { runtime.update(target) }
        return when (result) {
            UpdateResult.INSTALLED -> {
                etag = document.etag
                onInstalled()
                success(PolicyRefreshOutcome.INSTALLED)
            }
            UpdateResult.UNCHANGED -> {
                etag = document.etag
                withContext(ioDispatcher) { runtime.recordClock() }
                success(PolicyRefreshOutcome.UNCHANGED)
            }
            UpdateResult.DOWNGRADE_IGNORED -> {
                etag = document.etag
                success(PolicyRefreshOutcome.DOWNGRADE_IGNORED)
            }
            UpdateResult.RETRY_LATER -> retry(PolicyRefreshOutcome.RETRY_LATER, "artifact_unavailable", null)
            UpdateResult.REJECTED -> retry(PolicyRefreshOutcome.REJECTED, "artifact_rejected", null)
        }
    }

    private fun success(outcome: PolicyRefreshOutcome): PolicyRefreshResult {
        failures = 0
        val fresh = runtime.evidence().freshness == Freshness.FRESH
        return PolicyRefreshResult(outcome, timing.cadenceDelay(fresh, random))
    }

    private fun retry(outcome: PolicyRefreshOutcome, reason: String, retryAfterSeconds: Long?): PolicyRefreshResult {
        val delayMillis = timing.retryDelay(failures, retryAfterSeconds)
        failures += 1
        return PolicyRefreshResult(outcome, delayMillis, reason)
    }

    private suspend fun runLoop() {
        var waitMillis = 0L
        var first = true
        while (currentCoroutineContext().isActive) {
            if (!first) {
                val requested = withTimeoutOrNull(waitMillis) { immediate.receive() }
                if (requested != null) {
                    delay(timing.debounceMillis)
                    val since = lastAttemptAt?.let { elapsedMillis() - it }
                    if (since != null && since < timing.minGapMillis) {
                        delay(timing.minGapMillis - since)
                    }
                }
            }
            first = false
            val result = refreshOnce()
            waitMillis = result.nextDelayMillis ?: return
        }
    }
}

/**
 * [PolicySource] over the authenticated policy route. Classification:
 * - 200 / 304: the document, or not modified.
 * - Network errors, 429 and 5xx: retry later (Retry-After honoured).
 * - No device yet: retry later, so enrolment finishing later is picked up.
 * - Revoked device, session ended (401 after the shared refresh), 403, 404,
 *   or a backend that is not configured or not HTTPS: stop.
 */
class ApiPolicySource(
    private val api: ProtectionApi,
    private val sessions: AuthSessionManager,
    private val identityStore: DeviceIdentityStore,
) : PolicySource {
    override suspend fun fetch(etag: String?): PolicySourceResult {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return PolicySourceResult.Retry("identity_unreadable")
        } ?: return PolicySourceResult.Retry("no_device")
        if (identity.status == StoredDeviceStatus.REVOKED) return PolicySourceResult.Stop("device_revoked")
        val deviceId = identity.deviceId
        if (identity.pending || deviceId == null) return PolicySourceResult.Retry("no_device")

        return when (val result = sessions.authorized { token -> api.policy(token, deviceId, etag) }) {
            is ApiResult.Success -> when (val value = result.value) {
                is PolicyFetch.Document -> PolicySourceResult.Document(value.body, value.etag)
                PolicyFetch.NotModified -> PolicySourceResult.NotModified
            }
            is ApiResult.Failure -> classify(result)
        }
    }

    private fun classify(failure: ApiResult.Failure): PolicySourceResult = when {
        failure.errorCode == "backend_not_configured" -> PolicySourceResult.Stop("backend_not_configured")
        failure.errorCode == "insecure_transport" -> PolicySourceResult.Stop("insecure_transport")
        failure.errorCode == "not_supported" -> PolicySourceResult.Stop("not_supported")
        failure.code == 0 -> PolicySourceResult.Retry(failure.errorCode ?: "network_error")
        failure.code == 401 -> PolicySourceResult.Stop("session_required")
        failure.code == 403 -> PolicySourceResult.Stop(
            if (failure.errorCode == "account_disabled") "account_disabled" else "forbidden",
        )
        failure.code == 404 -> PolicySourceResult.Stop(
            if (failure.errorCode == "device_revoked") "device_revoked" else "device_not_found",
        )
        failure.code == 429 -> PolicySourceResult.Retry("rate_limited", failure.retryAfterSeconds)
        failure.code >= 500 -> PolicySourceResult.Retry("server_error", failure.retryAfterSeconds)
        else -> PolicySourceResult.Retry("http_${failure.code}")
    }
}
