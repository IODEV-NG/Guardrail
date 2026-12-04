package com.guardrail.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatSequenceTest {

    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val otherDevice = "22222222-2222-4222-8222-222222222222"

    @Test
    fun `first reservation is one and subsequent reservations are strictly increasing`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))

        assertEquals(SequenceReservation.Reserved(1), fixture.store.reserveNext(deviceId))
        assertEquals(SequenceReservation.Reserved(2), fixture.store.reserveNext(deviceId))
        assertEquals(SequenceReservation.Reserved(3), fixture.store.reserveNext(deviceId))
    }

    @Test
    fun `missing record is not treated as a first reservation`() {
        val fixture = Fixture()

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.NOT_INITIALIZED),
            fixture.store.reserveNext(deviceId),
        )
        assertNull(fixture.persistence.record)
    }

    @Test
    fun `corrupt or inconsistent records fail closed`() {
        val fixture = Fixture()
        fixture.persistence.record = record(deviceId, reserved = 9, acknowledged = 10)

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.CORRUPT),
            fixture.store.reserveNext(deviceId),
        )
        assertFalse(fixture.store.initialize(deviceId))

        fixture.persistence.record = record(deviceId, reserved = 9).copy(formatVersion = 99)
        assertEquals(
            SequenceReservation.Failure(SequenceFailure.CORRUPT),
            fixture.store.reserveNext(deviceId),
        )
    }

    @Test
    fun `a record for another device cannot be reused`() {
        val fixture = Fixture()
        fixture.persistence.record = record(otherDevice, reserved = 4)

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.DEVICE_MISMATCH),
            fixture.store.reserveNext(deviceId),
        )
        assertFalse(fixture.store.initialize(deviceId))
    }

    @Test
    fun `a failed commit returns no sequence and no request`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        fixture.persistence.writeFailure = true

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.STORAGE),
            fixture.store.reserveNext(deviceId),
        )
        assertEquals(0L, fixture.persistence.record?.lastReservedSequence)
    }

    @Test
    fun `process death after reservation leaves the next process at the next sequence`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        assertEquals(SequenceReservation.Reserved(1), fixture.store.reserveNext(deviceId))

        val restarted = PersistentHeartbeatSequenceStore(fixture.persistence)
        assertEquals(SequenceReservation.Reserved(2), restarted.reserveNext(deviceId))
    }

    @Test
    fun `process death after acknowledgement still advances rather than reuses`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        assertEquals(SequenceReservation.Reserved(1), fixture.store.reserveNext(deviceId))
        assertTrue(
            fixture.store.acknowledge(
                deviceId = deviceId,
                sequence = 1,
                serverTimestamp = "2026-01-01T12:00:01Z",
                serverState = "DEGRADED",
                duplicate = false,
            ),
        )

        val restarted = PersistentHeartbeatSequenceStore(fixture.persistence)
        assertEquals(SequenceReservation.Reserved(2), restarted.reserveNext(deviceId))
        val checkIn = restarted.readCheckIn(deviceId)!!
        assertEquals(1L, checkIn.acceptedSequence)
        assertEquals("2026-01-01T12:00:01Z", checkIn.lastSuccessfulAt)
    }

    @Test
    fun `acknowledgement never decreases and cannot exceed the reservation`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        assertEquals(SequenceReservation.Reserved(1), fixture.store.reserveNext(deviceId))
        assertEquals(SequenceReservation.Reserved(2), fixture.store.reserveNext(deviceId))

        assertTrue(
            fixture.store.acknowledge(deviceId, 1, "2026-01-01T12:00:01Z", "DEGRADED", false),
        )
        assertFalse(
            fixture.store.acknowledge(deviceId, 99, "2026-01-01T12:00:02Z", "DEGRADED", false),
        )
        assertEquals(1L, fixture.store.readCheckIn(deviceId)?.acceptedSequence)
    }

    @Test
    fun `acknowledgement metadata failure does not roll back the reserved sequence`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        assertEquals(SequenceReservation.Reserved(1), fixture.store.reserveNext(deviceId))
        fixture.persistence.writeFailure = true

        assertFalse(
            fixture.store.acknowledge(deviceId, 1, "2026-01-01T12:00:01Z", "DEGRADED", false),
        )
        fixture.persistence.writeFailure = false
        assertEquals(SequenceReservation.Reserved(2), fixture.store.reserveNext(deviceId))
    }

    @Test
    fun `maximum sequence is exhausted without wraparound`() {
        val fixture = Fixture()
        fixture.persistence.record = record(
            deviceId,
            reserved = Long.MAX_VALUE,
            acknowledged = Long.MAX_VALUE,
        )

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.EXHAUSTED),
            fixture.store.reserveNext(deviceId),
        )
        assertEquals(Long.MAX_VALUE, fixture.persistence.record?.lastReservedSequence)
    }

    @Test
    fun `clear removes the sequence record`() {
        val fixture = Fixture()
        assertTrue(fixture.store.initialize(deviceId))
        fixture.store.clear()

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.NOT_INITIALIZED),
            fixture.store.reserveNext(deviceId),
        )
    }

    private fun record(
        device: String,
        reserved: Long,
        acknowledged: Long? = null,
    ) = PersistedHeartbeatSequence(
        formatVersion = PersistentHeartbeatSequenceStore.FORMAT_VERSION,
        deviceId = device,
        lastReservedSequence = reserved,
        lastAcknowledgedSequence = acknowledged,
        lastSuccessfulHeartbeatAt = null,
        lastServerState = null,
        duplicate = false,
    )

    private class Fixture {
        val persistence = InMemoryHeartbeatPersistence()
        val store = PersistentHeartbeatSequenceStore(persistence)
    }
}

private class InMemoryHeartbeatPersistence : HeartbeatSequencePersistence {
    var record: PersistedHeartbeatSequence? = null
    var writeFailure = false
    var readFailure = false

    override fun read(): PersistedHeartbeatSequence? {
        if (readFailure) throw HeartbeatSequenceStorageException()
        return record
    }

    override fun write(record: PersistedHeartbeatSequence): Boolean {
        if (writeFailure) return false
        this.record = record
        return true
    }

    override fun clear(): Boolean {
        record = null
        return true
    }
}
