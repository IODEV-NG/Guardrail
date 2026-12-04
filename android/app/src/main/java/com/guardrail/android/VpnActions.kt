package com.guardrail.android

interface VpnActions {
    fun startProtection() = Unit
    fun stopProtection() = Unit
    fun checkProtection() = Unit
    fun onPermissionDenied() = Unit
    fun onStartFailed() = Unit
}

object NoOpVpnActions : VpnActions
