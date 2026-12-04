package com.guardrail.service.vpn

/** Parsed IPv4/IPv6 UDP or TCP packet from the TUN descriptor. */
data class IpDatagram(
    val version: Int,
    val sourceAddress: ByteArray,
    val destinationAddress: ByteArray,
    val protocol: Int,
    val sourcePort: Int,
    val destinationPort: Int,
    val payload: ByteArray,
    val tcp: TcpHeader?,
) {
    val isIpv6: Boolean get() = version == 6
}

data class TcpHeader(
    val sequence: Long,
    val acknowledgement: Long,
    val flags: Int,
) {
    val isSyn: Boolean get() = flags and 0x02 != 0
    val isAck: Boolean get() = flags and 0x10 != 0
    val isFin: Boolean get() = flags and 0x01 != 0
    val isRst: Boolean get() = flags and 0x04 != 0
}

data class IpTuple(
    val version: Int,
    val clientAddress: ByteArray,
    val serverAddress: ByteArray,
    val clientPort: Int,
    val serverPort: Int = 53,
) {
    val isIpv6: Boolean get() = version == 6
}

object IpPacketCodec {
    const val PROTOCOL_TCP = 6
    const val PROTOCOL_UDP = 17

    fun parse(packet: ByteArray, length: Int): IpDatagram? {
        if (length < 1) return null
        return when ((packet[0].toInt() ushr 4) and 0x0f) {
            4 -> parseIpv4(packet, length)
            6 -> parseIpv6(packet, length)
            else -> null
        }
    }

    private fun parseIpv4(packet: ByteArray, length: Int): IpDatagram? {
        if (length < 20) return null
        val ihl = (packet[0].toInt() and 0x0f) * 4
        if (ihl < 20 || ihl > length) return null
        val total = u16(packet, 2)
        if (total < ihl || total > length) return null
        val flagsAndOffset = u16(packet, 6)
        if ((flagsAndOffset and 0x2000) != 0 || (flagsAndOffset and 0x1fff) != 0) return null
        val protocol = packet[9].toInt() and 0xff
        if (protocol != PROTOCOL_UDP && protocol != PROTOCOL_TCP) return null
        val source = packet.copyOfRange(12, 16)
        val destination = packet.copyOfRange(16, 20)
        return parseTransport(packet, 4, source, destination, protocol, ihl, total)
    }

    private fun parseIpv6(packet: ByteArray, length: Int): IpDatagram? {
        if (length < 40) return null
        val payloadLength = u16(packet, 4)
        if (payloadLength == 0) return null
        val end = 40 + payloadLength
        if (end > length) return null
        val nextHeader = packet[6].toInt() and 0xff
        if (nextHeader != PROTOCOL_UDP && nextHeader != PROTOCOL_TCP) return null
        val source = packet.copyOfRange(8, 24)
        val destination = packet.copyOfRange(24, 40)
        return parseTransport(packet, 6, source, destination, nextHeader, 40, end)
    }

    private fun parseTransport(
        packet: ByteArray,
        version: Int,
        source: ByteArray,
        destination: ByteArray,
        protocol: Int,
        offset: Int,
        end: Int,
    ): IpDatagram? {
        if (protocol == PROTOCOL_UDP) {
            if (offset + 8 > end) return null
            val udpLength = u16(packet, offset + 4)
            if (udpLength < 8 || offset + udpLength > end) return null
            val payload = packet.copyOfRange(offset + 8, offset + udpLength)
            return IpDatagram(
                version = version,
                sourceAddress = source,
                destinationAddress = destination,
                protocol = protocol,
                sourcePort = u16(packet, offset),
                destinationPort = u16(packet, offset + 2),
                payload = payload,
                tcp = null,
            )
        }
        if (offset + 20 > end) return null
        val tcpHeaderLength = ((packet[offset + 12].toInt() ushr 4) and 0x0f) * 4
        if (tcpHeaderLength < 20 || offset + tcpHeaderLength > end) return null
        val payload = packet.copyOfRange(offset + tcpHeaderLength, end)
        return IpDatagram(
            version = version,
            sourceAddress = source,
            destinationAddress = destination,
            protocol = protocol,
            sourcePort = u16(packet, offset),
            destinationPort = u16(packet, offset + 2),
            payload = payload,
            tcp = TcpHeader(
                sequence = u32(packet, offset + 4),
                acknowledgement = u32(packet, offset + 8),
                flags = packet[offset + 13].toInt() and 0xff,
            ),
        )
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xff) shl 24) or
            ((data[offset + 1].toLong() and 0xff) shl 16) or
            ((data[offset + 2].toLong() and 0xff) shl 8) or
            (data[offset + 3].toLong() and 0xff)
}

