package com.guardrail.core.model

import java.time.Instant

/**
 * Presentation-safe state for server check-ins. This is deliberately separate
 * from [ProtectionState]: a server acknowledgement never changes local state.
 */
enum class HeartbeatReportingState {
    NOT_STARTED,
    CURRENT,
    RETRY_SCHEDULED,
    SESSION_REQUIRED,
    ACCOUNT_DISABLED,
    DEVICE_REVOKED,
    KEY_INVALIDATED,
    RECOVERY_REQUIRED,
    CONTRACT_ERROR,
    STOPPED,
}

data class HeartbeatCheckIn(
    val lastSuccessfulAt: Instant? = null,
    val serverState: ProtectionState? = null,
    val acceptedSequence: Long? = null,
    val duplicate: Boolean = false,
    val reporting: HeartbeatReportingState = HeartbeatReportingState.NOT_STARTED,
    val retryAfterSeconds: Long? = null,
    val acknowledgementStored: Boolean = true,
)
