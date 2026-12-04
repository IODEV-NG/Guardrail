package com.guardrail.core.model

import java.time.Instant

enum class DeviceStatus { ACTIVE, REVOKED }

data class Device(
    val id: String,
    val name: String,
    val platform: String = "Android",
    val osVersion: String,
    val appVersion: String,
    val status: DeviceStatus,
    val lastReportedState: ProtectionState,
    val lastHeartbeatAt: Instant?,
    val policyVersion: Int?,
    val enrolledAt: Instant,
    val revokedAt: Instant? = null,
    val isCurrent: Boolean = false,
)
