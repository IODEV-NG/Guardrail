package com.guardrail.core.data

import com.guardrail.core.model.HeartbeatCheckIn
import com.guardrail.core.model.HeartbeatReportingState
import com.guardrail.core.model.ProtectionState
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class HeartbeatTiming(
    val cadenceMillis: Long = 300_000L,
    val jitterMillis: Long = 30_000L,
    val retryBackoffMillis: List<Long> = listOf(30_000L, 60_000L, 120_000L, 240_000L),
    val uncertainRetryDelayMillis: Long = 2_000L,
    val conflictRecoveryDelayMillis: Long = 5_000L,
    val debounceMillis: Long = 1_000L,
    val finalDisabledTimeoutMillis: Long = 2_000L,
) {
    fun cadenceDelay(random: Random = Random.Default): Long {
        val jitter = if (jitterMillis <= 0) 0 else random.nextLong(jitterMillis + 1)
        return cadenceMillis + jitter
    }

    fun retryDelay(attempt: Int, retryAfterSeconds: Long?): Long {
        if (retryAfterSeconds != null) {
            return (retryAfterSeconds.coerceAtLeast(1) * 1_000L).coerceAtMost(MAX_RETRY_AFTER_MILLIS)
        }
        if (retryBackoffMillis.isEmpty()) return cadenceMillis
        return retryBackoffMillis[attempt.coerceIn(0, retryBackoffMillis.lastIndex)]
    }

    private companion object {
        const val MAX_RETRY_AFTER_MILLIS = 3_600_000L
    }
}

data class HeartbeatSendResult(
    val accepted: Boolean,
    val skipped: Boolean = false,
    val terminal: Boolean = false,
    val retryAfterSeconds: Long? = null,
    val retryDelayMillis: Long = 0,
)

/**
 * Owns heartbeat reserve/sign/send/recovery. It never modifies local protection
 * evidence and it never starts a heartbeat by itself; the VPN service supplies
 * the current local signal and lifecycle.
 */
