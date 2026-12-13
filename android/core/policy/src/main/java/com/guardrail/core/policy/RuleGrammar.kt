package com.guardrail.core.policy

/**
 * Rule-domain grammar (M5.1-artifact-parser-security §3.3), checked directly on
 * shard bytes so a million-rule shard is validated without a String per rule.
 *
 * A domain is 1..253 ASCII bytes, 2..127 labels, each label 1..63 bytes of
 * `a-z 0-9 -` with no edge hyphen. `--` at positions 3-4 is allowed only for an
 * `xn--` label whose RFC 3492 decode succeeds and yields a non-ASCII character.
 * The last label must not be all digits.
 */
object RuleGrammar {
    /** Returns null when valid, or the rejection reason (without the `rule_` prefix). */
    fun check(bytes: ByteArray, start: Int, end: Int): String? {
        val length = end - start
        if (length <= 0 || length > 253) return "domain_length"
        for (i in start until end) if (bytes[i] < 0) return "non_ascii"
        var labels = 0
        var labelStart = start
        var lastLabelStart = start
        var i = start
        while (i <= end) {
            if (i == end || bytes[i] == DOT) {
                labels++
                if (labels > 127) return "label_count"
                val labelReason = checkLabel(bytes, labelStart, i)
                if (labelReason != null) return labelReason
                lastLabelStart = labelStart
                labelStart = i + 1
            }
            i++
        }
        if (labels < 2) return "label_count"
        var allDigits = true
        for (j in lastLabelStart until end) if (bytes[j] !in DIGIT_0..DIGIT_9) allDigits = false
        if (allDigits) return "ip_literal"
        return null
    }

    fun check(domain: String): String? {
        val bytes = domain.toByteArray(Charsets.UTF_8)
        return check(bytes, 0, bytes.size)
    }

    private fun checkLabel(bytes: ByteArray, start: Int, end: Int): String? {
        val length = end - start
        if (length == 0) return "empty_label"
        if (length > 63) return "label_length"
        for (i in start until end) {
            val b = bytes[i]
            val ok = b in LOWER_A..LOWER_Z || b in DIGIT_0..DIGIT_9 || b == HYPHEN
            if (!ok) return "label_charset"
        }
        if (bytes[start] == HYPHEN || bytes[end - 1] == HYPHEN) return "label_charset"
        if (length >= 4 && bytes[start + 2] == HYPHEN && bytes[start + 3] == HYPHEN) {
            val isXn = bytes[start] == 'x'.code.toByte() && bytes[start + 1] == 'n'.code.toByte()
            if (!isXn) return "reserved_hyphens"
            if (!Punycode.isValidALabelBody(bytes, start + 4, end)) return "bad_a_label"
        }
        return null
    }

    private const val DOT = '.'.code.toByte()
    private const val HYPHEN = '-'.code.toByte()
    private const val LOWER_A = 'a'.code.toByte()
    private const val LOWER_Z = 'z'.code.toByte()
    private const val DIGIT_0 = '0'.code.toByte()
    private const val DIGIT_9 = '9'.code.toByte()
}

/**
 * RFC 3492 decoder used only to check that an `xn--` label is well formed. It
 * never returns the decoded text; the device never displays rule domains.
 */
internal object Punycode {
    private const val BASE = 36
    private const val TMIN = 1
    private const val TMAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val INITIAL_BIAS = 72
    private const val INITIAL_N = 128
    private const val MAX_CODE_POINT = 0x10FFFF

    fun isValidALabelBody(bytes: ByteArray, start: Int, end: Int): Boolean {
        if (start >= end) return false
        var delimiter = -1
        for (i in end - 1 downTo start) {
            if (bytes[i] == '-'.code.toByte()) {
                delimiter = i
                break
            }
        }
        val output = ArrayList<Int>(end - start)
        var cursor = start
        if (delimiter >= 0) {
            for (i in start until delimiter) output += bytes[i].toInt()
            cursor = delimiter + 1
        }
        var n = INITIAL_N
        var bias = INITIAL_BIAS
        var i = 0L
        var anyNonAscii = false
        while (cursor < end) {
            val oldI = i
            var w = 1L
            var k = BASE
            while (true) {
                if (cursor >= end) return false
                val digit = digitOf(bytes[cursor++]) ?: return false
                i += digit * w
                if (i > Int.MAX_VALUE) return false
                val t = when {
                    k <= bias -> TMIN
                    k >= bias + TMAX -> TMAX
                    else -> k - bias
                }
                if (digit < t) break
                w *= (BASE - t)
                if (w > Int.MAX_VALUE) return false
                k += BASE
            }
            val count = output.size + 1
            bias = adapt(i - oldI, count, oldI == 0L)
            val nextN = n.toLong() + i / count
            if (nextN > MAX_CODE_POINT) return false
            n = nextN.toInt()
            i %= count
            if (n in 0xD800..0xDFFF) return false
            output.add(i.toInt(), n)
            if (n > 0x7F) anyNonAscii = true
            i++
        }
        return output.isNotEmpty() && anyNonAscii
    }

    private fun digitOf(b: Byte): Int? = when (val c = b.toInt()) {
        in 'a'.code..'z'.code -> c - 'a'.code
        in 'A'.code..'Z'.code -> c - 'A'.code
        in '0'.code..'9'.code -> c - '0'.code + 26
        else -> null
    }

    private fun adapt(deltaIn: Long, numPoints: Int, firstTime: Boolean): Int {
        var delta = if (firstTime) deltaIn / DAMP else deltaIn / 2
        delta += delta / numPoints
        var k = 0
        while (delta > ((BASE - TMIN) * TMAX) / 2) {
            delta /= (BASE - TMIN)
            k += BASE
        }
        return (k + (BASE - TMIN + 1) * delta / (delta + SKEW)).toInt()
    }
}
