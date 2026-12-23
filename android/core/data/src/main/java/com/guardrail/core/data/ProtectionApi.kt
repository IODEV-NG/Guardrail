package com.guardrail.core.data

import com.guardrail.core.model.ProtectionState
import java.util.UUID

data class HeartbeatResponse(
    val deviceId: String,
    val protectionState: ProtectionState,
    val policyVersion: Int,
    val sequence: Long,
    val lastHeartbeatAt: String,
    val duplicate: Boolean,
)

/** Result of `GET /protection/policy`. */
sealed interface PolicyFetch {
    /** A full policy document. [body] is the raw JSON, parsed by the caller's strict parser. */
    class Document(val body: ByteArray, val etag: String?) : PolicyFetch

    /** 304: the document behind the sent validator has not changed. */
    data object NotModified : PolicyFetch
}

interface ProtectionApi {
    suspend fun heartbeat(
        accessToken: String,
        heartbeat: SignedHeartbeat,
    ): ApiResult<HeartbeatResponse>

    suspend fun status(
        accessToken: String,
        deviceId: String,
    ): ApiResult<ProtectionStatusResponse>

    /**
     * Fetches this device's current policy document. [etag] is sent as
     * `If-None-Match` so an unchanged policy costs a 304 and no body.
     */
    suspend fun policy(
        accessToken: String,
        deviceId: String,
        etag: String?,
    ): ApiResult<PolicyFetch> =
        ApiResult.Failure(0, "Policy fetch is not supported.", "not_supported")
}

/**
 * Authenticated implementation of the two verified protection read/write routes.
 * Response parsing is strict: unknown fields or enum values fail closed.
 */
