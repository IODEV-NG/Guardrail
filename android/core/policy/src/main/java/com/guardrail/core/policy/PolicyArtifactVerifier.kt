package com.guardrail.core.policy

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** One verified rule shard: the raw LF-terminated lines plus each line's start offset. */
class PolicyShard internal constructor(
    internal val bytes: ByteArray,
    /** ruleCount + 1 entries; the last one is `bytes.size`. */
    internal val lineStarts: IntArray,
) {
    val ruleCount: Int get() = lineStarts.size - 1
}

class CategoryRules internal constructor(
    val id: String,
    internal val block: PolicyShard,
    internal val allow: PolicyShard?,
)

/** A container that passed every check in M5.1-artifact-parser-security. */
class VerifiedPolicy internal constructor(
    val policyVersion: Long,
    val keyId: String,
    val createdAt: Long,
    val expiresAt: Long,
    val payloadSha256: String,
    val payloadSize: Long,
    /** Enabled category ids in manifest order. */
    val enabledCategories: List<String>,
    val categories: List<CategoryRules>,
    val totalRules: Int,
    val retainedBytes: Long,
)

/**
 * Independent Kotlin implementation of the `GRDPOL1` verification contract.
 * The backend reference verifier is the other one; the golden corpus in
 * `src/test/resources/grdpol` keeps both in step, reason for reason.
 *
 * Differences by design (RV-05): an artifact where one category both blocks and
 * allows the same rule is rejected by the producer, but accepted here, and the
 * matcher blocks it, so a producer bug fails closed.
 */
class PolicyArtifactVerifier(private val keyring: PolicyKeyring) {

    /**
     * Verifies [container]. [nowEpochSeconds] is the trusted wall time used for
     * the key window and the created-in-future check; pass null only to re-check
     * a slot this device already installed, where time was checked at install
     * and an expired last-known-good must still load (PO-05).
     */
    fun verify(container: ByteArray, nowEpochSeconds: Long?): VerifiedPolicy {
        val (manifestBytes, payloadOffset) = splitContainer(container)
        val parsed = try {
            StrictJson.parse(manifestBytes)
        } catch (e: JsonRejected) {
            throw PolicyRejected("manifest_${e.reason}")
        }
        val manifest = parsed as? Json.Obj ?: throw PolicyRejected("manifest_shape")
        ensure(StrictJson.canonicalize(manifest).contentEquals(manifestBytes), "manifest_not_canonical")
        val fields = manifest.fields
        val header = validateManifest(fields)

        val key = keyring.entry(header.keyId) ?: throw PolicyRejected("unknown_key")
        if (nowEpochSeconds != null) ensure(nowEpochSeconds in key.notBefore..key.notAfter, "key_window")

        val signatureText = (fields["signature"] as? Json.Str)?.value ?: throw PolicyRejected("signature_encoding")
        val signature = PolicyKeyring.decodeBase64Strict(signatureText) ?: throw PolicyRejected("signature_encoding")
        ensure(signature.isNotEmpty() && signature.size <= PolicyFormat.MAX_SIGNATURE_BYTES, "signature_length")
        val unsigned = Json.Obj(fields.filterKeys { it != "signature" })
        val signed = PolicyFormat.SIGNING_CONTEXT + StrictJson.canonicalize(unsigned)
        ensure(PolicyKeyring.verify(key.publicKey, signature, signed), "signature_invalid")

        val payloadSize = container.size - payloadOffset
        ensure(header.artifactSize == payloadSize.toLong(), "payload_size")
        val payloadDigest = sha256Hex(container, payloadOffset, payloadSize)
        ensure(payloadDigest == header.artifactSha256, "payload_digest")
        if (nowEpochSeconds != null) {
            ensure(header.createdAt <= nowEpochSeconds + PolicyFormat.FUTURE_SKEW_SECONDS, "created_in_future")
        }

        val shards = ZipShardReader.read(container, payloadOffset, payloadSize, header.shards)
        var total = 0
        var retained = 0L
        val categories = ArrayList<CategoryRules>()
        for (category in header.categories) {
            if (!category.enabled) continue
            val block = category.block!!
            val blockShard = parseShard(shards.getValue(block.path), block.ruleCount)
            total += block.ruleCount
            retained += blockShard.bytes.size + 4L * blockShard.lineStarts.size
            val allowShard = category.allow?.let { allow ->
                total += allow.ruleCount
                parseShard(shards.getValue(allow.path), allow.ruleCount).also {
                    retained += it.bytes.size + 4L * it.lineStarts.size
                }
            }
            categories += CategoryRules(category.id, blockShard, allowShard)
        }
        ensure(total <= PolicyFormat.MAX_TOTAL_RULES, "too_many_rules")
        return VerifiedPolicy(
            policyVersion = header.policyVersion,
            keyId = header.keyId,
            createdAt = header.createdAt,
            expiresAt = header.expiresAt,
            payloadSha256 = header.artifactSha256,
            payloadSize = header.artifactSize,
            enabledCategories = header.categories.filter { it.enabled }.map { it.id },
            categories = categories,
            totalRules = total,
            retainedBytes = retained,
        )
    }

