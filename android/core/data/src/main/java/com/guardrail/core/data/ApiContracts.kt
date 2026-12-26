package com.guardrail.core.data

/**
 * Typed request/response declarations for the verified backend contracts.
 *
 * `POST /auth/register` returns `202 {"status":"accepted"}`; it does not issue
 * tokens. Tokens come only from login and refresh. Keeping these shapes aligned
 * with the backend prevents a client from treating registration as a session.
 *
 * Timestamps stay strings here so the transport can preserve the exact wire
 * representation required by the signed heartbeat contract.
 */
data class RegisterRequest(
    val email: String,
    val password: String,
)

data class RegisterResponse(
    val status: String,
)

data class LoginRequest(
    val email: String,
    val password: String,
)

data class TokenPairResponse(
    val accessToken: String,
    val tokenType: String,
    val expiresIn: Long,
    val refreshToken: String,
)

data class ProtectionStatusResponse(
    val deviceId: String,
    val protectionState: String,
    val lastHeartbeatAt: String?,
    val heartbeatAgeSeconds: Long?,
    val policyVersion: Int,
    val policyVersionLatest: Int?,
    val evaluatedAt: String,
)

data class PolicyResponse(
    val adultContent: String,
    val adultAds: String,
    val safeSearch: Boolean,
    val youtubeRestrictedMode: Boolean,
    val knownProxies: Boolean,
    val policyVersion: Int,
    val updatedAt: String,
)

data class DeviceSummaryResponse(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val osVersion: String?,
    val appVersion: String?,
    val enrollmentMode: String?,
    val status: String,
    val protectionState: String,
    val lastHeartbeatAt: String?,
    val enrolledAt: String,
    val revokedAt: String?,
)

data class DeviceDetailResponse(
    val summary: DeviceSummaryResponse,
    val keyId: String?,
    val algorithm: String?,
    val policyVersion: Int,
)

data class DeviceRegisterRequest(
    val deviceName: String,
    val platform: String,
    val osVersion: String?,
    val appVersion: String?,
    val enrollmentMode: String,
    val algorithm: String,
    val publicKey: String,
)

data class EnrollmentResponse(
    val deviceId: String,
    val keyId: String,
    val algorithm: String,
    val status: String,
    val protectionState: String,
    val enrolledAt: String,
)

data class DeviceListResponse(
    val devices: List<DeviceSummaryResponse>,
)

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    /**
     * [code] is the HTTP status category. [errorCode] is the stable backend
     * machine code when an error envelope was present. [message] must be safe
     * and never contain a server response body or credential.
     */
    data class Failure(
        val code: Int,
        val message: String,
        val errorCode: String? = null,
        val retryAfterSeconds: Long? = null,
    ) : ApiResult<Nothing>
}

interface AuthApi {
    suspend fun register(request: RegisterRequest): ApiResult<RegisterResponse>
    suspend fun login(request: LoginRequest): ApiResult<TokenPairResponse>
    suspend fun refresh(refreshToken: String): ApiResult<TokenPairResponse>

    /** Returns success only for the contract's confirmed `204 No Content`. */
    suspend fun logout(refreshToken: String): ApiResult<Unit>

    /**
     * `POST /auth/password-reset/request`: always `202`, whether or not the
     * address has an account. Defaults keep older fakes compiling.
     */
    suspend fun requestPasswordReset(email: String): ApiResult<Unit> = unsupported()

    /** `POST /auth/password-reset/confirm`: `204`, or `400 invalid_reset_code`. */
    suspend fun confirmPasswordReset(request: PasswordResetConfirmRequest): ApiResult<Unit> =
        unsupported()

    /** `POST /auth/account/delete`: `204`, or `403 password_incorrect`. */
    suspend fun deleteAccount(accessToken: String, password: String): ApiResult<Unit> =
        unsupported()
}

data class PasswordResetConfirmRequest(
    val email: String,
    val code: String,
    val newPassword: String,
)

private fun unsupported(): ApiResult.Failure = ApiResult.Failure(
    code = 0,
    message = "This build does not support that request.",
    errorCode = "backend_not_configured",
)

interface DeviceApi {
    suspend fun register(
        accessToken: String,
        request: DeviceRegisterRequest,
    ): ApiResult<EnrollmentResponse>

    suspend fun list(accessToken: String): ApiResult<DeviceListResponse>

    suspend fun detail(accessToken: String, deviceId: String): ApiResult<DeviceDetailResponse>

    /** Returns success only for the contract's confirmed `204 No Content`. */
    suspend fun revoke(accessToken: String, deviceId: String): ApiResult<Unit>
}

interface GuardrailApi : AuthApi, DeviceApi {
    suspend fun protectionStatus(deviceId: String): ApiResult<ProtectionStatusResponse>
    suspend fun policy(deviceId: String): ApiResult<PolicyResponse>
}
