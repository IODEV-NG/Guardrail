package com.guardrail.android

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.guardrail.service.vpn.GuardrailVpnService
import com.guardrail.service.vpn.LocalProtectionMonitor
import com.guardrail.service.vpn.LocalProtectionStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class VpnViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val monitor: LocalProtectionMonitor,
) : ViewModel(), VpnActions {

    val status: StateFlow<LocalProtectionStatus> = monitor.status.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = monitor.status.value,
    )

    override fun startProtection() {
        try {
            GuardrailVpnService.start(context)
        } catch (_: SecurityException) {
            monitor.permissionDenied()
        } catch (_: Throwable) {
            monitor.startFailed()
        }
    }

    override fun stopProtection() {
        try {
            GuardrailVpnService.stop(context)
        } catch (_: Throwable) {
            monitor.stopped()
        }
    }

    override fun checkProtection() {
        if (!monitor.status.value.serviceActive) return
        try {
            GuardrailVpnService.check(context)
        } catch (_: Throwable) {
            monitor.upstreamFailure()
        }
    }

    override fun onPermissionDenied() {
        monitor.permissionDenied()
    }

    override fun onStartFailed() {
        monitor.startFailed()
    }
}