    internal class ShardSpec(val path: String, val sha256: String, val compressedSize: Long, val size: Long, val ruleCount: Int)

    private class CategorySpec(val id: String, val enabled: Boolean, val block: ShardSpec?, val allow: ShardSpec?)

    private class ManifestHeader(
        val policyVersion: Long,
        val createdAt: Long,
        val expiresAt: Long,
        val keyId: String,
        val artifactSha256: String,
        val artifactSize: Long,
        val categories: List<CategorySpec>,
        val shards: Map<String, ShardSpec>,
    )

    private fun splitContainer(container: ByteArray): Pair<ByteArray, Int> {
        ensure(container.size <= PolicyFormat.MAX_CONTAINER_BYTES, "container_too_large")
        ensure(container.size >= PolicyFormat.MAGIC.size + 4 + 2, "container_truncated")
        ensure(container.copyOfRange(0, 8).contentEquals(PolicyFormat.MAGIC), "bad_magic")
        val manifestLength = ByteBuffer.wrap(container, 8, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        ensure(manifestLength in 1..PolicyFormat.MAX_MANIFEST_BYTES.toLong(), "manifest_length")
        val payloadOffset = 12 + manifestLength.toInt()
        ensure(container.size > payloadOffset, "container_truncated")
        ensure(container.size - payloadOffset in 1..PolicyFormat.MAX_PAYLOAD_BYTES, "payload_length")
        return container.copyOfRange(12, payloadOffset) to payloadOffset
    }

    private fun validateManifest(m: Map<String, Json>): ManifestHeader {
        ensure(m.keys == MANIFEST_KEYS, "manifest_keys")
        ensure((m["schema_version"] as? Json.Num)?.value == PolicyFormat.SCHEMA_VERSION, "schema_version")
        val policyVersion = m.long("policy_version", 1..PolicyFormat.MAX_POLICY_VERSION, "policy_version")
        ensure((m["channel"] as? Json.Str)?.value == PolicyFormat.CHANNEL, "channel")
        val created = timestamp(m, "created_at", "created_at")
        val expires = timestamp(m, "expires_at", "expires_at")
        ensure(created < expires, "lifetime")
        ensure(expires - created <= PolicyFormat.MAX_LIFETIME_SECONDS, "lifetime")
        val keyId = m.str("key_id", "key_id", 64)
        ensure(PolicyFormat.isKeyId(keyId), "key_id")
        ensure((m["signature_algorithm"] as? Json.Str)?.value == PolicyFormat.SIGNATURE_ALGORITHM, "signature_algorithm")

        val artifact = (m["artifact"] as? Json.Obj)?.fields ?: throw PolicyRejected("artifact_keys")
        ensure(artifact.keys == ARTIFACT_KEYS, "artifact_keys")
        ensure((artifact["media_type"] as? Json.Str)?.value == PolicyFormat.MEDIA_TYPE, "media_type")
        val artifactSha = artifact.str("sha256", "artifact_sha256", 64)
        ensure(PolicyFormat.isSha256Hex(artifactSha), "artifact_sha256")
        val artifactSize = artifact.long("size", 1L..PolicyFormat.MAX_PAYLOAD_BYTES, "artifact_size")

        val provenance = (m["provenance"] as? Json.Arr)?.items ?: throw PolicyRejected("provenance")
        ensure(provenance.size in 1..32, "provenance")
        for (item in provenance) {
            val entry = (item as? Json.Obj)?.fields ?: throw PolicyRejected("provenance")
            ensure(entry.keys == PROVENANCE_KEYS, "provenance")
            for (key in listOf("source_id", "source_url", "source_revision", "license", "transformation")) {
                entry.str(key, "provenance", 2048)
            }
            entry.str("attribution", "provenance", 1024)
            timestamp(entry, "retrieved_at", "provenance")
            entry.bool("allowlist_applied", "provenance")
            ensure(entry.str("source_url", "provenance").startsWith("https://"), "provenance_url")
        }

        val categoryItems = (m["categories"] as? Json.Arr)?.items ?: throw PolicyRejected("categories")
        ensure(categoryItems.size in 1..8, "categories")
        val seen = HashSet<String>()
        val shards = LinkedHashMap<String, ShardSpec>()
        val categories = ArrayList<CategorySpec>()
        for (item in categoryItems) {
            val entry = (item as? Json.Obj)?.fields ?: throw PolicyRejected("category_shape")
            val id = (entry["id"] as? Json.Str)?.value
            ensure(id != null && id in PolicyFormat.CATEGORY_ORDER, "category_id")
            ensure(seen.add(id!!), "category_duplicate")
            val enabled = (entry["enabled"] as? Json.Bool)?.value ?: throw PolicyRejected("category_shape")
            if (!enabled) {
                ensure(entry.keys == setOf("id", "enabled"), "category_shape")
                categories += CategorySpec(id, false, null, null)
                continue
            }
            ensure(entry.keys == ENABLED_KEYS || entry.keys == ENABLED_KEYS + "allow", "category_shape")
            val block = shardSpec(entry.getValue("block"), shards)
            val allow = entry["allow"]?.let { shardSpec(it, shards) }
            categories += CategorySpec(id, true, block, allow)
        }
        return ManifestHeader(policyVersion, created, expires, keyId, artifactSha, artifactSize, categories, shards)
    }

    private fun shardSpec(value: Json, shards: MutableMap<String, ShardSpec>): ShardSpec {
        val shard = (value as? Json.Obj)?.fields ?: throw PolicyRejected("shard_keys")
        ensure(shard.keys == SHARD_KEYS, "shard_keys")
        val path = shard.str("path", "shard_path", 64)
        ensure(PolicyFormat.isShardPath(path), "shard_path")
        ensure(path !in shards, "shard_duplicate")
        val sha = shard.str("sha256", "shard_sha256", 64)
        ensure(PolicyFormat.isSha256Hex(sha), "shard_sha256")
        val maxShard = PolicyFormat.MAX_SHARD_BYTES.toLong()
        val compressed = shard.long("compressed_size", 1L..maxShard, "shard_size")
        val size = shard.long("size", 1L..maxShard, "shard_size")
        val count = shard.long("rule_count", 1L..PolicyFormat.MAX_TOTAL_RULES.toLong(), "shard_rule_count")
        return ShardSpec(path, sha, compressed, size, count.toInt()).also { shards[path] = it }
    }

    private fun timestamp(m: Map<String, Json>, key: String, reason: String): Long =
        PolicyFormat.parseTimestamp(m.str(key, reason, 20)) ?: throw PolicyRejected(reason)

    companion object {
        private val MANIFEST_KEYS = setOf(
            "schema_version", "policy_version", "channel", "created_at", "expires_at", "key_id",
            "signature_algorithm", "artifact", "provenance", "categories", "signature",
        )
        private val ARTIFACT_KEYS = setOf("media_type", "sha256", "size")
        private val PROVENANCE_KEYS = setOf(
            "source_id", "source_url", "source_revision", "retrieved_at", "license",
            "attribution", "transformation", "allowlist_applied",
        )
        private val ENABLED_KEYS = setOf("id", "enabled", "block")
        private val SHARD_KEYS = setOf("path", "sha256", "compressed_size", "size", "rule_count")

        internal fun sha256Hex(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(bytes, offset, length)
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        /** Validates grammar, count and strict order, and records line offsets. */
        internal fun parseShard(data: ByteArray, ruleCount: Int): PolicyShard {
            ensure(data.isNotEmpty() && data[data.size - 1] == LF, "shard_final_lf")
            var lines = 0
            for (b in data) if (b == LF) lines++
            ensure(lines == ruleCount, "shard_rule_count")
            val starts = IntArray(ruleCount + 1)
            var start = 0
            var previousStart = -1
            var previousEnd = -1
            for (index in 0 until ruleCount) {
                var end = start
                while (data[end] != LF) end++
                val length = end - start
                ensure(length in 1..PolicyFormat.MAX_LINE_BYTES, "shard_line")
                for (i in start until end) ensure(data[i] >= 0, "shard_line")
                val domainStart = if (data[start] == EQUALS) start + 1 else start
                RuleGrammar.check(data, domainStart, end)?.let { throw PolicyRejected("rule_$it") }
                if (previousStart >= 0) {
                    ensure(compareLines(data, previousStart, previousEnd, start, end) < 0, "shard_order")
                }
                starts[index] = start
                previousStart = start
                previousEnd = end
                start = end + 1
            }
            starts[ruleCount] = data.size
            return PolicyShard(data, starts)
        }

        /** Orders by (domain bytes, exact before suffix), the producer's sort key. */
        private fun compareLines(data: ByteArray, aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
            val aExact = data[aStart] == EQUALS
            val bExact = data[bStart] == EQUALS
            val aFrom = if (aExact) aStart + 1 else aStart
            val bFrom = if (bExact) bStart + 1 else bStart
            val byDomain = compareBytes(data, aFrom, aEnd, data, bFrom, bEnd)
            if (byDomain != 0) return byDomain
            return (if (aExact) 0 else 1) - (if (bExact) 0 else 1)
        }

        internal fun compareBytes(a: ByteArray, aFrom: Int, aEnd: Int, b: ByteArray, bFrom: Int, bEnd: Int): Int {
            val n = minOf(aEnd - aFrom, bEnd - bFrom)
            for (i in 0 until n) {
                val diff = (a[aFrom + i].toInt() and 0xFF) - (b[bFrom + i].toInt() and 0xFF)
                if (diff != 0) return diff
            }
            return (aEnd - aFrom) - (bEnd - bFrom)
        }

        internal const val LF = '\n'.code.toByte()
        internal const val EQUALS = '='.code.toByte()
    }
}

/** Reads exactly the declared shards from the ZIP payload, with every bound checked first. */
internal object ZipShardReader {
    private const val EOCD_SIG = 0x06054B50
    private const val CD_SIG = 0x02014B50
    private const val LOCAL_SIG = 0x04034B50

    private class Entry(
        val name: String,
        val nameLength: Int,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        val dataStart: Int,
    )

    fun read(
        container: ByteArray,
        offset: Int,
        length: Int,
        expected: Map<String, PolicyArtifactVerifier.ShardSpec>,
    ): Map<String, ByteArray> {
        ensure(length >= 22, "zip_truncated")
        val buffer = ByteBuffer.wrap(container, offset, length).slice().order(ByteOrder.LITTLE_ENDIAN)
        val eocd = length - 22
        ensure(buffer.getInt(eocd) == EOCD_SIG, "zip_eocd")
        ensure(u16(buffer, eocd + 20) == 0, "zip_comment")
        val disk = u16(buffer, eocd + 4)
        val cdDisk = u16(buffer, eocd + 6)
        val diskEntries = u16(buffer, eocd + 8)
        val entries = u16(buffer, eocd + 10)
        val cdSize = u32(buffer, eocd + 12)
        val cdOffset = u32(buffer, eocd + 16)
        ensure(disk == 0 && cdDisk == 0 && diskEntries == entries, "zip_multidisk")
        ensure(entries in 1..PolicyFormat.MAX_ZIP_ENTRIES, "zip_entry_count")
        ensure(cdSize <= PolicyFormat.MAX_CENTRAL_DIRECTORY_BYTES, "zip_cd_size")
        ensure(cdOffset + cdSize == eocd.toLong(), "zip_cd_bounds")
        val cdStart = cdOffset.toInt()

        val parsed = ArrayList<Entry>()
        var cursor = cdStart
        repeat(entries) {
            ensure(cursor + 46 <= eocd, "zip_cd_bounds")
            ensure(buffer.getInt(cursor) == CD_SIG, "zip_cd_signature")
            val flags = u16(buffer, cursor + 8)
            val method = u16(buffer, cursor + 10)
            val crc = u32(buffer, cursor + 16)
            val compressed = u32(buffer, cursor + 20)
            val size = u32(buffer, cursor + 24)
            val nameLength = u16(buffer, cursor + 28)
            val extraLength = u16(buffer, cursor + 30)
            val commentLength = u16(buffer, cursor + 32)
            val diskStart = u16(buffer, cursor + 34)
            val internalAttr = u16(buffer, cursor + 36)
            val externalAttr = u32(buffer, cursor + 38)
            val localOffset = u32(buffer, cursor + 42)
            ensure(flags and 0x0006.inv() == 0, "zip_flags")
            ensure(method == 0 || method == 8, "zip_method")
            ensure(extraLength == 0 && commentLength == 0, "zip_extra")
            ensure(diskStart == 0 && internalAttr == 0 && externalAttr == 0L, "zip_attributes")
            ensure(compressed != 0xFFFFFFFFL && size != 0xFFFFFFFFL, "zip64")
            val nameStart = cursor + 46
            ensure(nameStart + nameLength <= length, "zip_name")
            val nameBytes = ByteArray(nameLength) { buffer.get(nameStart + it) }
            ensure(nameBytes.all { it >= 0 }, "zip_name")
            val name = String(nameBytes, Charsets.US_ASCII)
            ensure(name in expected, "zip_unexpected_entry")
            ensure(parsed.none { it.name == name }, "zip_duplicate_entry")
            cursor = nameStart + nameLength

            ensure(localOffset + 30 <= cdOffset, "zip_local_bounds")
            val local = localOffset.toInt()
            ensure(buffer.getInt(local) == LOCAL_SIG, "zip_local_signature")
            val same = u16(buffer, local + 6) == flags && u16(buffer, local + 8) == method &&
                u32(buffer, local + 14) == crc && u32(buffer, local + 18) == compressed &&
                u32(buffer, local + 22) == size && u16(buffer, local + 26) == nameLength
            ensure(same, "zip_local_mismatch")
            ensure(u16(buffer, local + 28) == 0, "zip_extra")
            for (i in 0 until nameLength) {
                ensure(local + 30 + i < length && buffer.get(local + 30 + i) == nameBytes[i], "zip_local_mismatch")
            }
            val dataStart = local + 30 + nameLength
            ensure(dataStart + compressed <= cdOffset, "zip_local_bounds")
            if (method == 0) ensure(compressed == size, "zip_stored_size")
            parsed += Entry(name, nameLength, method, crc, compressed, size, dataStart)
        }
        ensure(cursor == eocd, "zip_cd_bounds")
        ensure(parsed.map { it.name }.toSet() == expected.keys, "zip_missing_entry")

        val ranges = parsed.map { (it.dataStart - 30 - it.nameLength).toLong() to it.dataStart + it.compressedSize }
            .sortedWith(compareBy({ it.first }, { it.second }))
        for (i in 1 until ranges.size) ensure(ranges[i - 1].second <= ranges[i].first, "zip_overlap")

        ensure(parsed.sumOf { it.size } <= PolicyFormat.MAX_TOTAL_UNCOMPRESSED_BYTES, "zip_total_size")
        val result = HashMap<String, ByteArray>()
        for (entry in parsed) {
            val spec = expected.getValue(entry.name)
            ensure(entry.size == spec.size, "shard_size_mismatch")
            ensure(entry.compressedSize == spec.compressedSize, "shard_size_mismatch")
            ensure(entry.size <= PolicyFormat.MAX_SHARD_BYTES, "shard_size")
            ensure(entry.size <= PolicyFormat.MAX_COMPRESSION_RATIO * maxOf(entry.compressedSize, 1L), "zip_ratio")
            val rawStart = offset + entry.dataStart
            val data = if (entry.method == 0) {
                container.copyOfRange(rawStart, rawStart + entry.compressedSize.toInt())
            } else {
                inflate(container, rawStart, entry.compressedSize.toInt(), entry.size.toInt())
            }
            ensure(data.size.toLong() == entry.size, "shard_size_mismatch")
            val crc = CRC32().apply { update(data) }.value
            ensure(crc == entry.crc, "zip_crc")
            ensure(PolicyArtifactVerifier.sha256Hex(data) == spec.sha256, "shard_digest")
            result[entry.name] = data
        }
        return result
    }

    /** Raw DEFLATE into a buffer one byte larger than declared; anything else is rejected. */
    private fun inflate(source: ByteArray, start: Int, length: Int, declared: Int): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(source, start, length)
            val out = ByteArray(declared + 1)
            var produced = 0
            while (!inflater.finished() && produced < out.size) {
                val n = try {
                    inflater.inflate(out, produced, out.size - produced)
                } catch (_: DataFormatException) {
                    throw PolicyRejected("zip_inflate")
                }
                if (n == 0) break
                produced += n
            }
            ensure(inflater.finished() && inflater.remaining == 0, "zip_inflate")
            ensure(produced == declared, "shard_size_mismatch")
            return out.copyOf(produced)
        } finally {
            inflater.end()
        }
    }

    private fun u16(buffer: ByteBuffer, at: Int): Int = buffer.getShort(at).toInt() and 0xFFFF
    private fun u32(buffer: ByteBuffer, at: Int): Long = buffer.getInt(at).toLong() and 0xFFFFFFFFL
}
