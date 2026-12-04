package com.guardrail.core.data

import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.AppSnapshot
import com.guardrail.core.model.Contact
import com.guardrail.core.model.ContactStatus
import com.guardrail.core.model.Delivery
import com.guardrail.core.model.DeliveryClass
import com.guardrail.core.model.DeliveryStatus
import com.guardrail.core.model.Device
import com.guardrail.core.model.DeviceStatus
import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.LocalProtectionEvidence
import com.guardrail.core.model.NotificationPreferences
import com.guardrail.core.model.ProtectionPolicy
import com.guardrail.core.model.ProtectionSnapshot
import com.guardrail.core.model.ProtectionState
import com.guardrail.core.model.SessionState
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * M1 is a UI foundation. This repository deliberately returns labelled sample
 * data; it is never a production source of protection truth. The app displays a
 * preview banner while this implementation is wired in.
 */
@Singleton
class DemoGuardrailRepository @Inject constructor(
    private val clock: Clock,
) : GuardrailRepository {

    private val mutableState = MutableStateFlow(AppSnapshot(session = SessionState.SignedOut))
    override val state: StateFlow<AppSnapshot> = mutableState.asStateFlow()
    private var pendingDeviceName: String = "My phone"
    private var sessionEmail: String? = null

    override suspend fun register(email: String, password: String): Result<Unit> {
        if (email.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException("Email and password are required."))
        }
        return Result.success(Unit)
    }

    override suspend fun signIn(email: String, password: String): Result<Unit> {
        if (email.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException("Email and password are required."))
        }
        sessionEmail = email
        mutableState.update {
            it.copy(session = SessionState.SignedIn(email = email, onboardingComplete = false))
        }
        return Result.success(Unit)
    }

    override suspend fun signOut() {
        sessionEmail = null
        mutableState.value = AppSnapshot(session = SessionState.SignedOut)
    }

    override suspend fun setDeviceName(name: String) {
        if (name.isNotBlank()) pendingDeviceName = name.trim().take(100)
    }

    override suspend fun completeSetup() {
        val email = (mutableState.value.session as? SessionState.SignedIn)?.email
            ?: sessionEmail
            ?: "you@example.test"
        val now = Instant.now(clock)
        mutableState.value = demoSnapshot(email, now)
    }

    override suspend fun finishOnboarding() {
        mutableState.update {
            val session = it.session
            if (session is SessionState.SignedIn) {
                it.copy(session = session.copy(onboardingComplete = true))
            } else {
                it
            }
        }
    }

    override suspend fun selectDevice(deviceId: String) {
        mutableState.update { snapshot ->
            val device = snapshot.devices.firstOrNull { it.id == deviceId } ?: return@update snapshot
            val status = snapshot.protection?.copy(
                state = device.lastReportedState,
                evidence = null,
                isLive = false,
                cachedAt = device.lastHeartbeatAt,
                healthEvidenceAt = null,
                healthFreshness = HealthEvidenceFreshness.MISSING,
            )
            snapshot.copy(selectedDeviceId = deviceId, protection = status)
        }
    }

    override suspend fun inviteContact(name: String, email: String): Result<Unit> {
        if (name.isBlank() || email.isBlank() || !email.contains("@")) {
            return Result.failure(IllegalArgumentException("A name and valid email are required."))
        }
        val now = Instant.now(clock)
        val contact = Contact(
            id = "contact-${now.epochSecond}",
            name = name.trim(),
            email = email.trim(),
            status = ContactStatus.PENDING,
            createdAt = now,
            inviteExpiresAt = now.plus(72, ChronoUnit.HOURS),
        )
        mutableState.update {
            it.copy(contacts = it.contacts + contact, notice = "Invitation requested.")
        }
        return Result.success(Unit)
    }

    override suspend fun suspendContact(contactId: String) {
        mutableState.update { snapshot ->
            snapshot.copy(
                contacts = snapshot.contacts.map {
                    if (it.id == contactId) it.copy(status = ContactStatus.REVOKED) else it
                },
                notice = "Contact suspended.",
            )
        }
    }

    override suspend fun removeContact(contactId: String) {
        mutableState.update {
            it.copy(
                contacts = it.contacts.filterNot { contact -> contact.id == contactId },
                notice = "Contact removed.",
            )
        }
    }

    override suspend fun setPermission(
        contactId: String,
        alertClass: AlertClass,
        enabled: Boolean,
    ) {
        mutableState.update { snapshot ->
            val contacts = snapshot.contacts.map { contact ->
                if (contact.id == contactId) {
                    contact.copy(ownerPermissions = contact.ownerPermissions + (alertClass to enabled))
                } else {
                    contact
                }
            }
            val permissions = snapshot.preferences.permissions.toMutableMap()
            val current = permissions[contactId].orEmpty().toMutableMap()
            current[alertClass] = enabled
            permissions[contactId] = current
            snapshot.copy(
                contacts = contacts,
                preferences = snapshot.preferences.copy(permissions = permissions),
            )
        }
    }

    override suspend fun setPaused(paused: Boolean) {
        mutableState.update {
            it.copy(
                preferences = it.preferences.copy(paused = paused),
                notice = if (paused) "Alerts paused." else "Alerts resumed.",
            )
        }
    }

    override suspend fun removeDevice(deviceId: String) {
        mutableState.update { snapshot ->
            snapshot.copy(
                devices = snapshot.devices.map {
                    if (it.id == deviceId) {
                        it.copy(status = DeviceStatus.REVOKED, revokedAt = Instant.now(clock))
                    } else {
                        it
                    }
                },
                notice = "Device removed.",
            )
        }
    }

    private fun demoSnapshot(email: String, now: Instant): AppSnapshot {
        val current = Device(
            id = "device-pixel-9",
            name = pendingDeviceName,
            osVersion = "Android 15",
            appVersion = "0.1.0",
            status = DeviceStatus.ACTIVE,
            lastReportedState = ProtectionState.PROTECTED,
            lastHeartbeatAt = now.minus(2, ChronoUnit.MINUTES),
            policyVersion = 7,
            enrolledAt = now.minus(40, ChronoUnit.DAYS),
            isCurrent = true,
        )
        val secondary = Device(
            id = "device-pixel-7",
            name = "Pixel 7",
            osVersion = "Android 14",
            appVersion = "0.1.0",
            status = DeviceStatus.ACTIVE,
            lastReportedState = ProtectionState.DEGRADED,
            lastHeartbeatAt = now.minus(36, ChronoUnit.MINUTES),
            policyVersion = 6,
            enrolledAt = now.minus(90, ChronoUnit.DAYS),
        )
        val removed = Device(
            id = "device-old",
            name = "Galaxy S22",
            osVersion = "Android 13",
            appVersion = "0.0.9",
            status = DeviceStatus.REVOKED,
            lastReportedState = ProtectionState.DISABLED,
            lastHeartbeatAt = now.minus(120, ChronoUnit.DAYS),
            policyVersion = 5,
            enrolledAt = now.minus(200, ChronoUnit.DAYS),
            revokedAt = now.minus(100, ChronoUnit.DAYS),
        )

        val mayaConsents = mapOf(
            AlertClass.OFFLINE to true,
            AlertClass.TAMPERED to true,
            AlertClass.FILTERING to true,
            AlertClass.DISABLED to false,
            AlertClass.RECOVERY to true,
        )
        val mayaPermissions = mapOf(
            AlertClass.OFFLINE to true,
            AlertClass.TAMPERED to true,
            AlertClass.FILTERING to false,
            AlertClass.DISABLED to true,
            AlertClass.RECOVERY to true,
        )
        val alexConsents = mapOf(
            AlertClass.OFFLINE to true,
            AlertClass.TAMPERED to true,
            AlertClass.FILTERING to false,
            AlertClass.DISABLED to false,
            AlertClass.RECOVERY to false,
        )
        val contacts = listOf(
            Contact(
                id = "contact-maya",
                name = "Maya Chen",
                email = "maya@example.test",
                status = ContactStatus.ACCEPTED,
                createdAt = now.minus(18, ChronoUnit.DAYS),
                consentTimestamp = now.minus(17, ChronoUnit.DAYS),
                consents = mayaConsents,
                ownerPermissions = mayaPermissions,
            ),
            Contact(
                id = "contact-alex",
                name = "Alex Rivera",
                email = "alex@example.test",
                status = ContactStatus.PENDING,
                createdAt = now.minus(2, ChronoUnit.DAYS),
                inviteExpiresAt = now.plus(1, ChronoUnit.DAYS),
            ),
            Contact(
                id = "contact-jordan",
                name = "Jordan Lee",
                email = "jordan@example.test",
                status = ContactStatus.REVOKED,
                createdAt = now.minus(60, ChronoUnit.DAYS),
                consentTimestamp = now.minus(59, ChronoUnit.DAYS),
                consents = alexConsents,
            ),
        )

        val deliveries = listOf(
            Delivery(
                id = "delivery-1",
                contactId = "contact-maya",
                deliveryClass = DeliveryClass.TAMPERED,
                status = DeliveryStatus.SENT,
                attempts = 1,
                createdAt = now.minus(2, ChronoUnit.HOURS),
            ),
            Delivery(
                id = "delivery-2",
                contactId = "contact-maya",
                deliveryClass = DeliveryClass.DISABLED,
                status = DeliveryStatus.RETRYING,
                attempts = 2,
                createdAt = now.minus(5, ChronoUnit.HOURS),
            ),
            Delivery(
                id = "delivery-3",
                contactId = "contact-maya",
                deliveryClass = DeliveryClass.INVITATION,
                status = DeliveryStatus.SENT,
                attempts = 1,
                createdAt = now.minus(1, ChronoUnit.DAYS),
            ),
            Delivery(
                id = "delivery-4",
                contactId = "contact-alex",
                deliveryClass = DeliveryClass.OFFLINE,
                status = DeliveryStatus.DEAD,
                attempts = 4,
                createdAt = now.minus(2, ChronoUnit.DAYS),
            ),
        )

        val evidence = LocalProtectionEvidence(
            freshTun = true,
            policyVerified = true,
            resolverHealthy = true,
            dnsForwardingHealthy = true,
        )

        return AppSnapshot(
            session = SessionState.SignedIn(email = email, onboardingComplete = true),
            devices = listOf(current, secondary, removed),
            selectedDeviceId = current.id,
            protection = ProtectionSnapshot(
                state = ProtectionState.PROTECTED,
                evidence = evidence,
                lastHeartbeatAt = now.minus(2, ChronoUnit.MINUTES),
                evaluatedAt = now,
                policyVersion = 7,
                policyVersionLatest = 7,
                isLive = true,
                healthEvidenceAt = now.minus(2, ChronoUnit.MINUTES),
                healthFreshness = HealthEvidenceFreshness.FRESH,
                isDemo = true,
            ),
            policy = ProtectionPolicy(
                adultContent = true,
                adultAds = true,
                safeSearch = true,
                youtubeRestrictedMode = true,
                knownProxies = true,
                policyVersion = 7,
                updatedAt = now.minus(1, ChronoUnit.DAYS),
            ),
            contacts = contacts,
            preferences = NotificationPreferences(
                paused = true,
                permissions = mapOf(
                    "contact-maya" to mayaPermissions,
                ),
            ),
            deliveries = deliveries,
            dataCapturedAt = now,
        )
    }
}
