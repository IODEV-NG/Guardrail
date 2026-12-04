package com.guardrail.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.guardrail.core.data.GuardrailRepository
import com.guardrail.core.data.HeartbeatCoordinator
import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.ProtectionSnapshot
import com.guardrail.service.vpn.LocalProtectionMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class GuardrailViewModel @Inject constructor(
    private val repository: GuardrailRepository,
    monitor: LocalProtectionMonitor,
    heartbeat: HeartbeatCoordinator,
) : ViewModel(), GuardrailActions {

    val state: StateFlow<com.guardrail.core.model.AppSnapshot> =
        combine(repository.state, monitor.status, heartbeat.checkIn) { snapshot, local, checkIn ->
            snapshot.copy(
                checkIn = checkIn,
                protection = ProtectionSnapshot(
                    state = local.state,
                    evidence = local.evidence,
                    lastHeartbeatAt = checkIn.lastSuccessfulAt,
                    evaluatedAt = local.evaluatedAt,
                    policyVersion = null,
                    policyVersionLatest = null,
                    isLive = local.isLive,
                    healthEvidenceAt = local.healthEvidenceAt,
                    healthFreshness = local.healthFreshness,
                    localReason = local.reason,
                ),
                // M4 has no approved policy artifact. The M1 sample policy must
                // not be rendered as if it were applied by this DNS path.
                policy = null,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = repository.state.value.copy(
                protection = null,
                checkIn = heartbeat.checkIn.value,
                policy = null,
            ),
        )

    override fun setDeviceName(name: String) {
        viewModelScope.launch { repository.setDeviceName(name) }
    }

    override fun completeSetup() {
        viewModelScope.launch { repository.completeSetup() }
    }

    override fun finishOnboarding() {
        viewModelScope.launch { repository.finishOnboarding() }
    }

    override fun selectDevice(deviceId: String) {
        viewModelScope.launch { repository.selectDevice(deviceId) }
    }

    override fun inviteContact(name: String, email: String) {
        viewModelScope.launch { repository.inviteContact(name, email) }
    }

    override fun suspendContact(contactId: String) {
        viewModelScope.launch { repository.suspendContact(contactId) }
    }

    override fun removeContact(contactId: String) {
        viewModelScope.launch { repository.removeContact(contactId) }
    }

    override fun setPermission(contactId: String, alertClass: AlertClass, enabled: Boolean) {
        viewModelScope.launch { repository.setPermission(contactId, alertClass, enabled) }
    }

    override fun setPaused(paused: Boolean) {
        viewModelScope.launch { repository.setPaused(paused) }
    }

    override fun removeDevice(deviceId: String) {
        viewModelScope.launch { repository.removeDevice(deviceId) }
    }
}
