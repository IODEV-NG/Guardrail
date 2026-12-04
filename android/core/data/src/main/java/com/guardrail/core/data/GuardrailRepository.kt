package com.guardrail.core.data

import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.AppSnapshot
import kotlinx.coroutines.flow.StateFlow

interface GuardrailRepository {
    val state: StateFlow<AppSnapshot>

    suspend fun register(email: String, password: String): Result<Unit>
    suspend fun signIn(email: String, password: String): Result<Unit>
    suspend fun signOut()
    suspend fun setDeviceName(name: String)
    suspend fun completeSetup()
    suspend fun finishOnboarding()
    suspend fun selectDevice(deviceId: String)
    suspend fun inviteContact(name: String, email: String): Result<Unit>
    suspend fun suspendContact(contactId: String)
    suspend fun removeContact(contactId: String)
    suspend fun setPermission(contactId: String, alertClass: AlertClass, enabled: Boolean)
    suspend fun setPaused(paused: Boolean)
    suspend fun removeDevice(deviceId: String)
}
