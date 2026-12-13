package com.guardrail.core.policy

/** The outcome of one lookup. [category] is null when the name is forwarded. */
data class PolicyDecision(val blocked: Boolean, val category: String?) {
    companion object {
        val FORWARD = PolicyDecision(false, null)
    }
}

/**
 * Domain lookup over verified shards (M5.1-rule-precedence-and-normalization §4).
 *
 * Memory: the index keeps each shard's raw bytes and one Int offset per rule,
 * about 4 bytes per rule beyond the text itself, and nothing per lookup except
 * the query's own bytes. A policy whose retained size would pass
 * [MAX_INDEX_BYTES] is refused before it can replace the active one.
 *
 * Per category the most specific matching rule wins (deeper suffix first; at the
 * full name an exact rule outranks a suffix rule); block wins a tie. Categories
 * are ORed and the first blocking category in the fixed order is reported. The
 * query is matched label by label, so an odd leading label (`_dmarc.`) can
 * never step around a suffix block.
 */
class PolicyIndex private constructor(private val tables: List<CategoryRules>) {

    fun decide(qname: String): PolicyDecision {
        var end = qname.length
        while (end > 0 && qname[end - 1] == '.') end--
        if (end == 0) return PolicyDecision.FORWARD
        val name = ByteArray(end)
        for (i in 0 until end) {
            val c = qname[i]
            // A character no rule can contain still lets the parent names match,
            // so an odd label can never step around a suffix block.
            name[i] = when {
                c in 'A'..'Z' -> (c + 32).code.toByte()
                c.code > 0x7E || c.code < 0x21 -> '?'.code.toByte()
                else -> c.code.toByte()
            }
        }
        return decide(name)
    }

    /** [name] is lowercase ASCII without a trailing dot. */
    fun decide(name: ByteArray): PolicyDecision {
        // Candidate suffix starts: 0 and one past each dot, minus the last label.
        var dots = 0
        for (b in name) if (b == DOT) dots++
        if (dots == 0) return PolicyDecision.FORWARD
        val starts = IntArray(dots)
        var n = 1
        starts[0] = 0
        for (i in name.indices) {
            if (name[i] == DOT && n < dots) starts[n++] = i + 1
        }
        for (table in tables) {
            if (categoryBlocks(table, name, starts)) return PolicyDecision(true, table.id)
        }
        return PolicyDecision.FORWARD
    }

    private fun categoryBlocks(table: CategoryRules, name: ByteArray, starts: IntArray): Boolean {
        for ((position, start) in starts.withIndex()) {
            if (position == 0) {
                if (contains(table.block, name, start, true)) return true
                if (table.allow != null && contains(table.allow, name, start, true)) return false
            }
            if (contains(table.block, name, start, false)) return true
            if (table.allow != null && contains(table.allow, name, start, false)) return false
        }
        return false
    }

    private fun contains(shard: PolicyShard, name: ByteArray, from: Int, exact: Boolean): Boolean {
        var low = 0
        var high = shard.ruleCount - 1
        val wantRank = if (exact) 0 else 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val lineStart = shard.lineStarts[mid]
            val lineEnd = shard.lineStarts[mid + 1] - 1
            val lineExact = shard.bytes[lineStart] == PolicyArtifactVerifier.EQUALS
            val domainStart = if (lineExact) lineStart + 1 else lineStart
            var cmp = PolicyArtifactVerifier.compareBytes(shard.bytes, domainStart, lineEnd, name, from, name.size)
            if (cmp == 0) cmp = (if (lineExact) 0 else 1) - wantRank
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> return true
            }
        }
        return false
    }

    companion object {
        /** Retained-size cap for one active index (shard text + offsets). */
        const val MAX_INDEX_BYTES = 32L * 1024 * 1024
        private const val DOT = '.'.code.toByte()

        fun from(policy: VerifiedPolicy): PolicyIndex {
            ensure(policy.retainedBytes <= MAX_INDEX_BYTES, "index_too_large")
            val byId = policy.categories.associateBy { it.id }
            return PolicyIndex(PolicyFormat.CATEGORY_ORDER.mapNotNull { byId[it] })
        }
    }
}
