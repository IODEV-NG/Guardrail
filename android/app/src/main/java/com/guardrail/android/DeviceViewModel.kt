package com.guardrail.android

import androidx.lifecycle.ViewModel
import com.guardrail.core.data.AuthSessionManager
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.DeviceEnrollmentState
import com.guardrail.core.data.DeviceFailure
import com.guardrail.core.data.DeviceFailureKind
import com.guardrail.core.data.DeviceIdentityManager
import com.guardrail.core.data.DeviceResult
import com.guardrail.core.model.Device
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeviceUiState(
    val enrollment: DeviceEnrollmentState = DeviceEnrollmentState.Restoring,
    val devices: List<Device> = emptyList(),
    val devicesLoading: Boolean = false,
    val devicesLoaded: Boolean = false,
    val devicesError: String? = null,
    val detail: Device? = null,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
    val actionInProgress: Boolean = false,
    val notice: String? = null,
)

interface DeviceActions {
    fun enroll(deviceName: String)
    fun retryEnrollment()
    fun refreshDevices()
    fun loadDevice(deviceId: String)
    fun revokeDevice(deviceId: String)
    fun reenroll()
    fun clearNotice()
}

/**
 * Presentation state for enrollment and device management. The repository owns
 * the persisted identity and all retry/reconciliation rules; this class only
 * maps results to UI state and user-facing text.
 */