class HttpProtectionApi(
    baseUrl: String,
    allowCleartext: Boolean = false,
    connectTimeoutMillis: Int = 10_000,
    readTimeoutMillis: Int = 15_000,
) : ProtectionApi {

    private val client = HttpApiClient(
        baseUrl = baseUrl,
        allowCleartext = allowCleartext,
        connectTimeoutMillis = connectTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
    )

    override suspend fun heartbeat(
        accessToken: String,
        heartbeat: SignedHeartbeat,
    ): ApiResult<HeartbeatResponse> {
        val payload = heartbeat.payload
        val body = buildString {
            append('{')
            append("\"device_id\":").append(Json.encodeString(payload.deviceId)).append(',')
            append("\"key_id\":").append(Json.encodeString(payload.keyId)).append(',')
            append("\"sequence\":").append(payload.sequence).append(',')
            append("\"timestamp\":").append(Json.encodeString(payload.timestamp)).append(',')
            append("\"protection_state\":")
                .append(Json.encodeString(payload.protectionState.wireToken)).append(',')
            append("\"vpn_state\":").append(Json.encodeString(payload.vpnState.wireToken)).append(',')
            append("\"network_state\":")
                .append(Json.encodeString(payload.networkState.wireToken)).append(',')
            append("\"policy_version\":").append(payload.policyVersion).append(',')
            append("\"signature\":").append(Json.encodeString(heartbeat.signature))
            append('}')
        }
        return client.request(
            method = "POST",
            path = "/api/v1/protection/heartbeat",
            body = body,
            bearerToken = accessToken,
            expectedStatuses = setOf(200),
            parse = ::parseHeartbeatResponse,
        )
    }

    override suspend fun status(
        accessToken: String,
        deviceId: String,
    ): ApiResult<ProtectionStatusResponse> {
        val canonical = canonicalUuid(deviceId)
            ?: return ApiResult.Failure(0, "Invalid device id.", "invalid_response")
        return client.request(
            method = "GET",
            path = "/api/v1/protection/status?device_id=$canonical",
            bearerToken = accessToken,
            expectedStatuses = setOf(200),
            parse = ::parseStatusResponse,
        )
    }

    override suspend fun policy(
        accessToken: String,
        deviceId: String,
        etag: String?,
    ): ApiResult<PolicyFetch> {
        val canonical = canonicalUuid(deviceId)
            ?: return ApiResult.Failure(0, "Invalid device id.", "invalid_response")
        return when (
            val result = client.getBytes(
                path = "/api/v1/protection/policy?device_id=$canonical",
                bearerToken = accessToken,
                ifNoneMatch = etag,
                // A 304 is only possible when a validator was sent.
                expectedStatuses = if (etag != null) setOf(200, 304) else setOf(200),
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> if (result.value.status == 304) {
                ApiResult.Success(PolicyFetch.NotModified)
            } else {
                ApiResult.Success(PolicyFetch.Document(result.value.body, result.value.etag))
            }
        }
    }

    private fun parseHeartbeatResponse(json: JsonValue): HeartbeatResponse {
        val root = json.asObject()
        if (root.entries.keys != HEARTBEAT_RESPONSE_KEYS) {
            throw JsonParseException("Unexpected heartbeat response fields")
        }
        val state = parseState(root.string("protection_state"))
        val sequence = root.positiveLong("sequence")
        val policy = root.integer("policy_version", max = Int.MAX_VALUE.toLong())
        return HeartbeatResponse(
            deviceId = root.uuid("device_id"),
            protectionState = state,
            policyVersion = policy,
            sequence = sequence,
            lastHeartbeatAt = root.string("last_heartbeat_at").bounded(64),
            duplicate = root.boolean("duplicate"),
        )
    }

    private fun parseStatusResponse(json: JsonValue): ProtectionStatusResponse {
        val root = json.asObject()
        if (root.entries.keys != STATUS_RESPONSE_KEYS) {
            throw JsonParseException("Unexpected status response fields")
        }
        return ProtectionStatusResponse(
            deviceId = root.uuid("device_id"),
            protectionState = parseState(root.string("protection_state")).name,
            lastHeartbeatAt = root.stringOrNull("last_heartbeat_at")?.bounded(64),
            heartbeatAgeSeconds = root.longOrNull("heartbeat_age_seconds")?.takeIf { it >= 0 },
            policyVersion = root.integer("policy_version", max = Int.MAX_VALUE.toLong()),
            policyVersionLatest = root.longOrNull("policy_version_latest")
                ?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
                ?.toInt(),
            evaluatedAt = root.string("evaluated_at").bounded(64),
        )
    }

    private fun parseState(value: String): ProtectionState {
        if (value != value.uppercase()) throw JsonParseException("Invalid protection_state")
        return ProtectionState.entries.firstOrNull { it.name == value }
            ?: throw JsonParseException("Unknown protection_state")
    }

    private fun canonicalUuid(value: String): String? = try {
        UUID.fromString(value).toString()
    } catch (exception: IllegalArgumentException) {
        null
    }

    private fun JsonValue.asObject(): JsonValue.ObjectValue =
        this as? JsonValue.ObjectValue ?: throw JsonParseException("response must be an object")

    private fun JsonValue.ObjectValue.string(key: String): String =
        stringOrNull(key) ?: throw JsonParseException("Missing string: $key")

    private fun JsonValue.ObjectValue.stringOrNull(key: String): String? =
        (entries[key] as? JsonValue.StringValue)?.value

    private fun JsonValue.ObjectValue.boolean(key: String): Boolean =
        (entries[key] as? JsonValue.BooleanValue)?.value
            ?: throw JsonParseException("Missing boolean: $key")

    private fun JsonValue.ObjectValue.integer(key: String, max: Long): Int {
        val value = (entries[key] as? JsonValue.NumberValue)?.value
            ?: throw JsonParseException("Missing number: $key")
        if (value < 0 || value > max) throw JsonParseException("Out-of-range number: $key")
        return value.toInt()
    }

    private fun JsonValue.ObjectValue.positiveLong(key: String): Long {
        val value = (entries[key] as? JsonValue.NumberValue)?.value
            ?: throw JsonParseException("Missing number: $key")
        if (value <= 0) throw JsonParseException("Out-of-range number: $key")
        return value
    }

    private fun JsonValue.ObjectValue.longOrNull(key: String): Long? =
        (entries[key] as? JsonValue.NumberValue)?.value

    private fun JsonValue.ObjectValue.uuid(key: String): String {
        val value = string(key)
        return canonicalUuid(value) ?: throw JsonParseException("Invalid UUID: $key")
    }

    private fun String.bounded(max: Int): String {
        if (isBlank() || length > max) throw JsonParseException("Invalid text field")
        return this
    }

    private companion object {
        val HEARTBEAT_RESPONSE_KEYS = setOf(
            "device_id",
            "protection_state",
            "policy_version",
            "sequence",
            "last_heartbeat_at",
            "duplicate",
        )
        val STATUS_RESPONSE_KEYS = setOf(
            "device_id",
            "protection_state",
            "last_heartbeat_at",
            "heartbeat_age_seconds",
            "policy_version",
            "policy_version_latest",
            "evaluated_at",
        )
    }
}
