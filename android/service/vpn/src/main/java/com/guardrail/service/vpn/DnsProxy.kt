package com.guardrail.service.vpn

import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

enum class DnsTransport {
    UDP,
    TCP,
}

fun interface DnsRule {
    fun shouldForward(question: DnsPacketCodec.Question): Boolean
}

/** M4 has no approved blocklist. Every valid A/AAAA query is forwarded. */
object PassThroughDnsRule : DnsRule {
    override fun shouldForward(question: DnsPacketCodec.Question): Boolean = true
}

/**
 * The verified-policy decision (M5.4). Returns true when the name must be
 * answered locally with NXDOMAIN. It sees the lowercase query name only, keeps
 * nothing, and must not log it.
 */
fun interface DnsBlockDecider {
    fun blocks(canonicalName: String): Boolean
}

/** No verified policy: nothing is blocked. */
object NoBlocking : DnsBlockDecider {
    override fun blocks(canonicalName: String): Boolean = false
}

/**
 * Bounded DNS processing. Parsing happens on the TUN reader; only valid
 * A/AAAA queries reach the small worker pool.
 */
class DnsProxy(
    private val upstream: DnsUpstream,
    private val resolvers: () -> List<InetSocketAddress>,
    private val rule: DnsRule = PassThroughDnsRule,
    private val onHealth: (Boolean) -> Unit,
    private val blocker: DnsBlockDecider = NoBlocking,
) {
    private val executor = ThreadPoolExecutor(
        CORE_WORKERS,
        MAX_WORKERS,
        30,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(QUEUE_CAPACITY),
        ThreadFactory { runnable ->
            Thread(runnable, "guardrail-dns").apply { isDaemon = true }
        },
        ThreadPoolExecutor.AbortPolicy(),
    )

    /**
     * Returns false when the packet is malformed, unsupported, disallowed, or
     * the bounded queue is full. A malformed client packet is not upstream
     * failure evidence and does not degrade protection.
     */
    fun submit(
        query: ByteArray,
        transport: DnsTransport,
        onResponse: (ByteArray) -> Unit,
    ): Boolean {
        val parsed = DnsPacketCodec.parseQuery(query)
        if (parsed !is DnsPacketCodec.ParseResult.Valid) return false
        if (!rule.shouldForward(parsed.question)) return false
        if (blocker.blocks(parsed.question.canonicalName)) {
            // Answered here: no upstream query, and not resolver health evidence.
            val outcome = DnsBlockResponse.nxdomain(query)
            if (outcome !is DnsBlockResponse.Outcome.Answer) return false
            onResponse(outcome.bytes)
            return true
        }
        try {
            executor.execute {
                val response = when (transport) {
                    DnsTransport.UDP -> upstream.exchangeUdp(query, resolvers())
                    DnsTransport.TCP -> upstream.exchangeTcp(query, resolvers())
                }
                if (response != null &&
                    DnsPacketCodec.isResponseFor(query, response, response.size)
                ) {
                    onHealth(true)
                    onResponse(response)
                } else {
                    onHealth(false)
                }
            }
            return true
        } catch (_: RejectedExecutionException) {
            onHealth(false)
            return false
        }
    }

    fun close() {
        executor.shutdownNow()
    }

    private companion object {
        const val CORE_WORKERS = 2
        const val MAX_WORKERS = 4
        const val QUEUE_CAPACITY = 64
    }
}
