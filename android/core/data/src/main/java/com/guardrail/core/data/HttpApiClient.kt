package com.guardrail.core.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded JSON transport shared by auth and device routes.
 *
 * Security properties are deliberately centralised here:
 * - HTTPS is required unless [allowCleartext] is explicitly enabled for a local
 *   debug backend;
 * - redirects are never followed;
 * - response bodies are bounded;
 * - only stable error codes are retained, never server messages or bodies;
 * - no request body, response body, URL query, token, or Authorization header is
 *   logged.
 */
internal class HttpApiClient(
    baseUrl: String,
    private val allowCleartext: Boolean = false,
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 15_000,
) {

    private val base = baseUrl.trim().trimEnd('/')

    suspend fun <T> request(
        method: String,
        path: String,
        body: String? = null,
        bearerToken: String? = null,
        expectedStatuses: Set<Int>,
        parse: (JsonValue) -> T,
    ): ApiResult<T> = withContext(Dispatchers.IO) {
        if (base.isBlank()) {
            return@withContext ApiResult.Failure(
                code = 0,
                message = "The backend is not configured.",
                errorCode = "backend_not_configured",
            )
        }
        if (!base.startsWith("https://") && !(allowCleartext && base.startsWith("http://"))) {
            return@withContext ApiResult.Failure(
                code = 0,
                message = "A secure backend connection is required.",
                errorCode = "insecure_transport",
            )
        }

        val connection: HttpURLConnection
        try {
            connection = URI.create(base + path).toURL().openConnection() as HttpURLConnection
        } catch (exception: Exception) {
            return@withContext networkFailure()
        }

        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            if (bearerToken != null) {
                connection.setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                // Do not use fixed-length streaming mode: in streaming mode the
                // JDK discards a 401 response body, which hides stable error codes.
                connection.outputStream.use { output ->
                    output.write(body.toByteArray(Charsets.UTF_8))
                }
            }

            val status = connection.responseCode
            if (status in expectedStatuses) {
                if (status == 204) {
                    return@withContext ApiResult.Success(parse(JsonValue.NullValue))
                }
                val text = readBounded(connection.inputStream)
                return@withContext try {
                    ApiResult.Success(parse(Json.parse(text)))
                } catch (exception: JsonParseException) {
                    invalidResponse()
                }
            }

            val errorCode = readErrorCode(connection.errorStream)
            val retryAfter = connection.getHeaderField("Retry-After")
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it in 1..86_400 }
            ApiResult.Failure(
                code = status,
                message = "The request was not accepted.",
                errorCode = errorCode,
                retryAfterSeconds = retryAfter,
            )
        } catch (exception: IOException) {
            networkFailure()
        } catch (exception: SecurityException) {
            networkFailure()
        } finally {
            connection.disconnect()
        }
    }

    /**
     * GET whose body is returned as raw bytes, for callers that parse with a
     * stricter parser of their own. Same transport rules as [request]. A 304
     * listed in [expectedStatuses] returns an empty body. The `ETag` response
     * header is returned when it is short and printable; nothing else is kept.
     */
    suspend fun getBytes(
        path: String,
        bearerToken: String,
        ifNoneMatch: String?,
        expectedStatuses: Set<Int>,
    ): ApiResult<RawResponse> = withContext(Dispatchers.IO) {
        if (base.isBlank()) {
            return@withContext ApiResult.Failure(
                code = 0,
                message = "The backend is not configured.",
                errorCode = "backend_not_configured",
            )
        }
        if (!base.startsWith("https://") && !(allowCleartext && base.startsWith("http://"))) {
            return@withContext ApiResult.Failure(
                code = 0,
                message = "A secure backend connection is required.",
                errorCode = "insecure_transport",
            )
        }

        val connection: HttpURLConnection
        try {
            connection = URI.create(base + path).toURL().openConnection() as HttpURLConnection
        } catch (exception: Exception) {
            return@withContext networkFailure()
        }

        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $bearerToken")
            if (ifNoneMatch != null) connection.setRequestProperty("If-None-Match", ifNoneMatch)

            val status = connection.responseCode
            if (status in expectedStatuses) {
                val etag = connection.getHeaderField("ETag")
                    ?.takeIf { tag -> tag.length in 1..MAX_ETAG_LENGTH && tag.all { it.code in 0x20..0x7E } }
                if (status == 304) {
                    return@withContext ApiResult.Success(RawResponse(status, ByteArray(0), etag))
                }
                val body = connection.inputStream.use { readBoundedBytes(it) }
                return@withContext ApiResult.Success(RawResponse(status, body, etag))
            }

            val errorCode = readErrorCode(connection.errorStream)
            val retryAfter = connection.getHeaderField("Retry-After")
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it in 1..86_400 }
            ApiResult.Failure(
                code = status,
                message = "The request was not accepted.",
                errorCode = errorCode,
                retryAfterSeconds = retryAfter,
            )
        } catch (exception: IOException) {
            networkFailure()
        } catch (exception: SecurityException) {
            networkFailure()
        } finally {
            connection.disconnect()
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_RESPONSE_BYTES) throw IOException("Response too large")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun readErrorCode(stream: java.io.InputStream?): String? {
        if (stream == null) return null
        return try {
            val text = readBounded(stream)
            if (text.isBlank()) return null
            val error = Json.parse(text).asObjectOrNull()?.objectOrNull("error") ?: return null
            error.stringOrNull("code")?.takeIf { it.length in 1..80 }
        } catch (exception: Exception) {
            null
        }
    }

    private fun readBounded(stream: java.io.InputStream): String {
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_RESPONSE_BYTES) throw IOException("Response too large")
                output.write(buffer, 0, read)
            }
            return output.toString(Charsets.UTF_8.name())
        }
    }

    private fun networkFailure() = ApiResult.Failure(
        code = 0,
        message = "Could not reach Guardrail.",
        errorCode = "network_error",
    )

    private fun invalidResponse() = ApiResult.Failure(
        code = 0,
        message = "Guardrail returned an invalid response.",
        errorCode = "invalid_response",
    )

    private fun JsonValue.asObjectOrNull(): JsonValue.ObjectValue? = this as? JsonValue.ObjectValue

    private fun JsonValue.ObjectValue.objectOrNull(key: String): JsonValue.ObjectValue? =
        entries[key] as? JsonValue.ObjectValue

    private fun JsonValue.ObjectValue.stringOrNull(key: String): String? =
        (entries[key] as? JsonValue.StringValue)?.value

    private companion object {
        const val MAX_RESPONSE_BYTES = 64 * 1024
        const val MAX_ETAG_LENGTH = 256
    }
}

/** A raw 2xx/304 response: [body] is empty for 304. */
internal class RawResponse(val status: Int, val body: ByteArray, val etag: String?)