object IpPacketWriter {
    fun udpResponse(request: IpDatagram, dnsResponse: ByteArray): ByteArray? {
        if (dnsResponse.size > DnsPacketCodec.MAX_MESSAGE_BYTES) return null
        return if (request.isIpv6) {
            ipv6Udp(request, dnsResponse)
        } else {
            ipv4Udp(request, dnsResponse)
        }
    }

    fun tcpResponse(
        tuple: IpTuple,
        flags: Int,
        sequence: Long,
        acknowledgement: Long,
        payload: ByteArray,
    ): ByteArray {
        return if (tuple.isIpv6) {
            ipv6Tcp(tuple, flags, sequence, acknowledgement, payload)
        } else {
            ipv4Tcp(tuple, flags, sequence, acknowledgement, payload)
        }
    }

    private fun ipv4Udp(request: IpDatagram, dns: ByteArray): ByteArray {
        val total = 20 + 8 + dns.size
        val out = ByteArray(total)
        out[0] = 0x45
        putU16(out, 2, total)
        putU16(out, 6, 0x4000)
        out[8] = 64
        out[9] = IpPacketCodec.PROTOCOL_UDP.toByte()
        System.arraycopy(request.destinationAddress, 0, out, 12, 4)
        System.arraycopy(request.sourceAddress, 0, out, 16, 4)
        putU16(out, 10, checksum(out, 0, 20))
        val udp = 20
        putU16(out, udp, 53)
        putU16(out, udp + 2, request.sourcePort)
        putU16(out, udp + 4, 8 + dns.size)
        System.arraycopy(dns, 0, out, udp + 8, dns.size)
        val pseudo = ipv4Pseudo(out, 12, 16, IpPacketCodec.PROTOCOL_UDP, 8 + dns.size)
        var value = transportChecksum(out, udp, 8 + dns.size, pseudo)
        if (value == 0) value = 0xffff
        putU16(out, udp + 6, value)
        return out
    }

    private fun ipv6Udp(request: IpDatagram, dns: ByteArray): ByteArray {
        val udpLength = 8 + dns.size
        val out = ByteArray(40 + udpLength)
        out[0] = 0x60
        putU16(out, 4, udpLength)
        out[6] = IpPacketCodec.PROTOCOL_UDP.toByte()
        out[7] = 64
        System.arraycopy(request.destinationAddress, 0, out, 8, 16)
        System.arraycopy(request.sourceAddress, 0, out, 24, 16)
        val udp = 40
        putU16(out, udp, 53)
        putU16(out, udp + 2, request.sourcePort)
        putU16(out, udp + 4, udpLength)
        System.arraycopy(dns, 0, out, udp + 8, dns.size)
        val pseudo = ipv6Pseudo(out, IpPacketCodec.PROTOCOL_UDP, udpLength)
        var value = transportChecksum(out, udp, udpLength, pseudo)
        if (value == 0) value = 0xffff
        putU16(out, udp + 6, value)
        return out
    }

    private fun ipv4Tcp(
        tuple: IpTuple,
        flags: Int,
        sequence: Long,
        acknowledgement: Long,
        payload: ByteArray,
    ): ByteArray {
        val tcpLength = 20 + payload.size
        val total = 20 + tcpLength
        val out = ByteArray(total)
        out[0] = 0x45
        putU16(out, 2, total)
        putU16(out, 6, 0x4000)
        out[8] = 64
        out[9] = IpPacketCodec.PROTOCOL_TCP.toByte()
        System.arraycopy(tuple.serverAddress, 0, out, 12, 4)
        System.arraycopy(tuple.clientAddress, 0, out, 16, 4)
        putU16(out, 10, checksum(out, 0, 20))
        writeTcp(out, 20, tuple.clientPort, flags, sequence, acknowledgement, payload)
        val pseudo = ipv4Pseudo(out, 12, 16, IpPacketCodec.PROTOCOL_TCP, tcpLength)
        putU16(out, 36, transportChecksum(out, 20, tcpLength, pseudo))
        return out
    }

