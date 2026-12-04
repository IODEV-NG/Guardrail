package com.guardrail.android

import android.content.Context
import com.guardrail.core.data.DeviceIdentityStorageException
import com.guardrail.core.data.DeviceIdentityStore
import com.guardrail.core.data.HeartbeatSequencePersistence
import com.guardrail.core.data.HeartbeatSequenceStorageException
import com.guardrail.core.data.HeartbeatSequenceStore
import com.guardrail.core.data.PersistedHeartbeatSequence
import com.guardrail.core.data.PersistentHeartbeatSequenceStore
import com.guardrail.core.data.SequenceReservation
import com.guardrail.core.data.StoredCheckIn
import com.guardrail.core.data.StoredDeviceIdentity
import com.guardrail.core.data.StoredDeviceStatus

/**
 * Device identifiers and enrollment bookkeeping only. The private key is in
 * Android Keystore and the public key is not persisted here.
 *
 * Only one identity can exist at a time. A failed `commit()` is surfaced as a
 * storage failure; it is never treated as an empty identity that would allow a
 * silent second enrollment.
 */
class SharedPreferencesDeviceIdentityStore(
    context: Context,
) : DeviceIdentityStore, HeartbeatSequenceStore {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    private val sequences = PersistentHeartbeatSequenceStore(
        object : HeartbeatSequencePersistence {
            override fun read(): PersistedHeartbeatSequence? {
                if (!preferences.contains(KEY_SEQUENCE_FORMAT)) return null
                if (!preferences.contains(KEY_SEQUENCE_DEVICE) ||
                    !preferences.contains(KEY_SEQUENCE_RESERVED)
                ) {
                    throw HeartbeatSequenceStorageException()
                }
                val format = preferences.getInt(KEY_SEQUENCE_FORMAT, -1)
                val device = preferences.getString(KEY_SEQUENCE_DEVICE, null)
                    ?: throw HeartbeatSequenceStorageException()
                val reserved = preferences.getLong(KEY_SEQUENCE_RESERVED, -1L)
                val acknowledged = if (preferences.contains(KEY_SEQUENCE_ACKNOWLEDGED)) {
                    preferences.getLong(KEY_SEQUENCE_ACKNOWLEDGED, -1L)
                } else {
                    null
                }
                return PersistedHeartbeatSequence(
                    formatVersion = format,
                    deviceId = device,
                    lastReservedSequence = reserved,
                    lastAcknowledgedSequence = acknowledged,
                    lastSuccessfulHeartbeatAt = preferences.getString(
                        KEY_SEQUENCE_SUCCESS_AT,
                        null,
                    ),
                    lastServerState = preferences.getString(KEY_SEQUENCE_SERVER_STATE, null),
                    duplicate = preferences.getBoolean(KEY_SEQUENCE_DUPLICATE, false),
                )
            }

            override fun write(record: PersistedHeartbeatSequence): Boolean {
                val editor = preferences.edit()
                    .putInt(KEY_SEQUENCE_FORMAT, record.formatVersion)
                    .putString(KEY_SEQUENCE_DEVICE, record.deviceId)
                    .putLong(KEY_SEQUENCE_RESERVED, record.lastReservedSequence)
                    .putBoolean(KEY_SEQUENCE_DUPLICATE, record.duplicate)
                val acknowledged = record.lastAcknowledgedSequence
                if (acknowledged == null) {
                    editor.remove(KEY_SEQUENCE_ACKNOWLEDGED)
                } else {
                    editor.putLong(KEY_SEQUENCE_ACKNOWLEDGED, acknowledged)
                }
                putOrRemove(editor, KEY_SEQUENCE_SUCCESS_AT, record.lastSuccessfulHeartbeatAt)
                putOrRemove(editor, KEY_SEQUENCE_SERVER_STATE, record.lastServerState)
                return editor.commit()
            }

            override fun clear(): Boolean {
                val editor = preferences.edit()
                SEQUENCE_KEYS.forEach(editor::remove)
                return editor.commit()
            }
        },
    )

    override fun initialize(deviceId: String): Boolean = sequences.initialize(deviceId)

    override fun reserveNext(deviceId: String): SequenceReservation =
        sequences.reserveNext(deviceId)

    override fun acknowledge(
        deviceId: String,
        sequence: Long,
        serverTimestamp: String?,
        serverState: String?,
        duplicate: Boolean,
    ): Boolean = sequences.acknowledge(
        deviceId = deviceId,
        sequence = sequence,
        serverTimestamp = serverTimestamp,
        serverState = serverState,
        duplicate = duplicate,
    )

    override fun readCheckIn(deviceId: String): StoredCheckIn? = sequences.readCheckIn(deviceId)

    override fun read(): StoredDeviceIdentity? {
        if (!preferences.contains(KEY_OWNER_HASH)) return null
        val ownerHash = preferences.getString(KEY_OWNER_HASH, null)
            ?.takeIf { it.isNotBlank() }
            ?: throw DeviceIdentityStorageException("Device identity is incomplete.")
        val status = preferences.getString(KEY_STATUS, null)?.let {
            runCatching { StoredDeviceStatus.valueOf(it) }.getOrNull()
                ?: throw DeviceIdentityStorageException("Device identity has an invalid status.")
        }
        val identity = StoredDeviceIdentity(
            deviceId = preferences.getString(KEY_DEVICE_ID, null),
            keyId = preferences.getString(KEY_KEY_ID, null),
            enrolledAt = preferences.getString(KEY_ENROLLED_AT, null),
            ownerHash = ownerHash,
            status = status,
            pending = preferences.getBoolean(KEY_PENDING, false),
            pendingName = preferences.getString(KEY_PENDING_NAME, null),
        )
        if (identity.pending && identity.pendingName.isNullOrBlank()) {
            throw DeviceIdentityStorageException("Pending device identity is incomplete.")
        }
        return identity
    }

    override fun write(identity: StoredDeviceIdentity) {
        if (identity.ownerHash.isBlank()) {
            throw DeviceIdentityStorageException("Refusing to store an unowned identity.")
        }
        val editor = preferences.edit()
            .putString(KEY_OWNER_HASH, identity.ownerHash)
            .putBoolean(KEY_PENDING, identity.pending)
        putOrRemove(editor, KEY_DEVICE_ID, identity.deviceId)
        putOrRemove(editor, KEY_KEY_ID, identity.keyId)
        putOrRemove(editor, KEY_ENROLLED_AT, identity.enrolledAt)
        putOrRemove(editor, KEY_PENDING_NAME, identity.pendingName)
        putOrRemove(editor, KEY_STATUS, identity.status?.name)
        if (!editor.commit()) {
            throw DeviceIdentityStorageException("Device identity could not be written.")
        }
    }

    override fun clear() {
        sequences.clear()
        val editor = preferences.edit()
        for (key in ALL_KEYS) editor.remove(key)
        if (!editor.commit()) {
            throw DeviceIdentityStorageException("Device identity could not be cleared.")
        }
    }

    private fun putOrRemove(
        editor: android.content.SharedPreferences.Editor,
        key: String,
        value: String?,
    ) {
        if (value == null) editor.remove(key) else editor.putString(key, value)
    }

    private companion object {
        const val PREFERENCES_NAME = "guardrail.device.identity"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_KEY_ID = "key_id"
        const val KEY_ENROLLED_AT = "enrolled_at"
        const val KEY_OWNER_HASH = "owner_hash"
        const val KEY_STATUS = "status"
        const val KEY_PENDING = "pending"
        const val KEY_PENDING_NAME = "pending_name"
        const val KEY_SEQUENCE_FORMAT = "heartbeat_sequence_format"
        const val KEY_SEQUENCE_DEVICE = "heartbeat_sequence_device_id"
        const val KEY_SEQUENCE_RESERVED = "heartbeat_sequence_reserved"
        const val KEY_SEQUENCE_ACKNOWLEDGED = "heartbeat_sequence_acknowledged"
        const val KEY_SEQUENCE_SUCCESS_AT = "heartbeat_last_success_at"
        const val KEY_SEQUENCE_SERVER_STATE = "heartbeat_last_server_state"
        const val KEY_SEQUENCE_DUPLICATE = "heartbeat_last_duplicate"
        val ALL_KEYS = listOf(
            KEY_DEVICE_ID,
            KEY_KEY_ID,
            KEY_ENROLLED_AT,
            KEY_OWNER_HASH,
            KEY_STATUS,
            KEY_PENDING,
            KEY_PENDING_NAME,
        )
        val SEQUENCE_KEYS = listOf(
            KEY_SEQUENCE_FORMAT,
            KEY_SEQUENCE_DEVICE,
            KEY_SEQUENCE_RESERVED,
            KEY_SEQUENCE_ACKNOWLEDGED,
            KEY_SEQUENCE_SUCCESS_AT,
            KEY_SEQUENCE_SERVER_STATE,
            KEY_SEQUENCE_DUPLICATE,
        )
    }
}
