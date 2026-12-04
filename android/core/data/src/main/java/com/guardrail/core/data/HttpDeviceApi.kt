package com.guardrail.core.data

import java.util.UUID

/**
 * HTTP implementation of the implemented device routes.
 *
 * Registration and management are bearer-authenticated account operations. The
 * backend does not verify a device signature on these routes; possession is
 * proven only on signed heartbeat/event routes (not part of M3).
 */
class HttpDeviceApi(
    baseUrl: String,
    allowCleartext: Boolean = false,
    connectTimeoutMillis: Int = 10_000,
    readTimeoutMillis: Int = 15_000,
) : DeviceApi {

    private val client = HttpApiClient(
        baseUrl = baseUrl,
        allowCleartext = allowCleartext,
        connectTimeoutMillis = connectTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
    )

    override suspend fun register(
        accessToken: String,
        request: DeviceRegisterRequest,
    ): ApiResult<EnrollmentResponse> = client.request(
        method = "POST",
        path = "/api/v1/devices/register",
        body = buildString {
            append('{')
            append("\"device_name\":").append(Json.encodeString(request.deviceName)).append(',')
            append("\"platform\":").append(Json.encodeString(request.platform)).append(',')
            append("\"os_version\":").append(request.osVersion?.let(Json::encodeString) ?: "null").append(',')
            append("\"app_version\":").append(request.appVersion?.let(Json::encodeString) ?: "null").append(',')
            append("\"enrollment_mode\":").append(Json.encodeString(request.enrollmentMode)).append(',')
            append("\"algorithm\":").append(Json.encodeString(request.algorithm)).append(',')
            append("\"public_key\":").append(Json.encodeString(request.publicKey))
            append('}')
        },
        bearerToken = accessToken,
        expectedStatuses = setOf(200, 201),
    ) { json ->
        val root = json.asObject("response")
        val algorithm = root.string("algorithm")
        if (algorithm != "ES256-DER") throw JsonParseException("Unexpected device algorithm")
        if (root.string("status") != "active") throw JsonParseException("Unexpected device status")
        EnrollmentResponse(
            deviceId = root.uuid("device_id"),
            keyId = root.uuid("key_id"),
            algorithm = algorithm,
            status = "active",
            protectionState = root.string("protection_state").bounded("protection_state", 32),
            enrolledAt = root.string("enrolled_at").bounded("enrolled_at", 64),
        )
    }

    override suspend fun list(accessToken: String): ApiResult<DeviceListResponse> =
        client.request(
            method = "GET",
            path = "/api/v1/devices",
            bearerToken = accessToken,
            expectedStatuses = setOf(200),
        ) { json ->
            val root = json.asObject("response")
            val items = (root.entries["devices"] as? JsonValue.ArrayValue)
                ?: throw JsonParseException("devices must be an array")
            if (items.items.size > MAX_DEVICES) {
                throw JsonParseException("Too many devices")
            }
            DeviceListResponse(items.items.map { parseSummary(it.asObject("device")) })
        }

    override suspend fun detail(
        accessToken: String,
        deviceId: String,
    ): ApiResult<DeviceDetailResponse> {
        val pathId = safeUuidOrNull(deviceId) ?: return invalidDeviceId()
        return client.request(
            method = "GET",
            path = "/api/v1/devices/$pathId",
            bearerToken = accessToken,
            expectedStatuses = setOf(200),
        ) { json ->
            val root = json.asObject("response")
            DeviceDetailResponse(
                summary = parseSummary(root),
                keyId = root.stringOrNull("key_id")?.let(::safeUuid),
                algorithm = root.stringOrNull("algorithm"),
                policyVersion = root.integer("policy_version", max = Int.MAX_VALUE.toLong()),
            )
        }
    }

    override suspend fun revoke(
        accessToken: String,
        deviceId: String,
    ): ApiResult<Unit> {
        val pathId = safeUuidOrNull(deviceId) ?: return invalidDeviceId()
        return client.request(
            method = "DELETE",
            path = "/api/v1/devices/$pathId",
            bearerToken = accessToken,
            expectedStatuses = setOf(204),
        ) { Unit }
    }

    private fun invalidDeviceId(): ApiResult.Failure =
        ApiResult.Failure(0, "Invalid device id.", "invalid_response")

    private fun parseSummary(root: JsonValue.ObjectValue): DeviceSummaryResponse {
        val status = root.string("status")
        if (status != "active" && status != "revoked") {
            throw JsonParseException("Unexpected device status")
        }
        return DeviceSummaryResponse(
            deviceId = root.uuid("device_id"),
            deviceName = root.string("device_name").bounded("device_name", 100),
            platform = root.string("platform").bounded("platform", 16),
            osVersion = root.stringOrNull("os_version")?.bounded("os_version", 50),
            appVersion = root.stringOrNull("app_version")?.bounded("app_version", 50),
            enrollmentMode = root.stringOrNull("enrollment_mode")?.bounded("enrollment_mode", 32),
            status = status,
            protectionState = root.string("protection_state").bounded("protection_state", 32),
            lastHeartbeatAt = root.stringOrNull("last_heartbeat_at")?.bounded("last_heartbeat_at", 64),
            enrolledAt = root.string("enrolled_at").bounded("enrolled_at", 64),
            revokedAt = root.stringOrNull("revoked_at")?.bounded("revoked_at", 64),
        )
    }

    private fun JsonValue.asObject(context: String): JsonValue.ObjectValue =
        this as? JsonValue.ObjectValue ?: throw JsonParseException("$context must be an object")

    private fun JsonValue.ObjectValue.string(key: String): String =
        stringOrNull(key) ?: throw JsonParseException("Missing string: $key")

    private fun JsonValue.ObjectValue.stringOrNull(key: String): String? =
        (entries[key] as? JsonValue.StringValue)?.value

    private fun JsonValue.ObjectValue.integer(key: String, max: Long): Int {
        val value = (entries[key] as? JsonValue.NumberValue)?.value
            ?: throw JsonParseException("Missing number: $key")
        if (value < 0 || value > max) throw JsonParseException("Out-of-range number: $key")
        return value.toInt()
    }

    private fun JsonValue.ObjectValue.uuid(key: String): String = safeUuid(string(key))

    private fun String.bounded(field: String, max: Int): String {
        if (isBlank() || length > max) throw JsonParseException("Invalid $field")
        return this
    }

    private fun safeUuid(value: String): String =
        safeUuidOrNull(value) ?: throw JsonParseException("Invalid UUID")

    private fun safeUuidOrNull(value: String): String? = try {
        UUID.fromString(value).toString()
    } catch (exception: IllegalArgumentException) {
        null
    }

    private companion object {
        const val MAX_DEVICES = 100
    }
}
