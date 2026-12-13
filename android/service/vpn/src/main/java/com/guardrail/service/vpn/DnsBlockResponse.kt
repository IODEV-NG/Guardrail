package com.guardrail.service.vpn

/**
 * Synthetic answers for blocked A/AAAA names (M5.1-dns-enforcement-boundaries).
 *
 * A blocked query gets NXDOMAIN with the query's ID and its question copied
 * byte for byte: QR=1, AA=0, TC=0, RD and CD copied, RA=1, AD=0, AN=NS=0. If the
 * query carried an EDNS OPT record the answer carries a minimal one back (UDP
 * size max(512, min(requested, 1232)), DO=0). An OPT version above 0 gets
 * BADVERS instead of a block decision; a malformed or repeated OPT gets
 * FORMERR. Nothing is sent upstream for a blocked name.
 */
object DnsBlockResponse {
    const val RCODE_FORMERR = 1
    const val RCODE_NXDOMAIN = 3
    /** Extended RCODE 16: high bits (1) go in the OPT TTL, low bits (0) in the header. */
    const val EXTENDED_BADVERS = 16
    const val MAX_EDNS_UDP = 1232
    private const val TYPE_OPT = 41
    private const val HEADER_BYTES = 12

    sealed interface Outcome {
        class Answer(val bytes: ByteArray, val rcode: Int) : Outcome
        /** Not a query we answer; drop it. */
        data object Drop : Outcome
    }

    fun nxdomain(query: ByteArray, length: Int = query.size): Outcome {
        if (length < HEADER_BYTES || length > DnsPacketCodec.MAX_MESSAGE_BYTES) return Outcome.Drop
        val questionEnd = questionEnd(query, length) ?: return Outcome.Drop
        val anCount = u16(query, 6)
        val nsCount = u16(query, 8)
        val arCount = u16(query, 10)
        if (anCount != 0 || nsCount != 0) return Outcome.Answer(build(query, questionEnd, RCODE_FORMERR, null), RCODE_FORMERR)

        var cursor = questionEnd
        var opt: Opt? = null
        repeat(arCount) {
            val record = readRecord(query, cursor, length)
                ?: return Outcome.Answer(build(query, questionEnd, RCODE_FORMERR, null), RCODE_FORMERR)
            if (record.type == TYPE_OPT) {
                if (opt != null || !record.rootName) {
                    return Outcome.Answer(build(query, questionEnd, RCODE_FORMERR, null), RCODE_FORMERR)
                }
                opt = Opt(udpSize = record.klass, version = (record.ttl ushr 16).toInt() and 0xFF)
            }
            cursor = record.end
        }
        if (cursor != length) return Outcome.Answer(build(query, questionEnd, RCODE_FORMERR, null), RCODE_FORMERR)

        val requested = opt
        if (requested != null && requested.version > 0) {
            return Outcome.Answer(build(query, questionEnd, EXTENDED_BADVERS, requested), EXTENDED_BADVERS)
        }
        return Outcome.Answer(build(query, questionEnd, RCODE_NXDOMAIN, requested), RCODE_NXDOMAIN)
    }

    private class Opt(val udpSize: Int, val version: Int)

    private class Record(val type: Int, val klass: Int, val ttl: Long, val rootName: Boolean, val end: Int)

    private fun build(query: ByteArray, questionEnd: Int, rcode: Int, opt: Opt?): ByteArray {
        val questionBytes = questionEnd - HEADER_BYTES
        val out = ByteArray(HEADER_BYTES + questionBytes + if (opt != null) 11 else 0)
        out[0] = query[0]
        out[1] = query[1]
        val queryFlags = u16(query, 2)
        val rd = queryFlags and 0x0100
        val cd = queryFlags and 0x0010
        val flags = 0x8000 or rd or 0x0080 or cd or (rcode and 0x0F)
        out[2] = (flags ushr 8).toByte()
        out[3] = flags.toByte()
        out[5] = 1 // QDCOUNT
        if (opt != null) out[11] = 1 // ARCOUNT
        System.arraycopy(query, HEADER_BYTES, out, HEADER_BYTES, questionBytes)
        if (opt != null) {
            var at = HEADER_BYTES + questionBytes
            out[at++] = 0 // root name
            out[at++] = 0
            out[at++] = TYPE_OPT.toByte()
            val size = maxOf(512, minOf(opt.udpSize, MAX_EDNS_UDP))
            out[at++] = (size ushr 8).toByte()
            out[at++] = size.toByte()
            out[at++] = (rcode ushr 4).toByte() // extended RCODE high bits
            out[at++] = 0 // EDNS version 0
            out[at++] = 0 // DO=0, Z=0
            out[at++] = 0
            out[at++] = 0 // RDLENGTH 0
            out[at] = 0
        }
        return out
    }

    /** End offset of the single question, or null if it cannot be read. */
    private fun questionEnd(packet: ByteArray, length: Int): Int? {
        if (u16(packet, 4) != 1) return null
        var cursor = HEADER_BYTES
        while (true) {
            if (cursor >= length) return null
            val labelLength = packet[cursor].toInt() and 0xFF
            cursor++
            if (labelLength == 0) break
            if (labelLength > 63) return null
            cursor += labelLength
        }
        return if (cursor + 4 <= length) cursor + 4 else null
    }

    private fun readRecord(packet: ByteArray, start: Int, length: Int): Record? {
        if (start >= length) return null
        // Additional-record names in a query: only the root name or a pointer.
        val first = packet[start].toInt() and 0xFF
        val nameEnd = when {
            first == 0 -> start + 1
            (first and 0xC0) == 0xC0 -> start + 2
            else -> return null
        }
        if (nameEnd + 10 > length) return null
        val type = u16(packet, nameEnd)
        val klass = u16(packet, nameEnd + 2)
        val ttl = (u16(packet, nameEnd + 4).toLong() shl 16) or u16(packet, nameEnd + 6).toLong()
        val rdLength = u16(packet, nameEnd + 8)
        val end = nameEnd + 10 + rdLength
        if (end > length) return null
        return Record(type, klass, ttl, first == 0, end)
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
}
