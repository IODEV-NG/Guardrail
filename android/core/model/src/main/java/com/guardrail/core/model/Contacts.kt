package com.guardrail.core.model

import java.time.Instant

enum class ContactStatus(val wireToken: String) {
    PENDING("pending"),
    ACCEPTED("accepted"),
    REVOKED("revoked");
}

/** The five two-sided consent and permission keys. */
enum class AlertClass(val wireToken: String) {
    OFFLINE("offline"),
    TAMPERED("tampered"),
    FILTERING("filtering"),
    DISABLED("disabled"),
    RECOVERY("recovery");
}

/** Delivery classes include the delivery-only invitation row. */
enum class DeliveryClass(val wireToken: String, val consentKey: AlertClass?) {
    OFFLINE("offline", AlertClass.OFFLINE),
    TAMPERED("tampered", AlertClass.TAMPERED),
    FILTERING_UNAVAILABLE("filtering_unavailable", AlertClass.FILTERING),
    DISABLED("disabled", AlertClass.DISABLED),
    RECOVERY("recovery", AlertClass.RECOVERY),
    INVITATION("invitation", null);

    companion object {
        fun fromWire(value: String): DeliveryClass? =
            entries.firstOrNull { it.wireToken == value.lowercase() }
    }
}

enum class DeliveryStatus(val wireToken: String) {
    PENDING("pending"),
    RETRYING("retrying"),
    HANDED_OFF("handed_off"),
    SENT("sent"),
    DEAD("dead");

    companion object {
        fun fromWire(value: String): DeliveryStatus? =
            entries.firstOrNull { it.wireToken == value.lowercase() }
    }
}

data class Contact(
    val id: String,
    val name: String,
    val email: String,
    val status: ContactStatus,
    val createdAt: Instant,
    val inviteExpiresAt: Instant? = null,
    val consentTimestamp: Instant? = null,
    val consents: Map<AlertClass, Boolean> = emptyMap(),
    val ownerPermissions: Map<AlertClass, Boolean> = emptyMap(),
) {
    fun effective(alertClass: AlertClass): Boolean =
        status == ContactStatus.ACCEPTED &&
            consents[alertClass] == true &&
            ownerPermissions[alertClass] == true

    fun activeAlertCount(): Int = AlertClass.entries.count(::effective)
}

data class Delivery(
    val id: String,
    val contactId: String,
    val deliveryClass: DeliveryClass,
    val status: DeliveryStatus,
    val attempts: Int,
    val createdAt: Instant,
)

/** Invitation deliveries are not protection alerts and never enter Activity. */
fun List<Delivery>.protectionAlerts(): List<Delivery> =
    filter { it.deliveryClass != DeliveryClass.INVITATION }
        .sortedByDescending { it.createdAt }

data class NotificationPreferences(
    val paused: Boolean,
    val permissions: Map<String, Map<AlertClass, Boolean>>,
)