    private fun ipv6Tcp(
        tuple: IpTuple,
        flags: Int,
        sequence: Long,
        acknowledgement: Long,
        payload: ByteArray,
    ): ByteArray {
        val tcpLength = 20 + payload.size
        val out = ByteArray(40 + tcpLength)
        out[0] = 0x60
        putU16(out, 4, tcpLength)
        out[6] = IpPacketCodec.PROTOCOL_TCP.toByte()
        out[7] = 64
        System.arraycopy(tuple.serverAddress, 0, out, 8, 16)
        System.arraycopy(tuple.clientAddress, 0, out, 24, 16)
        writeTcp(out, 40, tuple.clientPort, flags, sequence, acknowledgement, payload)
        val pseudo = ipv6Pseudo(out, IpPacketCodec.PROTOCOL_TCP, tcpLength)
        putU16(out, 56, transportChecksum(out, 40, tcpLength, pseudo))
        return out
    }

    private fun writeTcp(
        out: ByteArray,
        offset: Int,
        clientPort: Int,
        flags: Int,
        sequence: Long,
        acknowledgement: Long,
        payload: ByteArray,
    ) {
        putU16(out, offset, 53)
        putU16(out, offset + 2, clientPort)
        putU32(out, offset + 4, sequence)
        putU32(out, offset + 8, acknowledgement)
        out[offset + 12] = 0x50
        out[offset + 13] = flags.toByte()
        putU16(out, offset + 14, 65535)
        System.arraycopy(payload, 0, out, offset + 20, payload.size)
    }

    private fun ipv4Pseudo(
        packet: ByteArray,
        sourceOffset: Int,
        destinationOffset: Int,
        protocol: Int,
        transportLength: Int,
    ): ByteArray {
        val pseudo = ByteArray(12)
        System.arraycopy(packet, sourceOffset, pseudo, 0, 4)
        System.arraycopy(packet, destinationOffset, pseudo, 4, 4)
        pseudo[9] = protocol.toByte()
        putU16(pseudo, 10, transportLength)
        return pseudo
    }

    private fun ipv6Pseudo(packet: ByteArray, protocol: Int, transportLength: Int): ByteArray {
        val pseudo = ByteArray(40)
        System.arraycopy(packet, 8, pseudo, 0, 16)
        System.arraycopy(packet, 24, pseudo, 16, 16)
        putU32(pseudo, 32, transportLength.toLong())
        pseudo[39] = protocol.toByte()
        return pseudo
    }

    private fun transportChecksum(
        packet: ByteArray,
        offset: Int,
        length: Int,
        pseudo: ByteArray,
    ): Int {
        var sum = 0L
        var i = 0
        while (i < pseudo.size) {
            sum += ((pseudo[i].toInt() and 0xff) shl 8) or (pseudo[i + 1].toInt() and 0xff)
            i += 2
        }
        i = 0
        while (i < length) {
            val high = packet[offset + i].toInt() and 0xff
            val low = if (i + 1 < length) packet[offset + i + 1].toInt() and 0xff else 0
            sum += (high shl 8) or low
            i += 2
        }
        return finishChecksum(sum)
    }

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = 0
        while (i < length) {
            val high = data[offset + i].toInt() and 0xff
            val low = if (i + 1 < length) data[offset + i + 1].toInt() and 0xff else 0
            sum += (high shl 8) or low
            i += 2
        }
        return finishChecksum(sum)
    }

    private fun finishChecksum(initial: Long): Int {
        var sum = initial
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xffff) + (sum ushr 16)
        }
        return (sum.inv() and 0xffff).toInt()
    }

    private fun putU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }

    private fun putU32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }
}
