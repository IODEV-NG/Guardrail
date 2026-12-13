package com.guardrail.core.policy

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/**
 * Restricted JSON (M5.1-artifact-parser-security §4.2) and its RFC 8785 (JCS)
 * serialization.
 *
 * Accepted: objects, arrays, strings, booleans and integers in 0..2^53-1.
 * Rejected: null, fractions, exponents, negatives, leading zeros, duplicate keys,
 * a BOM, invalid UTF-8, lone surrogates, non-NFC strings, raw control
 * characters, and nesting deeper than [MAX_DEPTH].
 *
 * The verifier re-serializes the parsed manifest and requires the result to be
 * byte-identical to what was signed, so a parser difference cannot make two
 * readers see different documents under one signature.
 */
sealed interface Json {
    data class Obj(val fields: Map<String, Json>) : Json
    data class Arr(val items: List<Json>) : Json
    data class Str(val value: String) : Json
    data class Num(val value: Long) : Json
    data class Bool(val value: Boolean) : Json
}

class JsonRejected(val reason: String) : Exception(reason)

object StrictJson {
    const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    const val MAX_DEPTH = 16

    fun parse(bytes: ByteArray): Json {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            throw JsonRejected("bom")
        }
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            throw JsonRejected("invalid_utf8")
        }
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.value(0)
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonRejected("malformed_json")
        return value
    }

    fun canonicalize(value: Json): ByteArray {
        val out = StringBuilder()
        write(value, out)
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun write(value: Json, out: StringBuilder) {
        when (value) {
            is Json.Bool -> out.append(if (value.value) "true" else "false")
            is Json.Num -> out.append(value.value)
            is Json.Str -> writeString(value.value, out)
            is Json.Arr -> {
                out.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    write(item, out)
                }
                out.append(']')
            }
            is Json.Obj -> {
                out.append('{')
                // Kotlin String comparison is by UTF-16 code unit, as JCS requires.
                value.fields.keys.sorted().forEachIndexed { index, key ->
                    if (index > 0) out.append(',')
                    writeString(key, out)
                    out.append(':')
                    write(value.fields.getValue(key), out)
                }
                out.append('}')
            }
        }
    }

    private fun writeString(value: String, out: StringBuilder) {
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) {
                    out.append("\\u").append(String.format("%04x", ch.code))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd() = pos == text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos] in " \t\n\r") pos++
        }

        fun value(depth: Int): Json {
            if (depth > MAX_DEPTH) throw JsonRejected("too_deep")
            if (pos >= text.length) throw JsonRejected("malformed_json")
            return when (val ch = text[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> Json.Str(string())
                't' -> literal("true", Json.Bool(true))
                'f' -> literal("false", Json.Bool(false))
                'n' -> throw JsonRejected("null_not_permitted")
                '-' -> throw JsonRejected("negative_integer")
                else -> if (ch in '0'..'9') number() else throw JsonRejected("malformed_json")
            }
        }

        private fun literal(word: String, result: Json): Json {
            if (!text.startsWith(word, pos)) throw JsonRejected("malformed_json")
            pos += word.length
            return result
        }

        private fun number(): Json {
            val start = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            if (pos < text.length && text[pos] in ".eE") throw JsonRejected("float_not_permitted")
            val digits = text.substring(start, pos)
            if (digits.length > 1 && digits[0] == '0') throw JsonRejected("malformed_json")
            if (digits.length > 16) throw JsonRejected("integer_out_of_range")
            val value = digits.toLong()
            if (value > MAX_SAFE_INTEGER) throw JsonRejected("integer_out_of_range")
            return Json.Num(value)
        }

        private fun obj(depth: Int): Json {
            pos++
            val fields = LinkedHashMap<String, Json>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return Json.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw JsonRejected("malformed_json")
                val key = string()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                val item = value(depth + 1)
                if (fields.put(key, item) != null) throw JsonRejected("duplicate_key")
                skipWhitespace()
                when (next()) {
                    ',' -> continue
                    '}' -> return Json.Obj(fields)
                    else -> throw JsonRejected("malformed_json")
                }
            }
        }

        private fun arr(depth: Int): Json {
            pos++
            val items = ArrayList<Json>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return Json.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items += value(depth + 1)
                skipWhitespace()
                when (next()) {
                    ',' -> continue
                    ']' -> return Json.Arr(items)
                    else -> throw JsonRejected("malformed_json")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (pos >= text.length) throw JsonRejected("malformed_json")
                val ch = text[pos++]
                when {
                    ch == '"' -> break
                    ch == '\\' -> out.append(escape())
                    ch.code < 0x20 -> throw JsonRejected("malformed_json")
                    else -> out.append(ch)
                }
            }
            val result = out.toString()
            for (i in result.indices) {
                val c = result[i]
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= result.length || !Character.isLowSurrogate(result[i + 1])) {
                        throw JsonRejected("lone_surrogate")
                    }
                } else if (Character.isLowSurrogate(c)) {
                    if (i == 0 || !Character.isHighSurrogate(result[i - 1])) {
                        throw JsonRejected("lone_surrogate")
                    }
                }
            }
            if (!Normalizer.isNormalized(result, Normalizer.Form.NFC)) {
                throw JsonRejected("non_nfc_string")
            }
            return result
        }

        private fun escape(): Char {
            if (pos >= text.length) throw JsonRejected("malformed_json")
            return when (text[pos++]) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (pos + 4 > text.length) throw JsonRejected("malformed_json")
                    val hex = text.substring(pos, pos + 4)
                    pos += 4
                    hex.toIntOrNull(16)?.toChar() ?: throw JsonRejected("malformed_json")
                }
                else -> throw JsonRejected("malformed_json")
            }
        }

        private fun peek(): Char? = if (pos < text.length) text[pos] else null

        private fun next(): Char? = if (pos < text.length) text[pos++] else null

        private fun expect(ch: Char) {
            if (next() != ch) throw JsonRejected("malformed_json")
        }
    }
}

internal fun Json.obj(reason: String): Map<String, Json> =
    (this as? Json.Obj)?.fields ?: throw PolicyRejected(reason)

internal fun Map<String, Json>.exactKeys(keys: Set<String>, reason: String): Map<String, Json> {
    if (this.keys != keys) throw PolicyRejected(reason)
    return this
}

internal fun Map<String, Json>.str(key: String, reason: String, maxLength: Int = 2048): String {
    val value = (this[key] as? Json.Str)?.value ?: throw PolicyRejected(reason)
    if (value.isEmpty() || value.length > maxLength) throw PolicyRejected(reason)
    return value
}

internal fun Map<String, Json>.long(key: String, range: LongRange, reason: String): Long {
    val value = (this[key] as? Json.Num)?.value ?: throw PolicyRejected(reason)
    if (value !in range) throw PolicyRejected(reason)
    return value
}

internal fun Map<String, Json>.bool(key: String, reason: String): Boolean =
    (this[key] as? Json.Bool)?.value ?: throw PolicyRejected(reason)

internal fun Map<String, Json>.arr(key: String, reason: String): List<Json> =
    (this[key] as? Json.Arr)?.items ?: throw PolicyRejected(reason)
