package com.guardrail.core.model

import java.time.Instant

data class AppSnapshot(
    val session: SessionState,
    val devices: List<Device> = emptyList(),
    val selectedDeviceId: String? = null,
    val protection: ProtectionSnapshot? = null,
    val checkIn: HeartbeatCheckIn = HeartbeatCheckIn(),
    val policy: ProtectionPolicy? = null,
    val contacts: List<Contact> = emptyList(),
    val preferences: NotificationPreferences = NotificationPreferences(false, emptyMap()),
    val deliveries: List<Delivery> = emptyList(),
    val isBusy: Boolean = false,
    val notice: String? = null,
    val dataCapturedAt: Instant? = null,
) {
    val selectedDevice: Device?
        get() = devices.firstOrNull { it.id == selectedDeviceId }

    val activeDevices: List<Device>
        get() = devices.filter { it.status == DeviceStatus.ACTIVE }

    val acceptedContacts: List<Contact>
        get() = contacts.filter { it.status == ContactStatus.ACCEPTED }

    val pendingContacts: List<Contact>
        get() = contacts.filter { it.status == ContactStatus.PENDING }

    val alertDeliveries: List<Delivery>
        get() = deliveries.protectionAlerts()
}
