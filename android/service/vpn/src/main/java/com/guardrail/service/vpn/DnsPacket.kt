package com.guardrail.service.vpn

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Strict DNS wire handling for standard A/AAAA queries. Query names are kept in
 * memory only for the decision path and are never written to logs.
 */
object DnsPacketCodec {
    const val MAX_MESSAGE_BYTES = 4096
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    private const val CLASS_IN = 1
    private const val HEADER_BYTES = 12

    data class Question(
        val id: Int,
        val type: Int,
        val canonicalName: String,
    ) {
        override fun toString(): String = "DnsQuestion(redacted)"
    }

    sealed interface ParseResult {
        data class Valid(val question: Question) : ParseResult
        data object Malformed : ParseResult
        data object Unsupported : ParseResult
        data object TooLarge : ParseResult
    }

    fun parseQuery(packet: ByteArray, length: Int = packet.size): ParseResult {
        if (length > MAX_MESSAGE_BYTES) return ParseResult.TooLarge
        if (length < HEADER_BYTES) return ParseResult.Malformed
        val flags = u16(packet, 2)
        if ((flags and 0x8000) != 0) return ParseResult.Malformed
        if (((flags ushr 11) and 0x0f) != 0) return ParseResult.Unsupported
        if (((flags ushr 4) and 0x01) != 0) return ParseResult.Malformed
        if (u16(packet, 4) != 1) return ParseResult.Unsupported

        var cursor = HEADER_BYTES
        val labels = ArrayList<String>(4)
        var wireNameBytes = 1
        while (true) {
            if (cursor >= length) return ParseResult.Malformed
            val labelLength = packet[cursor].toInt() and 0xff
            cursor++
            if (labelLength == 0) break
            if ((labelLength and 0xc0) != 0) return ParseResult.Malformed
            if (labelLength > 63) return ParseResult.Malformed
            if (cursor + labelLength > length) return ParseResult.Malformed
            wireNameBytes += labelLength + 1
            if (wireNameBytes > 255) return ParseResult.Malformed
            labels += String(packet, cursor, labelLength, StandardCharsets.US_ASCII)
            cursor += labelLength
        }
        if (cursor + 4 > length) return ParseResult.Malformed
        val type = u16(packet, cursor)
        val dnsClass = u16(packet, cursor + 2)
        if (dnsClass != CLASS_IN) return ParseResult.Unsupported
        if (type != TYPE_A && type != TYPE_AAAA) return ParseResult.Unsupported

        val name = labels.joinToString(".").lowercase(Locale.US)
        return ParseResult.Valid(
            Question(
                id = u16(packet, 0),
                type = type,
                canonicalName = name,
            ),
        )
    }

    fun isResponseFor(query: ByteArray, response: ByteArray, responseLength: Int): Boolean {
        if (responseLength < HEADER_BYTES || responseLength > MAX_MESSAGE_BYTES) return false
        if (query.size < HEADER_BYTES) return false
        if (u16(query, 0) != u16(response, 0)) return false
        val flags = u16(response, 2)
        if ((flags and 0x8000) == 0) return false
        if (((flags ushr 11) and 0x0f) != 0) return false
        return u16(response, 4) >= 1
    }

    fun query(name: String, type: Int, id: Int): ByteArray {
        require(type == TYPE_A || type == TYPE_AAAA)
        require(id in 0..0xffff)
        val out = ByteArrayOutputStream()
        out.write(id ushr 8)
        out.write(id)
        out.write(0x01) // standard query, recursion desired
        out.write(0x00)
        out.write(0x00)
        out.write(0x01) // QDCOUNT
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        name.split('.').forEach { label ->
            val bytes = label.toByteArray(StandardCharsets.US_ASCII)
            require(bytes.isNotEmpty() && bytes.size <= 63)
            out.write(bytes.size)
            out.write(bytes, 0, bytes.size)
        }
        out.write(0)
        out.write(type ushr 8)
        out.write(type)
        out.write(0x00)
        out.write(CLASS_IN)
        return out.toByteArray()
    }

    fun rcode(response: ByteArray, length: Int = response.size): Int {
        if (length < HEADER_BYTES) return -1
        return u16(response, 2) and 0x0f
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
}
