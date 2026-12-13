package com.guardrail.core.policy

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * A policy artifact or keyring failed a check. [reason] is a short, log-safe
 * code that never carries artifact contents (no domains, no rule text). The
 * codes match the backend reference verifier so the golden corpus pins both.
 */
class PolicyRejected(val reason: String) : Exception(reason)

internal fun ensure(condition: Boolean, reason: String) {
    if (!condition) throw PolicyRejected(reason)
}

/** Constants from M5.1-artifact-parser-security.md; mirrored in backend `format.py`. */
object PolicyFormat {
    val MAGIC = "GRDPOL1\u0000".toByteArray(Charsets.US_ASCII)
    val SIGNING_CONTEXT = "GRDPOL1-MANIFEST\u0000".toByteArray(Charsets.US_ASCII)
    const val MEDIA_TYPE = "application/vnd.guardrail.dns-policy+zip"
    const val SIGNATURE_ALGORITHM = "ECDSA_P256_SHA256_DER"
    const val SCHEMA_VERSION = 1L
    const val CHANNEL = "stable"

    const val MAX_MANIFEST_BYTES = 262_144
    const val MAX_CONTAINER_BYTES = 64 * 1024 * 1024
    const val MAX_PAYLOAD_BYTES = MAX_CONTAINER_BYTES - 8 - 4
    const val MAX_ZIP_ENTRIES = 16
    const val MAX_CENTRAL_DIRECTORY_BYTES = 65_536
    const val MAX_SHARD_BYTES = 32 * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
    const val MAX_COMPRESSION_RATIO = 100L
    const val MAX_TOTAL_RULES = 1_000_000
    const val MAX_LINE_BYTES = 254
    const val MAX_LIFETIME_SECONDS = 14L * 24 * 3600
    const val MAX_SIGNATURE_BYTES = 128
    const val MAX_POLICY_VERSION = StrictJson.MAX_SAFE_INTEGER
    const val FUTURE_SKEW_SECONDS = 24L * 3600

    /** Fixed report order (M5.1-PREC-05); also the only accepted category ids. */
    val CATEGORY_ORDER = listOf(
        "malware_phishing",
        "adult_content",
        "adult_ads",
        "ads_trackers",
        "known_proxies",
    )

    private val KEY_ID = Regex("^[a-z0-9._-]{1,64}$")
    private val SHARD_PATH = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
    private val TIMESTAMP = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$")
    private val TIMESTAMP_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withResolverStyle(ResolverStyle.STRICT)

    fun isKeyId(value: String) = KEY_ID.matches(value)
    fun isShardPath(value: String) = SHARD_PATH.matches(value) && value != "." && value != ".."
    fun isSha256Hex(value: String) = SHA256_HEX.matches(value)

    /** Strict `YYYY-MM-DDTHH:MM:SSZ` to epoch seconds, or null. */
    fun parseTimestamp(value: String): Long? {
        if (!TIMESTAMP.matches(value)) return null
        return try {
            LocalDateTime.parse(value, TIMESTAMP_FORMAT).toEpochSecond(ZoneOffset.UTC)
        } catch (_: Exception) {
            null
        }
    }

    fun formatTimestamp(epochSeconds: Long): String =
        LocalDateTime.ofEpochSecond(epochSeconds, 0, ZoneOffset.UTC).format(TIMESTAMP_FORMAT)
}
