package com.guardrail.core.data

data class PersistedHeartbeatSequence(
    val formatVersion: Int,
    val deviceId: String,
    val lastReservedSequence: Long,
    val lastAcknowledgedSequence: Long?,
    val lastSuccessfulHeartbeatAt: String?,
    val lastServerState: String?,
    val duplicate: Boolean,
)

class HeartbeatSequenceStorageException(cause: Throwable? = null) :
    Exception("heartbeat sequence storage failed", cause)

interface HeartbeatSequencePersistence {
    /** Returns null only when no sequence record exists. Corrupt records throw. */
    fun read(): PersistedHeartbeatSequence?
    fun write(record: PersistedHeartbeatSequence): Boolean
    fun clear(): Boolean
}

enum class SequenceFailure {
    NOT_INITIALIZED,
    CORRUPT,
    DEVICE_MISMATCH,
    STORAGE,
    EXHAUSTED,
}

sealed interface SequenceReservation {
    data class Reserved(val sequence: Long) : SequenceReservation
    data class Failure(val reason: SequenceFailure) : SequenceReservation
}

data class StoredCheckIn(
    val lastSuccessfulAt: String?,
    val acceptedSequence: Long?,
    val serverState: String?,
    val duplicate: Boolean,
)

interface HeartbeatSequenceStore {
    /**
     * Explicitly links a newly enrolled device to a fresh sequence record.
     * This is the only path that may establish sequence 1.
     */
    fun initialize(deviceId: String): Boolean

    fun reserveNext(deviceId: String): SequenceReservation

    fun acknowledge(
        deviceId: String,
        sequence: Long,
        serverTimestamp: String?,
        serverState: String?,
        duplicate: Boolean,
    ): Boolean

    fun readCheckIn(deviceId: String): StoredCheckIn?
}

/**
 * Durable sequence engine over the project's existing scalar storage.
 *
 * The reservation write completes before a caller can sign or send. A gap is
 * always preferred to reuse: a process crash after reservation leaves the next
 * process at N+1. A missing or corrupt record is never interpreted as sequence
 * one, because the backend cannot reveal the last accepted sequence.
 */
class PersistentHeartbeatSequenceStore(
    private val persistence: HeartbeatSequencePersistence,
) : HeartbeatSequenceStore {

    private val lock = Any()

    override fun initialize(deviceId: String): Boolean = synchronized(lock) {
        val existing = readValidated(deviceId)
        when (existing) {
            is ReadResult.Missing -> write(
                PersistedHeartbeatSequence(
                    formatVersion = FORMAT_VERSION,
                    deviceId = deviceId,
                    lastReservedSequence = 0,
                    lastAcknowledgedSequence = null,
                    lastSuccessfulHeartbeatAt = null,
                    lastServerState = null,
                    duplicate = false,
                ),
            )
            is ReadResult.Valid -> existing.record.deviceId == deviceId
            is ReadResult.Invalid -> false
        }
    }

    override fun reserveNext(deviceId: String): SequenceReservation = synchronized(lock) {
        val record = when (val read = readValidated(deviceId)) {
            is ReadResult.Missing -> return SequenceReservation.Failure(SequenceFailure.NOT_INITIALIZED)
            is ReadResult.Invalid -> return SequenceReservation.Failure(read.reason)
            is ReadResult.Valid -> read.record
        }
        val acknowledged = record.lastAcknowledgedSequence ?: 0L
        val base = maxOf(record.lastReservedSequence, acknowledged)
        if (base >= Long.MAX_VALUE) {
            return SequenceReservation.Failure(SequenceFailure.EXHAUSTED)
        }
        val next = base + 1
        val updated = record.copy(lastReservedSequence = next)
        if (!write(updated)) {
            return SequenceReservation.Failure(SequenceFailure.STORAGE)
        }
        SequenceReservation.Reserved(next)
    }

    override fun acknowledge(
        deviceId: String,
        sequence: Long,
        serverTimestamp: String?,
        serverState: String?,
        duplicate: Boolean,
    ): Boolean = synchronized(lock) {
        val record = when (val read = readValidated(deviceId)) {
            is ReadResult.Valid -> read.record
            is ReadResult.Missing, is ReadResult.Invalid -> return false
        }
        if (sequence <= 0 || sequence > record.lastReservedSequence) return false
        val acknowledged = maxOf(record.lastAcknowledgedSequence ?: 0L, sequence)
        val updated = record.copy(
            lastAcknowledgedSequence = acknowledged,
            lastSuccessfulHeartbeatAt = serverTimestamp,
            lastServerState = serverState,
            duplicate = duplicate,
        )
        write(updated)
    }

    override fun readCheckIn(deviceId: String): StoredCheckIn? = synchronized(lock) {
        val record = when (val read = readValidated(deviceId)) {
            is ReadResult.Valid -> read.record
            is ReadResult.Missing, is ReadResult.Invalid -> return null
        }
        StoredCheckIn(
            lastSuccessfulAt = record.lastSuccessfulHeartbeatAt,
            acceptedSequence = record.lastAcknowledgedSequence,
            serverState = record.lastServerState,
            duplicate = record.duplicate,
        )
    }

    fun clear(): Boolean = synchronized(lock) {
        try {
            persistence.clear()
        } catch (exception: Exception) {
            false
        }
    }

    private fun readValidated(deviceId: String): ReadResult {
        val record = try {
            persistence.read()
        } catch (exception: Exception) {
            return ReadResult.Invalid(SequenceFailure.CORRUPT)
        } ?: return ReadResult.Missing

        if (record.formatVersion != FORMAT_VERSION) {
            return ReadResult.Invalid(SequenceFailure.CORRUPT)
        }
        if (record.deviceId != deviceId) {
            return ReadResult.Invalid(SequenceFailure.DEVICE_MISMATCH)
        }
        val reserved = record.lastReservedSequence
        val acknowledged = record.lastAcknowledgedSequence
        if (reserved < 0 || (acknowledged != null && acknowledged < 0)) {
            return ReadResult.Invalid(SequenceFailure.CORRUPT)
        }
        if (acknowledged != null && acknowledged > reserved) {
            return ReadResult.Invalid(SequenceFailure.CORRUPT)
        }
        return ReadResult.Valid(record)
    }

    private fun write(record: PersistedHeartbeatSequence): Boolean = try {
        persistence.write(record)
    } catch (exception: Exception) {
        false
    }

    private sealed interface ReadResult {
        data class Valid(val record: PersistedHeartbeatSequence) : ReadResult
        data class Invalid(val reason: SequenceFailure) : ReadResult
        data object Missing : ReadResult
    }

    companion object {
        const val FORMAT_VERSION = 1
        const val MAX_SEQUENCE = Long.MAX_VALUE
    }
}