@HiltViewModel
class DeviceViewModel @Inject constructor(
    private val repository: DeviceIdentityManager,
    private val sessions: AuthSessionManager,
    dispatcher: CoroutineDispatcher,
) : ViewModel(), DeviceActions {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val mutableUi = MutableStateFlow(DeviceUiState())
    val ui: StateFlow<DeviceUiState> = mutableUi.asStateFlow()

    private var restoredAccount: String? = null

    init {
        scope.launch {
            repository.enrollment.collect { enrollment ->
                mutableUi.update { it.copy(enrollment = enrollment) }
            }
        }
        scope.launch {
            sessions.state.collect { session ->
                when (session) {
                    is AuthSessionState.SignedIn -> {
                        if (restoredAccount != session.email) {
                            restoredAccount = session.email
                            repository.restore()
                        }
                    }
                    AuthSessionState.SignedOut -> {
                        restoredAccount = null
                        mutableUi.update {
                            it.copy(
                                enrollment = DeviceEnrollmentState.NotEnrolled,
                                devices = emptyList(),
                                devicesLoaded = false,
                                devicesError = null,
                                detail = null,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun enroll(deviceName: String) {
        if (mutableUi.value.actionInProgress) return
        scope.launch {
            mutableUi.update { it.copy(actionInProgress = true, notice = null) }
            val result = safely { repository.enroll(deviceName) }
            mutableUi.update {
                it.copy(
                    actionInProgress = false,
                    notice = when (result) {
                        is DeviceResult.Failure -> deviceFailureText(result.failure)
                        null -> "Guardrail could not start enrollment. Nothing was changed."
                        else -> null
                    },
                )
            }
            if (result is DeviceResult.Success) refreshDevices()
        }
    }

    override fun retryEnrollment() {
        if (mutableUi.value.actionInProgress) return
        scope.launch {
            mutableUi.update { it.copy(actionInProgress = true, notice = null) }
            val result = safely { repository.retryEnrollment() }
            mutableUi.update {
                it.copy(
                    actionInProgress = false,
                    notice = when (result) {
                        is DeviceResult.Failure -> deviceFailureText(result.failure)
                        null -> "Guardrail could not retry enrollment. Nothing was changed."
                        else -> null
                    },
                )
            }
            if (result is DeviceResult.Success) refreshDevices()
        }
    }

    override fun refreshDevices() {
        if (mutableUi.value.devicesLoading) return
        scope.launch {
            mutableUi.update { it.copy(devicesLoading = true, devicesError = null) }
            when (val result = safely { repository.listDevices() }) {
                is DeviceResult.Success -> mutableUi.update {
                    it.copy(
                        devices = result.value,
                        devicesLoading = false,
                        devicesLoaded = true,
                        devicesError = null,
                    )
                }
                is DeviceResult.Failure -> mutableUi.update {
                    it.copy(
                        devicesLoading = false,
                        devicesError = deviceFailureText(result.failure),
                    )
                }
                null -> mutableUi.update {
                    it.copy(
                        devicesLoading = false,
                        devicesError = "Guardrail could not load devices.",
                    )
                }
            }
        }
    }

    override fun loadDevice(deviceId: String) {
        if (mutableUi.value.detailLoading) return
        scope.launch {
            mutableUi.update {
                it.copy(
                    detail = it.devices.firstOrNull { device -> device.id == deviceId },
                    detailLoading = true,
                    detailError = null,
                )
            }
            when (val result = safely { repository.deviceDetail(deviceId) }) {
                is DeviceResult.Success -> mutableUi.update {
                    it.copy(detail = result.value, detailLoading = false, detailError = null)
                }
                is DeviceResult.Failure -> mutableUi.update {
                    it.copy(detailLoading = false, detailError = deviceFailureText(result.failure))
                }
                null -> mutableUi.update {
                    it.copy(detailLoading = false, detailError = "Guardrail could not load this device.")
                }
            }
        }
    }

    override fun revokeDevice(deviceId: String) {
        if (mutableUi.value.actionInProgress) return
        scope.launch {
            mutableUi.update { it.copy(actionInProgress = true, notice = null) }
            when (val result = safely { repository.revokeDevice(deviceId) }) {
                is DeviceResult.Success -> {
                    mutableUi.update { state ->
                        state.copy(
                            actionInProgress = false,
                            devices = state.devices.map {
                                if (it.id == deviceId) it.copy(status = com.guardrail.core.model.DeviceStatus.REVOKED) else it
                            },
                            detail = state.detail?.takeIf { it.id == deviceId }?.copy(
                                status = com.guardrail.core.model.DeviceStatus.REVOKED,
                            ) ?: state.detail,
                            notice = "This device was removed.",
                        )
                    }
                    refreshDevices()
                }
                is DeviceResult.Failure -> mutableUi.update {
                    it.copy(
                        actionInProgress = false,
                        notice = deviceFailureText(result.failure),
                    )
                }
                null -> mutableUi.update {
                    it.copy(
                        actionInProgress = false,
                        notice = "Guardrail could not remove that device. Nothing was changed.",
                    )
                }
            }
        }
    }

    override fun reenroll() {
        if (mutableUi.value.actionInProgress) return
        scope.launch {
            mutableUi.update { it.copy(actionInProgress = true, notice = null) }
            when (val result = safely { repository.reenroll() }) {
                is DeviceResult.Success -> mutableUi.update {
                    it.copy(
                        actionInProgress = false,
                        devices = emptyList(),
                        devicesLoaded = false,
                        devicesError = null,
                        detail = null,
                        notice = "Device identity cleared. You can set up this phone again.",
                    )
                }
                is DeviceResult.Failure -> mutableUi.update {
                    it.copy(
                        actionInProgress = false,
                        notice = deviceFailureText(result.failure),
                    )
                }
                null -> mutableUi.update {
                    it.copy(
                        actionInProgress = false,
                        notice = "Guardrail could not reset this phone’s identity. Nothing was changed.",
                    )
                }
            }
        }
    }

    override fun clearNotice() {
        mutableUi.update { it.copy(notice = null) }
    }

    override fun onCleared() {
        scope.cancel()
        super.onCleared()
    }

    private suspend fun <T> safely(block: suspend () -> T): T? {
        return try {
            block()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            // Unexpected failures must not be rendered with internals attached.
            null
        }
    }

}

internal fun deviceFailureText(failure: DeviceFailure): String = when (failure.kind) {
    DeviceFailureKind.NOT_SIGNED_IN -> "Sign in to register this phone."
    DeviceFailureKind.ACCOUNT_MISMATCH ->
        "This phone is linked to a different Guardrail account. Sign in to that account or contact support."
    DeviceFailureKind.NETWORK -> "Couldn’t reach Guardrail. Check your connection and try again."
    DeviceFailureKind.UNCERTAIN ->
        "We couldn’t confirm whether this phone was registered. Retrying uses the same key and will not create a second device."
    DeviceFailureKind.KEY_CONFLICT ->
        "This phone’s key is already registered. Nothing was changed. Contact support before setting up this phone again."
    DeviceFailureKind.DEVICE_LIMIT ->
        "This account has reached its device limit. Remove a device in Settings before adding another."
    DeviceFailureKind.VALIDATION -> "Check the device name and try again."
    DeviceFailureKind.RATE_LIMITED -> failure.retryAfterSeconds?.let {
        "Too many attempts. Try again in ${it.coerceAtLeast(1)} seconds."
    } ?: "Too many attempts. Try again shortly."
    DeviceFailureKind.AUTHENTICATION -> "Your session expired. Sign in again to continue."
    DeviceFailureKind.ACCOUNT_DISABLED -> "This account is disabled. Contact support."
    DeviceFailureKind.KEY_INVALIDATED ->
        "The device key on this phone can no longer be used. Choose Set up this phone again to create a new identity."
    DeviceFailureKind.STORAGE -> "Device identity could not be saved on this phone."
    DeviceFailureKind.CONFIGURATION -> "The device service is not configured in this build."
    DeviceFailureKind.INVALID_RESPONSE -> "Guardrail returned an unexpected response. Nothing was changed."
    DeviceFailureKind.SERVER -> "Guardrail couldn’t complete that request. Try again."
    DeviceFailureKind.NOT_FOUND -> "That device was not found. It may already have been removed."
    DeviceFailureKind.REVOKED -> "This device was removed. Set up this phone again to register it."
}

