package com.guardrail.core.policy

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

sealed interface FetchResult {
    class Success(val bytes: ByteArray) : FetchResult

    /** 404/410: the artifact is gone; keep the last known good (DT-14). */
    data object Gone : FetchResult

    /** 429/503 or a network error: retry later with backoff; no blocking change (DT-15). */
    data object RetryLater : FetchResult

    /** Anything else, including redirects and oversize bodies (DT-16, DT-19). */
    class Refused(val reason: String) : FetchResult
}

fun interface ArtifactFetcher {
    fun fetch(descriptor: PolicyDescriptor, maxBytes: Int): FetchResult
}

/**
 * Anonymous HTTPS download of an immutable artifact URL (DT-16..DT-18). No
 * redirects are followed, no cookies, credentials or device identifiers are
 * sent, caching is off, and the body is cut off one byte past [maxBytes].
 *
 * The app must not install a process-wide `CookieHandler`; this fetcher sets no
 * cookies itself and would otherwise inherit one.
 */
class HttpsArtifactFetcher(
    private val allowedHosts: Set<String>,
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
) : ArtifactFetcher {
    override fun fetch(descriptor: PolicyDescriptor, maxBytes: Int): FetchResult {
        val host = try {
            PolicyDescriptors.checkUrl(descriptor.url, allowedHosts)
        } catch (e: PolicyRejected) {
            return FetchResult.Refused(e.reason)
        }
        val connection = try {
            URL(descriptor.url).openConnection() as? HttpsURLConnection
        } catch (_: IOException) {
            return FetchResult.RetryLater
        } ?: return FetchResult.Refused("url_scheme")
        return try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.allowUserInteraction = false
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", PolicyFormat.MEDIA_TYPE)
            connection.setRequestProperty("Accept-Encoding", "identity")
            val status = connection.responseCode
            if (connection.url.host.lowercase() != host) return FetchResult.Refused("redirect")
            when (status) {
                HttpURLConnection.HTTP_OK -> Unit
                404, 410 -> return FetchResult.Gone
                429, 503 -> return FetchResult.RetryLater
                in 300..399 -> return FetchResult.Refused("redirect")
                else -> return FetchResult.Refused("http_$status")
            }
            val declared = connection.contentLengthLong
            if (declared > maxBytes) return FetchResult.Refused("too_large")
            connection.inputStream.use { readBounded(it, maxBytes) }
                ?.let { FetchResult.Success(it) }
                ?: FetchResult.Refused("too_large")
        } catch (_: IOException) {
            FetchResult.RetryLater
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
