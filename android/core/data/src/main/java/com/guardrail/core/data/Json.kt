package com.guardrail.core.data

/**
 * Minimal, strict JSON support for the auth transport.
 *
 * The project has no JSON dependency. Auth payloads are small and fixed-shape,
 * so a bounded parser is preferable to adding a general-purpose library or
 * accepting malformed response bodies. It intentionally supports only the
 * subset the API contract uses and rejects trailing data.
 */
internal sealed interface JsonValue {
    data class ObjectValue(val entries: Map<String, JsonValue>) : JsonValue
    data class ArrayValue(val items: List<JsonValue>) : JsonValue
    data class StringValue(val value: String) : JsonValue
    data class NumberValue(val value: Long) : JsonValue
    data class BooleanValue(val value: Boolean) : JsonValue
    data object NullValue : JsonValue
}

internal class JsonParseException(message: String) : Exception(message)

internal object Json {
    fun parse(text: String): JsonValue {
        val parser = Parser(text)
        val value = parser.value()
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonParseException("Trailing data")
        return value
    }

    fun encodeString(value: String): String = buildString {
        append('"')
        for (character in value) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (character.code < 0x20) {
                        append("\\u")
                        append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        append(character)
                    }
                }
            }
        }
        append('"')
    }

    private class Parser(private val source: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= source.length

        fun skipWhitespace() {
            while (!atEnd() && source[index].isWhitespace()) index++
        }

        fun value(): JsonValue {
            skipWhitespace()
            if (atEnd()) throw JsonParseException("Unexpected end")
            return when (source[index]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> JsonValue.StringValue(string())
                't' -> literal("true", JsonValue.BooleanValue(true))
                'f' -> literal("false", JsonValue.BooleanValue(false))
                'n' -> literal("null", JsonValue.NullValue)
                '-', in '0'..'9' -> number()
                else -> throw JsonParseException("Unexpected value")
            }
        }

        private fun objectValue(): JsonValue.ObjectValue {
            expect('{')
            skipWhitespace()
            val entries = linkedMapOf<String, JsonValue>()
            if (peek('}')) {
                index++
                return JsonValue.ObjectValue(entries)
            }
            while (true) {
                skipWhitespace()
                if (!peek('"')) throw JsonParseException("Object key must be a string")
                val key = string()
                skipWhitespace()
                expect(':')
                if (entries.put(key, value()) != null) {
                    throw JsonParseException("Duplicate key")
                }
                skipWhitespace()
                when {
                    peek(',') -> index++
                    peek('}') -> {
                        index++
                        return JsonValue.ObjectValue(entries)
                    }
                    else -> throw JsonParseException("Expected , or }")
                }
            }
        }

        private fun arrayValue(): JsonValue.ArrayValue {
            expect('[')
            skipWhitespace()
            val items = mutableListOf<JsonValue>()
            if (peek(']')) {
                index++
                return JsonValue.ArrayValue(items)
            }
            while (true) {
                items += value()
                skipWhitespace()
                when {
                    peek(',') -> index++
                    peek(']') -> {
                        index++
                        return JsonValue.ArrayValue(items)
                    }
                    else -> throw JsonParseException("Expected , or ]")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val result = StringBuilder()
            while (!atEnd()) {
                val character = source[index++]
                when (character) {
                    '"' -> return result.toString()
                    '\\' -> {
                        if (atEnd()) throw JsonParseException("Unterminated escape")
                        when (val escaped = source[index++]) {
                            '"' -> result.append('"')
                            '\\' -> result.append('\\')
                            '/' -> result.append('/')
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                if (index + 4 > source.length) {
                                    throw JsonParseException("Short unicode escape")
                                }
                                val hex = source.substring(index, index + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid unicode escape")
                                result.append(code.toChar())
                                index += 4
                            }
                            else -> throw JsonParseException("Invalid escape: $escaped")
                        }
                    }
                    else -> {
                        if (character.code < 0x20) {
                            throw JsonParseException("Control character in string")
                        }
                        result.append(character)
                    }
                }
            }
            throw JsonParseException("Unterminated string")
        }

        private fun number(): JsonValue.NumberValue {
            val start = index
            if (peek('-')) index++
            if (atEnd()) throw JsonParseException("Invalid number")
            if (peek('0')) {
                index++
            } else {
                if (source[index] !in '1'..'9') throw JsonParseException("Invalid number")
                while (!atEnd() && source[index].isDigit()) index++
            }
            if (!atEnd() && (source[index] == '.' || source[index] == 'e' || source[index] == 'E')) {
                throw JsonParseException("Auth numbers must be integers")
            }
            return JsonValue.NumberValue(
                source.substring(start, index).toLongOrNull()
                    ?: throw JsonParseException("Integer out of range"),
            )
        }

        private fun literal(text: String, value: JsonValue): JsonValue {
            if (!source.startsWith(text, index)) throw JsonParseException("Invalid literal")
            index += text.length
            return value
        }

        private fun expect(expected: Char) {
            if (!peek(expected)) throw JsonParseException("Expected $expected")
            index++
        }

        private fun peek(expected: Char): Boolean = !atEnd() && source[index] == expected
    }
}