@Singleton
class HeartbeatCoordinator @Inject constructor(
    private val api: ProtectionApi,
    private val sessions: AuthSessionManager,
    private val identityStore: DeviceIdentityStore,
    private val keyStore: DeviceKeyStore,
    private val sequenceStore: HeartbeatSequenceStore,
    private val recovery: HeartbeatIdentityRecovery,
    private val clock: Clock,
    private val timing: HeartbeatTiming = HeartbeatTiming(),
    @param:PersistenceDispatcher
    private val persistenceDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableCheckIn = MutableStateFlow(HeartbeatCheckIn())
    val checkIn: StateFlow<HeartbeatCheckIn> = mutableCheckIn.asStateFlow()

    private val signer = HeartbeatSigner(keyStore)
    private val sendMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val immediate = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var loopJob: Job? = null

    @Volatile
    private var provider: (() -> HeartbeatSignal)? = null

    @Volatile
    private var restoreJob: Job? = null

    init {
        // Historical metadata is presentation-only. Load it off the caller's
        // thread; it can never restore a protection state.
        scheduleRestoreCheckIn()
    }

    fun start(signalProvider: () -> HeartbeatSignal) {
        if (loopJob?.isActive == true) return
        provider = signalProvider
        drainImmediate()
        scheduleRestoreCheckIn()
        mutableCheckIn.update {
            it.copy(reporting = HeartbeatReportingState.NOT_STARTED, retryAfterSeconds = null)
        }
        loopJob = scope.launch { runLoop(signalProvider) }
    }

    /** A meaningful local transition asks for one debounced fresh report. */
    fun requestImmediate() {
        immediate.trySend(Unit)
    }

    /**
     * Stops the loop without blocking the caller. A final disabled report is
     * best effort on the process scope and never delays VPN teardown.
     */
    fun stop(sendFinalDisabled: Boolean) {
        val currentProvider = provider
        provider = null
        loopJob?.cancel()
        loopJob = null
        drainImmediate()
        if (!sendFinalDisabled || currentProvider == null) {
            mutableCheckIn.update { it.copy(reporting = HeartbeatReportingState.STOPPED) }
            return
        }
        scope.launch { sendFinalDisabledReport(currentProvider) }
    }

    /**
     * Best-effort final report. It is deliberately try-lock: if a heartbeat is
     * still in flight, shutdown must not wait for it. Visible for lifecycle tests.
     */
    internal suspend fun sendFinalDisabledReport(signalProvider: () -> HeartbeatSignal) {
        val signal = try {
            signalProvider()
        } catch (exception: Exception) {
            return
        }.copy(
            localState = ProtectionState.DISABLED,
            serviceActive = false,
            tunnelOwned = false,
            policyVersion = 0,
        )
        if (!sendMutex.tryLock()) return
        try {
            withTimeoutOrNull(timing.finalDisabledTimeoutMillis) {
                sendLocked(signal, allowConflictRecovery = false)
            }
        } finally {
            sendMutex.unlock()
        }
    }

    /**
     * Sends one fresh report for [signal]. Tests and the scheduler call this;
     * an in-flight call prevents any second sequence allocation.
     */
    suspend fun sendNow(
        signal: HeartbeatSignal,
        retryAttempt: Int = 0,
    ): HeartbeatSendResult = sendMutex.withLock {
        sendLocked(signal, allowConflictRecovery = true, retryAttempt = retryAttempt)
    }

    private suspend fun sendLocked(
        signal: HeartbeatSignal,
        allowConflictRecovery: Boolean,
        retryAttempt: Int = 0,
    ): HeartbeatSendResult {
        val claims = HeartbeatClaimMapper.map(signal)
            ?: return HeartbeatSendResult(accepted = false, skipped = true)

        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
        } ?: return terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
        val deviceId = identity.deviceId
        val keyId = identity.keyId
        if (identity.pending || deviceId == null || keyId == null) {
            return terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
        }
        if (identity.status == StoredDeviceStatus.REVOKED) {
            return terminal(HeartbeatReportingState.DEVICE_REVOKED)
        }

        return attempt(
            deviceId = deviceId,
            keyId = keyId,
            claims = claims,
            allowConflictRecovery = allowConflictRecovery,
            retryAttempt = retryAttempt,
        )
    }

    private suspend fun attempt(
        deviceId: String,
        keyId: String,
        claims: HeartbeatClaims,
        allowConflictRecovery: Boolean,
        retryAttempt: Int,
    ): HeartbeatSendResult {
        val sequence = when (val reservation = sequenceStore.reserveNext(deviceId)) {
            is SequenceReservation.Reserved -> reservation.sequence
            is SequenceReservation.Failure -> {
                return terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
            }
        }
        val payload = try {
            HeartbeatPayload.create(
                deviceId = deviceId,
                keyId = keyId,
                sequence = sequence,
                timestamp = canonicalTimestamp(clock.instant()),
                protectionState = claims.protectionState,
                vpnState = claims.vpnState,
                networkState = claims.networkState,
                policyVersion = claims.policyVersion,
            )
        } catch (exception: IllegalArgumentException) {
            return terminal(HeartbeatReportingState.CONTRACT_ERROR)
        }
        val signed = try {
            signer.sign(payload)
        } catch (exception: HeartbeatSigningException) {
            return terminal(HeartbeatReportingState.KEY_INVALIDATED)
        }

        return when (val transmission = transmit(signed)) {
            is Transmission.Accepted -> {
                val response = transmission.response
                if (response.deviceId != deviceId || response.sequence != sequence) {
                    return terminal(HeartbeatReportingState.CONTRACT_ERROR)
                }
                val stored = sequenceStore.acknowledge(
                    deviceId = deviceId,
                    sequence = sequence,
                    serverTimestamp = response.lastHeartbeatAt,
                    serverState = response.protectionState.name,
                    duplicate = response.duplicate,
                )
                val serverAt = parseInstantOrNull(response.lastHeartbeatAt)
                mutableCheckIn.update {
                    it.copy(
                        lastSuccessfulAt = serverAt,
                        serverState = response.protectionState,
                        acceptedSequence = response.sequence,
                        duplicate = response.duplicate,
                        reporting = HeartbeatReportingState.CURRENT,
                        retryAfterSeconds = null,
                        acknowledgementStored = stored,
                    )
                }
                HeartbeatSendResult(accepted = true)
            }
            Transmission.Conflict -> {
                if (allowConflictRecovery) {
                    delay(timing.conflictRecoveryDelayMillis)
                    attempt(
                        deviceId = deviceId,
                        keyId = keyId,
                        claims = claims,
                        allowConflictRecovery = false,
                        retryAttempt = 0,
                    )
                } else {
                    terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
                }
            }
            is Transmission.Retryable -> {
                val delayMillis = timing.retryDelay(
                    attempt = retryAttempt,
                    retryAfterSeconds = transmission.retryAfterSeconds,
                )
                mutableCheckIn.update {
                    it.copy(
                        reporting = transmission.reporting,
                        retryAfterSeconds = transmission.retryAfterSeconds,
                    )
                }
                HeartbeatSendResult(
                    accepted = false,
                    retryAfterSeconds = transmission.retryAfterSeconds,
                    retryDelayMillis = delayMillis,
                )
            }
            is Transmission.Terminal -> terminal(transmission.reporting)
        }
    }

    private suspend fun transmit(signed: SignedHeartbeat): Transmission {
        var result = send(signed)
        if (isUncertain(result)) {
            delay(timing.uncertainRetryDelayMillis)
            // Identical sequence, timestamp and signature bytes. The backend
            // returns duplicate when the first request was accepted.
            result = send(signed)
        }
        return classify(result)
    }

    private suspend fun send(signed: SignedHeartbeat): ApiResult<HeartbeatResponse> =
        sessions.authorized { token -> api.heartbeat(token, signed) }

    private fun isUncertain(result: ApiResult<HeartbeatResponse>): Boolean {
        if (result !is ApiResult.Failure) return false
        return result.code == 0 || result.code == 503
    }

    private fun classify(result: ApiResult<HeartbeatResponse>): Transmission = when (result) {
        is ApiResult.Success -> Transmission.Accepted(result.value)
        is ApiResult.Failure -> when {
            result.code == 409 && result.errorCode == "sequence_conflict" ->
                Transmission.Conflict
            result.code == 401 && result.errorCode == "invalid_signature" ->
                Transmission.Terminal(HeartbeatReportingState.KEY_INVALIDATED)
            result.code == 404 && result.errorCode == "device_revoked" ->
                Transmission.Terminal(HeartbeatReportingState.DEVICE_REVOKED)
            result.code == 404 && result.errorCode == "device_not_found" ->
                Transmission.Terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
            result.code == 409 ->
                Transmission.Terminal(HeartbeatReportingState.RECOVERY_REQUIRED)
            result.code == 401 ->
                Transmission.Terminal(HeartbeatReportingState.SESSION_REQUIRED)
            result.code == 403 && result.errorCode == "account_disabled" ->
                Transmission.Terminal(HeartbeatReportingState.ACCOUNT_DISABLED)
            result.code == 403 ->
                Transmission.Terminal(HeartbeatReportingState.SESSION_REQUIRED)
            result.code == 422 ->
                Transmission.Terminal(HeartbeatReportingState.CONTRACT_ERROR)
            result.code == 429 -> Transmission.Retryable(
                reporting = HeartbeatReportingState.RETRY_SCHEDULED,
                retryAfterSeconds = result.retryAfterSeconds,
                attempt = 0,
            )
            result.code == 0 || result.code >= 500 -> Transmission.Retryable(
                reporting = HeartbeatReportingState.RETRY_SCHEDULED,
                retryAfterSeconds = null,
                attempt = 0,
            )
            else -> Transmission.Terminal(HeartbeatReportingState.CONTRACT_ERROR)
        }
    }

    private suspend fun terminal(state: HeartbeatReportingState): HeartbeatSendResult {
        if (state == HeartbeatReportingState.DEVICE_REVOKED) {
            identityStore.read()?.deviceId?.let { recovery.markServerRevoked(it) }
        }
        if (state == HeartbeatReportingState.KEY_INVALIDATED) {
            recovery.markKeyInvalidated()
        }
        mutableCheckIn.update {
            it.copy(reporting = state, retryAfterSeconds = null)
        }
        return HeartbeatSendResult(accepted = false, terminal = true)
    }

    private suspend fun runLoop(signalProvider: () -> HeartbeatSignal) {
        var first = true
        var retryAttempt = 0
        var waitMillis = 0L
        var suppressImmediate = false

        while (currentCoroutineContext().isActive) {
            if (!first) {
                if (suppressImmediate) {
                    delay(waitMillis)
                } else {
                    val requested = withTimeoutOrNull(waitMillis) { immediate.receive() }
                    if (requested != null) delay(timing.debounceMillis)
                }
            }
            first = false

            val signal = try {
                signalProvider()
            } catch (exception: Exception) {
                return
            }
            val result = sendNow(signal, retryAttempt = retryAttempt)
            when {
                result.terminal -> return
                result.skipped -> {
                    waitMillis = timing.cadenceDelay()
                    suppressImmediate = false
                    retryAttempt = 0
                }
                result.accepted -> {
                    waitMillis = timing.cadenceDelay()
                    suppressImmediate = false
                    retryAttempt = 0
                }
                else -> {
                    waitMillis = result.retryDelayMillis.coerceAtLeast(1_000L)
                    suppressImmediate = true
                    retryAttempt += 1
                    if (retryAttempt > MAX_RETRY_ATTEMPTS) {
                        return
                    }
                }
            }
        }
    }

    private fun scheduleRestoreCheckIn() {
        if (restoreJob?.isActive == true) return
        restoreJob = scope.launch(persistenceDispatcher) { restoreCheckIn() }
    }

    private fun restoreCheckIn() {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            null
        } ?: return
        val deviceId = identity.deviceId ?: return
        val stored = sequenceStore.readCheckIn(deviceId) ?: return
        mutableCheckIn.update { current ->
            // A live response is newer than historical disk state.
            if (current.acceptedSequence != null) {
                current
            } else {
                current.copy(
                    lastSuccessfulAt = parseInstantOrNull(stored.lastSuccessfulAt),
                    serverState = stored.serverState?.let { state ->
                        runCatching { ProtectionState.valueOf(state) }.getOrNull()
                    },
                    acceptedSequence = stored.acceptedSequence,
                    duplicate = stored.duplicate,
                )
            }
        }
    }

    private fun drainImmediate() {
        while (immediate.tryReceive().isSuccess) {
            // Drain a transition that belonged to a previous service session.
        }
    }

    private fun canonicalTimestamp(instant: Instant): String =
        FORMATTER.format(instant)

    private fun parseInstantOrNull(value: String?): Instant? {
        if (value == null) return null
        return try {
            Instant.parse(value)
        } catch (exception: Exception) {
            null
        }
    }

    private sealed interface Transmission {
        data class Accepted(val response: HeartbeatResponse) : Transmission
        data object Conflict : Transmission
        data class Retryable(
            val reporting: HeartbeatReportingState,
            val retryAfterSeconds: Long?,
            val attempt: Int,
        ) : Transmission
        data class Terminal(val reporting: HeartbeatReportingState) : Transmission
    }

    private companion object {
        const val MAX_RETRY_ATTEMPTS = 4
        val FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(ZoneOffset.UTC)

    }
}
