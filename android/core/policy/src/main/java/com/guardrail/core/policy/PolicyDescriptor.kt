package com.guardrail.core.policy

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

/**
 * The `artifact` descriptor in the authenticated policy response (PO-04,
 * M5.1-backend-distribution-contract §2). It is an untrusted hint: every field
 * is checked again against the signed manifest before activation.
 */
data class PolicyDescriptor(
    val url: String,
    val host: String,
    val sha256: String,
    val size: Long,
    val keyId: String,
    val expiresAt: Long,
    val categories: Set<String>,
)

/** The parts of the policy response the artifact path needs. */
data class PolicyTarget(
    val policyVersion: Long,
    val adultContentBlock: Boolean,
    val adultAdsBlock: Boolean,
    /** Null when the response carries no `artifact` (DT-01). */
    val descriptor: PolicyDescriptor?,
)

object PolicyDescriptors {
    const val MAX_URL_LENGTH = 2048
    private val DESCRIPTOR_KEYS = setOf("schema_version", "url", "sha256", "size", "key_id", "expires_at", "categories")

    /**
     * Parses the policy response body. Unknown top-level fields are ignored (the
     * response may grow), but the `artifact` object is strict (DT-25..DT-27).
     */
    fun parseResponse(body: ByteArray, allowedHosts: Set<String>): PolicyTarget {
        val root = try {
            StrictJson.parse(body)
        } catch (e: JsonRejected) {
            throw PolicyRejected("response_${e.reason}")
        }.obj("response_shape")
        val version = root.long("policy_version", 1..PolicyFormat.MAX_POLICY_VERSION, "response_policy_version")
        val adultContent = (root["adult_content"] as? Json.Str)?.value == "block"
        val adultAds = (root["adult_ads"] as? Json.Str)?.value == "block"
        val descriptor = root["artifact"]?.let { parseDescriptor(it, allowedHosts) }
        return PolicyTarget(version, adultContent, adultAds, descriptor)
    }

    fun parseDescriptor(value: Json, allowedHosts: Set<String>): PolicyDescriptor {
        val d = value.obj("descriptor_shape")
        ensure(d.keys == DESCRIPTOR_KEYS, "descriptor_keys")
        ensure((d["schema_version"] as? Json.Num)?.value == 1L, "descriptor_schema_version")
        val url = d.str("url", "descriptor_url", MAX_URL_LENGTH)
        val host = checkUrl(url, allowedHosts)
        val sha = d.str("sha256", "descriptor_sha256", 64)
        ensure(PolicyFormat.isSha256Hex(sha), "descriptor_sha256")
        val size = d.long("size", 1L..PolicyFormat.MAX_PAYLOAD_BYTES, "descriptor_size")
        val keyId = d.str("key_id", "descriptor_key_id", 64)
        ensure(PolicyFormat.isKeyId(keyId), "descriptor_key_id")
        val expires = PolicyFormat.parseTimestamp(d.str("expires_at", "descriptor_expires_at", 20))
            ?: throw PolicyRejected("descriptor_expires_at")
        val list = d.arr("categories", "descriptor_categories")
        ensure(list.size in 1..PolicyFormat.CATEGORY_ORDER.size, "descriptor_categories")
        val categories = LinkedHashSet<String>()
        for (item in list) {
            val id = (item as? Json.Str)?.value
            ensure(id != null && id in PolicyFormat.CATEGORY_ORDER, "descriptor_categories")
            ensure(categories.add(id!!), "descriptor_duplicate_category")
        }
        return PolicyDescriptor(url, host, sha, size, keyId, expires, categories)
    }

    /** HTTPS only, allowlisted host, no userinfo, port, query, fragment or IP literal (DT-16..DT-18). */
    fun checkUrl(url: String, allowedHosts: Set<String>): String {
        ensure(url.length <= MAX_URL_LENGTH && url.all { it.code in 0x21..0x7E }, "url_length")
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            throw PolicyRejected("url_syntax")
        }
        ensure(uri.scheme == "https", "url_scheme")
        ensure(uri.rawUserInfo == null, "url_userinfo")
        ensure(uri.rawQuery == null && uri.rawFragment == null, "url_query")
        ensure(uri.port == -1, "url_port")
        val host = uri.host?.lowercase() ?: throw PolicyRejected("url_host")
        ensure(!isIpLiteral(host), "url_ip_literal")
        ensure(IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES) == host, "url_host")
        ensure(host in allowedHosts, "url_host")
        return host
    }

    private fun isIpLiteral(host: String): Boolean =
        host.startsWith("[") || host.contains(':') ||
            host.split('.').let { parts -> parts.isNotEmpty() && parts.last().all { it.isDigit() } }

    /**
     * Version and set consistency between the response, its descriptor and the
     * signed manifest (§2.3). Any mismatch refuses activation; the LKG stays.
     */
    fun checkAgainstManifest(target: PolicyTarget, policy: VerifiedPolicy) {
        val descriptor = target.descriptor ?: throw PolicyRejected("descriptor_absent")
        ensure(policy.policyVersion == target.policyVersion, "descriptor_version_mismatch")
        ensure(policy.payloadSha256 == descriptor.sha256 && policy.payloadSize == descriptor.size, "descriptor_digest_mismatch")
        ensure(policy.keyId == descriptor.keyId, "descriptor_key_mismatch")
        ensure(policy.expiresAt == descriptor.expiresAt, "descriptor_expiry_mismatch")
        ensure(policy.enabledCategories.toSet() == descriptor.categories, "descriptor_category_mismatch")
        checkRequiredCategories(target, policy.enabledCategories.toSet())
    }

    /** DT-09: a required adult flag with no matching signed category cannot be PROTECTED. */
    fun checkRequiredCategories(target: PolicyTarget, enabled: Set<String>) {
        if (target.adultContentBlock) ensure("adult_content" in enabled, "required_category_missing")
        if (target.adultAdsBlock) ensure("adult_ads" in enabled, "required_category_missing")
    }
}
