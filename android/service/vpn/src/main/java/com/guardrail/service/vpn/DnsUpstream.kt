package com.guardrail.service.vpn

import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

fun interface DatagramProtector {
    fun protect(socket: DatagramSocket): Boolean
}

fun interface StreamProtector {
    fun protect(socket: Socket): Boolean
}

/**
 * Bounded UDP/TCP DNS transport. Every socket is protected before it is
 * connected so upstream traffic cannot re-enter this service's TUN.
 */
class DnsUpstream(
    private val datagramProtector: DatagramProtector,
    private val streamProtector: StreamProtector,
    private val timeoutMillis: Int = 2_000,
) {
    fun exchangeUdp(query: ByteArray, servers: List<InetSocketAddress>): ByteArray? {
        for (server in servers.take(MAX_SERVERS)) {
            if (server.isUnresolved) continue
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                if (!datagramProtector.protect(socket)) continue
                socket.soTimeout = timeoutMillis
                socket.connect(server)
                socket.send(DatagramPacket(query, query.size))
                val buffer = ByteArray(DnsPacketCodec.MAX_MESSAGE_BYTES)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                if (response.length < 12) continue
                return response.data.copyOfRange(response.offset, response.offset + response.length)
            } catch (_: Exception) {
                // Try the next configured resolver. No failure detail is logged.
            } finally {
                socket?.close()
            }
        }
        return null
    }

    fun exchangeTcp(query: ByteArray, servers: List<InetSocketAddress>): ByteArray? {
        if (query.size > DnsPacketCodec.MAX_MESSAGE_BYTES) return null
        for (server in servers.take(MAX_SERVERS)) {
            if (server.isUnresolved) continue
            var socket: Socket? = null
            try {
                socket = Socket()
                // A fresh Java Socket has no file descriptor until it is bound,
                // and VpnService.protect(Socket) cannot protect it until then.
                val wildcard = InetAddress.getByName(
                    if (server.address is Inet6Address) "::" else "0.0.0.0",
                )
                socket.bind(InetSocketAddress(wildcard, 0))
                if (!streamProtector.protect(socket)) continue
                socket.connect(server, timeoutMillis)
                socket.soTimeout = timeoutMillis
                val output = socket.getOutputStream()
                output.write((query.size ushr 8) and 0xff)
                output.write(query.size and 0xff)
                output.write(query)
                output.flush()
                val input = DataInputStream(socket.getInputStream())
                val high = input.readUnsignedByte()
                val low = input.readUnsignedByte()
                val length = (high shl 8) or low
                if (length < 12 || length > DnsPacketCodec.MAX_MESSAGE_BYTES) continue
                val response = ByteArray(length)
                input.readFully(response)
                return response
            } catch (_: Exception) {
                // Try the next configured resolver. No failure detail is logged.
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                    // Best effort.
                }
            }
        }
        return null
    }

    private companion object {
        const val MAX_SERVERS = 4
    }
}
