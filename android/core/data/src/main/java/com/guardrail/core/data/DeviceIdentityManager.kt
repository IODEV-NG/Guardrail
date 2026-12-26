package com.guardrail.core.data

import com.guardrail.core.model.Device
import com.guardrail.core.model.DeviceStatus
import com.guardrail.core.model.ProtectionState
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Qualifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PersistenceDispatcher

enum class DeviceFailureKind {
    NOT_SIGNED_IN,
    ACCOUNT_MISMATCH,
    NETWORK,
    UNCERTAIN,
    KEY_CONFLICT,
    DEVICE_LIMIT,
    VALIDATION,
    RATE_LIMITED,
    AUTHENTICATION,
    ACCOUNT_DISABLED,
    KEY_INVALIDATED,
    STORAGE,
    CONFIGURATION,
    INVALID_RESPONSE,
    SERVER,
    NOT_FOUND,
    REVOKED,
}

data class DeviceFailure(
    val kind: DeviceFailureKind,
    val retryAfterSeconds: Long? = null,
)

sealed interface DeviceResult<out T> {
    data class Success<T>(val value: T) : DeviceResult<T>
    data class Failure(val failure: DeviceFailure) : DeviceResult<Nothing>
}

data class EnrolledDevice(
    val deviceId: String,
    val deviceName: String,
    val enrolledAt: Instant,
)

sealed interface DeviceEnrollmentState {
    data object Restoring : DeviceEnrollmentState
    data object NotEnrolled : DeviceEnrollmentState
    data object Enrolling : DeviceEnrollmentState
    data class Enrolled(val device: EnrolledDevice) : DeviceEnrollmentState

    /** A request may have reached the server; only the same key may be retried. */
    data object Uncertain : DeviceEnrollmentState
    data class Failed(val failure: DeviceFailure) : DeviceEnrollmentState
    data object KeyInvalidated : DeviceEnrollmentState
    data class Revoked(val deviceId: String) : DeviceEnrollmentState
}

/**
 * Device identity is deliberately separate from account identity. The account is
 * represented only by a one-way hash used to refuse reusing this phone's key
 * under a different signed-in account.
 */
interface HeartbeatIdentityRecovery {
    /** A server 404 device_revoked is authoritative for server reporting. */
    suspend fun markServerRevoked(deviceId: String)

    /** Keystore invalidation stops signing/reporting; no replacement key is made. */
    suspend fun markKeyInvalidated()
}

interface DeviceIdentityManager {
    val enrollment: StateFlow<DeviceEnrollmentState>
    val currentDeviceId: String?

    suspend fun restore(): DeviceResult<Unit>
    suspend fun enroll(deviceName: String): DeviceResult<EnrolledDevice>
    suspend fun retryEnrollment(): DeviceResult<EnrolledDevice>

    /** Explicit, user-confirmed re-enrollment. Never called automatically. */
    suspend fun reenroll(): DeviceResult<Unit>

    suspend fun listDevices(): DeviceResult<List<Device>>
    suspend fun deviceDetail(deviceId: String): DeviceResult<Device>
    suspend fun revokeDevice(deviceId: String): DeviceResult<Unit>

    /**
     * Forgets this phone's enrolment and deletes its device key, without calling
     * the backend. Only for after the account was deleted, when the server copy
     * of the device is already gone.
     */
    suspend fun forgetLocalIdentity(): DeviceResult<Unit> = DeviceResult.Success(Unit)
}

/** Work the app does on this phone once the account was deleted on the server. */
fun interface AccountDeletionCleanup {
    suspend fun afterAccountDeleted()
}

