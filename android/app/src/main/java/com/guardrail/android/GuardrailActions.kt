package com.guardrail.android

import com.guardrail.core.model.AlertClass

/**
 * The screens own presentation only. All state changes cross this boundary, which
 * keeps the navigation graph testable without a ViewModel or network.
 */
interface GuardrailActions {
    fun setDeviceName(name: String) = Unit
    fun completeSetup() = Unit
    fun finishOnboarding() = Unit
    fun selectDevice(deviceId: String) = Unit
    fun inviteContact(name: String, email: String) = Unit
    fun suspendContact(contactId: String) = Unit
    fun removeContact(contactId: String) = Unit
    fun setPermission(contactId: String, alertClass: AlertClass, enabled: Boolean) = Unit
    fun setPaused(paused: Boolean) = Unit
    fun removeDevice(deviceId: String) = Unit
}