class DeviceIdentityRepository(
    private val api: DeviceApi,
    private val keyStore: DeviceKeyStore,
    private val identityStore: DeviceIdentityStore,
    private val sessions: AuthSessionManager,
    private val platform: String,
    private val osVersion: String?,
    private val appVersion: String?,
    private val sequenceStore: HeartbeatSequenceStore? = null,
    @param:PersistenceDispatcher
    private val persistenceDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DeviceIdentityManager, HeartbeatIdentityRecovery {

    private val mutableEnrollment =
        MutableStateFlow<DeviceEnrollmentState>(DeviceEnrollmentState.Restoring)
    override val enrollment: StateFlow<DeviceEnrollmentState> = mutableEnrollment.asStateFlow()

    private val mutex = Mutex()

    override val currentDeviceId: String?
        get() = runCatching { identityStore.read()?.deviceId }.getOrNull()

    override suspend fun restore(): DeviceResult<Unit> = withContext(persistenceDispatcher) {
        mutex.withLock {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return@withLock storageFailure()
        }

        if (identity == null) {
            mutableEnrollment.value = DeviceEnrollmentState.NotEnrolled
            return@withLock DeviceResult.Success(Unit)
        }

        val keyPresent = try {
            keyStore.hasKey()
        } catch (exception: DeviceKeyException) {
            mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.KEY_INVALIDATED))
        }
        if (!keyPresent) {
            mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.KEY_INVALIDATED))
        }
        // An alias can survive while its key is permanently invalidated. Probe
        // the public key so an invalidated identity is never shown as enrolled.
        try {
            keyStore.getPublicKey()
        } catch (exception: DeviceKeyException) {
            mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.KEY_INVALIDATED))
        }

        if (identity.pending) {
            mutableEnrollment.value = DeviceEnrollmentState.Uncertain
            return@withLock DeviceResult.Success(Unit)
        }

        val deviceId = identity.deviceId
        val enrolledAt = identity.enrolledAt
        if (deviceId == null || identity.keyId == null || enrolledAt == null || identity.status == null) {
            mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.KEY_INVALIDATED))
        }

        val account = signedInEmail()
        if (account != null && identity.ownerHash != DeviceIdentityHash.owner(account)) {
            mutableEnrollment.value = DeviceEnrollmentState.Failed(
                DeviceFailure(DeviceFailureKind.ACCOUNT_MISMATCH),
            )
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.ACCOUNT_MISMATCH))
        }

        if (identity.status == StoredDeviceStatus.REVOKED) {
            mutableEnrollment.value = DeviceEnrollmentState.Revoked(deviceId)
            return@withLock DeviceResult.Failure(DeviceFailure(DeviceFailureKind.REVOKED))
        }

        val enrolled = EnrolledDevice(
            deviceId = deviceId,
            deviceName = identity.pendingName ?: "This phone",
            enrolledAt = parseInstantOrNull(enrolledAt) ?: Instant.EPOCH,
        )
        mutableEnrollment.value = DeviceEnrollmentState.Enrolled(enrolled)
        DeviceResult.Success(Unit)
        }
    }

    override suspend fun enroll(deviceName: String): DeviceResult<EnrolledDevice> =
        withContext(persistenceDispatcher) {
        mutex.withLock {
            val account = signedInEmail()
                ?: return@withLock failure(DeviceFailureKind.NOT_SIGNED_IN)
            val cleanedName = deviceName.trim().replace(Regex("\\s+"), " ")
            if (cleanedName.isBlank() || cleanedName.length > 100) {
                return@withLock failure(DeviceFailureKind.VALIDATION)
            }

            val ownerHash = DeviceIdentityHash.owner(account)
            var identity = try {
                identityStore.read()
            } catch (exception: DeviceIdentityStorageException) {
                return@withLock storageFailure()
            }

            if (identity != null && identity.ownerHash != ownerHash) {
                mutableEnrollment.value = DeviceEnrollmentState.Failed(
                    DeviceFailure(DeviceFailureKind.ACCOUNT_MISMATCH),
                )
                return@withLock failure(DeviceFailureKind.ACCOUNT_MISMATCH)
            }
            if (identity?.status == StoredDeviceStatus.REVOKED) {
                mutableEnrollment.value = DeviceEnrollmentState.Revoked(identity.deviceId.orEmpty())
                return@withLock failure(DeviceFailureKind.REVOKED)
            }
            if (identity != null && !identity.pending && identity.deviceId != null) {
                val keyPresent = try {
                    keyStore.hasKey()
                } catch (exception: DeviceKeyException) {
                    mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                    return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
                }
                if (!keyPresent) {
                    mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                    return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
                }
                val publicKey = try {
                    keyStore.getPublicKey()
                } catch (exception: DeviceKeyException) {
                    mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                    return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
                }
                if (!selfTest(publicKey)) {
                    mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                    return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
                }
                // Do not report an already-enrolled phone as usable when its
                // sequence record is missing or corrupt. This is a read-only
                // check; an existing install is never silently initialised at 1.
                if (!hasSequenceRecord(identity.deviceId)) {
                    return@withLock storageFailure()
                }
                val existing = EnrolledDevice(
                    deviceId = identity.deviceId,
                    deviceName = identity.pendingName ?: cleanedName,
                    enrolledAt = parseInstantOrNull(identity.enrolledAt) ?: Instant.EPOCH,
                )
                mutableEnrollment.value = DeviceEnrollmentState.Enrolled(existing)
                return@withLock DeviceResult.Success(existing)
            }
            if (identity != null && !identity.pending && identity.deviceId == null) {
                mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
            }

            val publicKey = try {
                if (keyStore.hasKey()) keyStore.getPublicKey() else keyStore.getOrCreateKey()
            } catch (exception: DeviceKeyException) {
                mutableEnrollment.value = when (exception.failure) {
                    DeviceKeyFailure.INVALIDATED -> DeviceEnrollmentState.KeyInvalidated
                    else -> DeviceEnrollmentState.Failed(
                        DeviceFailure(DeviceFailureKind.KEY_INVALIDATED),
                    )
                }
                return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
            }

            if (!selfTest(publicKey)) {
                mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
            }

            identity = (identity ?: StoredDeviceIdentity(ownerHash = ownerHash)).copy(
                ownerHash = ownerHash,
                pending = true,
                pendingName = cleanedName,
            )
            try {
                identityStore.write(identity)
            } catch (exception: DeviceIdentityStorageException) {
                return@withLock storageFailure()
            }

            mutableEnrollment.value = DeviceEnrollmentState.Enrolling
            val result = sessions.authorized { token ->
                api.register(
                    accessToken = token,
                    request = DeviceRegisterRequest(
                        deviceName = cleanedName,
                        platform = platform,
                        osVersion = osVersion,
                        appVersion = appVersion,
                        enrollmentMode = "consumer",
                        algorithm = DeviceSignature.ALGORITHM,
                        publicKey = publicKey.base64,
                    ),
                )
            }

            when (result) {
                is ApiResult.Success -> {
                    val response = result.value
                    val enrolledAt = parseInstantOrNull(response.enrolledAt)
                    if (enrolledAt == null) {
                        mutableEnrollment.value = DeviceEnrollmentState.Uncertain
                        return@withLock failure(DeviceFailureKind.UNCERTAIN)
                    }
                    val completed = identity.copy(
                        deviceId = response.deviceId,
                        keyId = response.keyId,
                        enrolledAt = response.enrolledAt,
                        status = StoredDeviceStatus.ACTIVE,
                        pending = false,
                        pendingName = cleanedName,
                    )
                    // Establish the sequence record before committing the active
                    // identity. If this fails, the existing pending identity stays
                    // in place and retry cannot expose a partially initialized
                    // device as enrolled.
                    if (!initializeSequence(response.deviceId)) {
                        return@withLock storageFailure()
                    }
                    try {
                        identityStore.write(completed)
                    } catch (exception: DeviceIdentityStorageException) {
                        // The server registration succeeded, but this process cannot
                        // persist the completed identity. Do not claim success.
                        return@withLock storageFailure()
                    }
                    val device = EnrolledDevice(
                        deviceId = response.deviceId,
                        deviceName = cleanedName,
                        enrolledAt = enrolledAt,
                    )
                    mutableEnrollment.value = DeviceEnrollmentState.Enrolled(device)
                    DeviceResult.Success(device)
                }
                is ApiResult.Failure -> enrollmentFailure(result)
            }
        }
        }

    override suspend fun retryEnrollment(): DeviceResult<EnrolledDevice> {
        val pendingName = try {
            withContext(persistenceDispatcher) {
                identityStore.read()?.pendingName
            }
        } catch (exception: DeviceIdentityStorageException) {
            return storageFailure()
        } ?: return failure(DeviceFailureKind.VALIDATION)
        // Re-registering the same persisted Keystore key is the reconciliation
        // step. It never creates a second identity.
        return enroll(pendingName)
    }

    override suspend fun reenroll(): DeviceResult<Unit> = withContext(persistenceDispatcher) {
        mutex.withLock {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return@withLock storageFailure()
        }

        val deviceId = identity?.deviceId
        if (deviceId != null && identity.status != StoredDeviceStatus.REVOKED) {
            val revoked = sessions.authorized { token -> api.revoke(token, deviceId) }
            if (revoked is ApiResult.Failure &&
                !(revoked.code == 404 && revoked.errorCode == "device_not_found")
            ) {
                return@withLock failure(DeviceFailureKind.SERVER)
            }
        }

        try {
            if (keyStore.hasKey()) keyStore.deleteKey()
            identityStore.clear()
        } catch (exception: DeviceKeyException) {
            mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
            return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
        } catch (exception: DeviceIdentityStorageException) {
            return@withLock storageFailure()
        }

        mutableEnrollment.value = DeviceEnrollmentState.NotEnrolled
        DeviceResult.Success(Unit)
        }
    }

    override suspend fun markServerRevoked(deviceId: String) = withContext(persistenceDispatcher) {
        mutex.withLock {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return@withLock
        }
        if (identity == null || identity.deviceId != deviceId) return@withLock
        try {
            identityStore.write(identity.copy(status = StoredDeviceStatus.REVOKED))
        } catch (exception: DeviceIdentityStorageException) {
            return@withLock
        }
        mutableEnrollment.value = DeviceEnrollmentState.Revoked(deviceId)
        }
    }

    override suspend fun forgetLocalIdentity(): DeviceResult<Unit> =
        withContext(persistenceDispatcher) {
            mutex.withLock {
                try {
                    if (keyStore.hasKey()) keyStore.deleteKey()
                    identityStore.clear()
                } catch (exception: DeviceKeyException) {
                    mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
                    return@withLock failure(DeviceFailureKind.KEY_INVALIDATED)
                } catch (exception: DeviceIdentityStorageException) {
                    return@withLock storageFailure()
                }
                mutableEnrollment.value = DeviceEnrollmentState.NotEnrolled
                DeviceResult.Success(Unit)
            }
        }

    override suspend fun markKeyInvalidated() = mutex.withLock {
        mutableEnrollment.value = DeviceEnrollmentState.KeyInvalidated
    }

    override suspend fun listDevices(): DeviceResult<List<Device>> =
        withContext(persistenceDispatcher) {
        val result = sessions.authorized { token -> api.list(token) }
        return@withContext when (result) {
            is ApiResult.Success -> {
                val model = try {
                    result.value.devices.map(::toModel)
                } catch (exception: Exception) {
                    return@withContext failure(DeviceFailureKind.INVALID_RESPONSE)
                }
                reconcileCurrentDevice(model)
                DeviceResult.Success(model)
            }
            is ApiResult.Failure -> listFailure(result)
        }
        }

    override suspend fun deviceDetail(deviceId: String): DeviceResult<Device> =
        withContext(persistenceDispatcher) {
        val result = sessions.authorized { token -> api.detail(token, deviceId) }
        return@withContext when (result) {
            is ApiResult.Success -> {
                val model = try {
                    toModel(result.value)
                } catch (exception: Exception) {
                    return@withContext failure(DeviceFailureKind.INVALID_RESPONSE)
                }
                // Detail for another device must not make the local identity look
                // missing; only the current device's detail updates enrollment.
                if (currentDeviceId == null || model.id == currentDeviceId) {
                    reconcileCurrentDevice(listOf(model))
                }
                DeviceResult.Success(model)
            }
            is ApiResult.Failure -> listFailure(result)
        }
        }

    override suspend fun revokeDevice(deviceId: String): DeviceResult<Unit> =
        withContext(persistenceDispatcher) {
        val result = sessions.authorized { token -> api.revoke(token, deviceId) }
        return@withContext when (result) {
            is ApiResult.Success -> {
                val current = try {
                    identityStore.read()
                } catch (exception: DeviceIdentityStorageException) {
                    null
                }
                if (current?.deviceId == deviceId) {
                    try {
                        identityStore.write(
                            current.copy(status = StoredDeviceStatus.REVOKED),
                        )
                    } catch (exception: DeviceIdentityStorageException) {
                        return@withContext storageFailure()
                    }
                    mutableEnrollment.value = DeviceEnrollmentState.Revoked(deviceId)
                }
                DeviceResult.Success(Unit)
            }
            is ApiResult.Failure -> listFailure(result)
        }
        }

    private fun reconcileCurrentDevice(devices: List<Device>) {
        val identity = try {
            identityStore.read()
        } catch (exception: DeviceIdentityStorageException) {
            return
        } ?: return
        if (identity.deviceId == null || identity.pending) return
        val current = devices.firstOrNull { it.id == identity.deviceId } ?: run {
            mutableEnrollment.value = DeviceEnrollmentState.Failed(
                DeviceFailure(DeviceFailureKind.NOT_FOUND),
            )
            return
        }
        if (current.status == DeviceStatus.REVOKED) {
            try {
                identityStore.write(identity.copy(status = StoredDeviceStatus.REVOKED))
            } catch (exception: DeviceIdentityStorageException) {
                return
            }
            mutableEnrollment.value = DeviceEnrollmentState.Revoked(identity.deviceId.orEmpty())
        } else if (identity.status == StoredDeviceStatus.ACTIVE) {
            mutableEnrollment.value = DeviceEnrollmentState.Enrolled(
                EnrolledDevice(
                    deviceId = identity.deviceId.orEmpty(),
                    deviceName = identity.pendingName ?: current.name,
                    enrolledAt = parseInstantOrNull(identity.enrolledAt) ?: current.enrolledAt,
                ),
            )
        }
    }

    private fun enrollmentFailure(result: ApiResult.Failure): DeviceResult<EnrolledDevice> {
        val failure = when {
            result.errorCode == "key_already_registered" ->
                DeviceFailure(DeviceFailureKind.KEY_CONFLICT)
            result.errorCode == "device_limit_reached" ->
                DeviceFailure(DeviceFailureKind.DEVICE_LIMIT)
            result.errorCode == "account_disabled" ->
                DeviceFailure(DeviceFailureKind.ACCOUNT_DISABLED)
            result.code == 401 ->
                DeviceFailure(DeviceFailureKind.AUTHENTICATION)
            result.code == 422 && result.errorCode in setOf(
                "invalid_public_key",
                "unsupported_algorithm",
            ) -> DeviceFailure(DeviceFailureKind.KEY_INVALIDATED)
            result.code == 422 -> DeviceFailure(DeviceFailureKind.VALIDATION)
            result.code == 429 -> DeviceFailure(
                DeviceFailureKind.RATE_LIMITED,
                result.retryAfterSeconds,
            )
            result.code == 0 && result.errorCode == "backend_not_configured" ->
                DeviceFailure(DeviceFailureKind.CONFIGURATION)
            result.code == 0 && result.errorCode == "insecure_transport" ->
                DeviceFailure(DeviceFailureKind.CONFIGURATION)
            result.code == 0 -> DeviceFailure(DeviceFailureKind.UNCERTAIN)
            result.code >= 500 -> DeviceFailure(DeviceFailureKind.UNCERTAIN)
            else -> DeviceFailure(DeviceFailureKind.SERVER)
        }
        mutableEnrollment.value = when (failure.kind) {
            DeviceFailureKind.KEY_INVALIDATED -> DeviceEnrollmentState.KeyInvalidated
            DeviceFailureKind.UNCERTAIN -> DeviceEnrollmentState.Uncertain
            else -> DeviceEnrollmentState.Failed(failure)
        }
        return DeviceResult.Failure(failure)
    }

    private fun listFailure(result: ApiResult.Failure): DeviceResult<Nothing> {
        val failure = when {
            result.code == 401 -> DeviceFailure(DeviceFailureKind.AUTHENTICATION)
            result.code == 403 && result.errorCode == "account_disabled" ->
                DeviceFailure(DeviceFailureKind.ACCOUNT_DISABLED)
            result.code == 404 -> DeviceFailure(DeviceFailureKind.NOT_FOUND)
            result.code == 429 -> DeviceFailure(
                DeviceFailureKind.RATE_LIMITED,
                result.retryAfterSeconds,
            )
            result.code == 0 && result.errorCode == "network_error" ->
                DeviceFailure(DeviceFailureKind.NETWORK)
            result.code == 0 && (
                result.errorCode == "backend_not_configured" ||
                    result.errorCode == "insecure_transport"
                ) -> DeviceFailure(DeviceFailureKind.CONFIGURATION)
            result.code == 0 && result.errorCode == "invalid_response" ->
                DeviceFailure(DeviceFailureKind.INVALID_RESPONSE)
            result.code >= 500 -> DeviceFailure(DeviceFailureKind.SERVER)
            else -> DeviceFailure(DeviceFailureKind.SERVER)
        }
        return DeviceResult.Failure(failure)
    }

    private fun toModel(response: DeviceSummaryResponse): Device {
        return Device(
            id = response.deviceId,
            name = response.deviceName,
            platform = response.platform.replaceFirstChar { it.uppercase() },
            osVersion = response.osVersion ?: "Unknown",
            appVersion = response.appVersion ?: "Unknown",
            status = if (response.status == "revoked") DeviceStatus.REVOKED else DeviceStatus.ACTIVE,
            lastReportedState = ProtectionState.fromWire(response.protectionState)
                ?: ProtectionState.UNVERIFIED,
            lastHeartbeatAt = parseInstantOrNull(response.lastHeartbeatAt),
            policyVersion = null,
            enrolledAt = parseInstant(response.enrolledAt),
            revokedAt = parseInstantOrNull(response.revokedAt),
            isCurrent = response.deviceId == currentDeviceId,
        )
    }

    private fun toModel(response: DeviceDetailResponse): Device =
        toModel(response.summary).copy(policyVersion = response.policyVersion)

    private fun selfTest(publicKey: DevicePublicKey): Boolean {
        return try {
            val canonical = DeviceSignature.canonicalHeartbeat(
                deviceId = "00000000-0000-4000-8000-000000000001",
                keyId = "00000000-0000-4000-8000-000000000002",
                sequence = 1,
                timestamp = "2026-01-01T00:00:00Z",
                protectionState = "unverified",
                vpnState = "disconnected",
                networkState = "offline",
                policyVersion = 0,
            )
            val signature = keyStore.sign(canonical)
            signature.size in 70..72 &&
                DeviceSignature.verify(publicKey.spkiDer, canonical, signature)
        } catch (exception: DeviceKeyException) {
            false
        } catch (exception: Exception) {
            false
        }
    }

    /** Returns true only when the sequence record is initialized for this device. */
    private fun initializeSequence(deviceId: String): Boolean {
        val store = sequenceStore ?: return true
        return try {
            store.initialize(deviceId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            false
        }
    }

    private fun hasSequenceRecord(deviceId: String): Boolean {
        val store = sequenceStore ?: return true
        return try {
            store.readCheckIn(deviceId) != null
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            false
        }
    }

    private fun signedInEmail(): String? =
        (sessions.state.value as? AuthSessionState.SignedIn)?.email

    private fun parseInstant(value: String): Instant {
        return try {
            OffsetDateTime.parse(value).toInstant()
        } catch (exception: Exception) {
            Instant.parse(value)
        }
    }

    private fun parseInstantOrNull(value: String?): Instant? {
        if (value == null) return null
        return try {
            OffsetDateTime.parse(value).toInstant()
        } catch (exception: Exception) {
            try {
                Instant.parse(value)
            } catch (exception: Exception) {
                null
            }
        }
    }

    private fun failure(kind: DeviceFailureKind): DeviceResult.Failure =
        DeviceResult.Failure(DeviceFailure(kind))

    private fun storageFailure(): DeviceResult.Failure {
        mutableEnrollment.value = DeviceEnrollmentState.Failed(
            DeviceFailure(DeviceFailureKind.STORAGE),
        )
        return DeviceResult.Failure(DeviceFailure(DeviceFailureKind.STORAGE))
    }
}
