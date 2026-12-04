package com.guardrail.core.data

import com.guardrail.core.model.ProtectionState
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpProtectionApiTest {

    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val keyId = "22222222-2222-4222-8222-222222222222"

    @Test
    fun `heartbeat sends exactly nine signed fields with bearer auth`() = runBlocking {
        var path = ""
        var body = ""
        var authorization = ""
        val server = server { exchange ->
            path = exchange.requestURI.path
            body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            respond(
                exchange,
                200,
                """{"device_id":"$deviceId","protection_state":"DEGRADED","policy_version":0,"sequence":42,"last_heartbeat_at":"2026-01-01T12:00:01Z","duplicate":false}""",
            )
        }
        try {
            val result = api(server).heartbeat("access-token", signed())

            val response = (result as ApiResult.Success).value
            assertEquals("/api/v1/protection/heartbeat", path)
            assertEquals("Bearer access-token", authorization)
            assertEquals(
                """{"device_id":"$deviceId","key_id":"$keyId","sequence":42,"timestamp":"2026-01-01T12:00:00Z","protection_state":"degraded","vpn_state":"connected","network_state":"online","policy_version":0,"signature":"c2lnbmF0dXJl"}""",
                body,
            )
            assertEquals(ProtectionState.DEGRADED, response.protectionState)
            assertEquals(42L, response.sequence)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `unknown response fields and lowercase server states fail closed`() = runBlocking {
        var response = ""
        val server = server { exchange ->
            respond(exchange, 200, response)
        }
        try {
            response =
                """{"device_id":"$deviceId","protection_state":"DEGRADED","policy_version":0,"sequence":42,"last_heartbeat_at":"2026-01-01T12:00:01Z","duplicate":false,"extra":true}"""
            var failure = api(server).heartbeat("access-token", signed()) as ApiResult.Failure
            assertEquals("invalid_response", failure.errorCode)

            response =
                """{"device_id":"$deviceId","protection_state":"degraded","policy_version":0,"sequence":42,"last_heartbeat_at":"2026-01-01T12:00:01Z","duplicate":false}"""
            failure = api(server).heartbeat("access-token", signed()) as ApiResult.Failure
            assertEquals("invalid_response", failure.errorCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `429 preserves retry after and 503 stays a temporary server failure`() = runBlocking {
        var status = 429
        var retryAfter: String? = "60"
        val server = server { exchange ->
            if (retryAfter != null) {
                exchange.responseHeaders.add("Retry-After", retryAfter)
            }
            val code = if (status == 429) "rate_limited" else "service_unavailable"
            respond(exchange, status, """{"error":{"code":"$code"}}""")
        }
        try {
            var failure = api(server).heartbeat("access-token", signed()) as ApiResult.Failure
            assertEquals(429, failure.code)
            assertEquals(60L, failure.retryAfterSeconds)

            status = 503
            retryAfter = null
            failure = api(server).heartbeat("access-token", signed()) as ApiResult.Failure
            assertEquals(503, failure.code)
            assertEquals("service_unavailable", failure.errorCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `status is bearer-authenticated and device scoped`() = runBlocking {
        var path = ""
        var query = ""
        var authorization = ""
        val server = server { exchange ->
            path = exchange.requestURI.path
            query = exchange.requestURI.query
            authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            respond(
                exchange,
                200,
                """{"device_id":"$deviceId","protection_state":"DEGRADED","last_heartbeat_at":"2026-01-01T12:00:01Z","heartbeat_age_seconds":5,"policy_version":0,"policy_version_latest":3,"evaluated_at":"2026-01-01T12:00:06Z"}""",
            )
        }
        try {
            val result = api(server).status("access-token", deviceId)
            assertTrue(result is ApiResult.Success)
            assertEquals("/api/v1/protection/status", path)
            assertEquals("device_id=$deviceId", query)
            assertEquals("Bearer access-token", authorization)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `malformed device id is refused without a request`() = runBlocking {
        var calls = 0
        val server = server { exchange ->
            calls += 1
            respond(exchange, 200, "")
        }
        try {
            val failure = api(server).status("access-token", "../../accounts") as ApiResult.Failure
            assertEquals(0, failure.code)
            assertEquals(0, calls)
        } finally {
            server.stop(0)
        }
    }

    private fun signed(): SignedHeartbeat {
        val payload = HeartbeatPayload.create(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 42,
            timestamp = "2026-01-01T12:00:00Z",
            protectionState = HeartbeatProtectionClaim.DEGRADED,
            vpnState = HeartbeatVpnState.CONNECTED,
            networkState = HeartbeatNetworkState.ONLINE,
            policyVersion = 0,
        )
        return SignedHeartbeat(payload, "c2lnbmF0dXJl")
    }

    private fun api(server: HttpServer) = HttpProtectionApi(
        baseUrl = "http://127.0.0.1:${server.address.port}",
        allowCleartext = true,
    )

    private fun server(handler: (HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> handler(exchange) }
            start()
        }

    private fun respond(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }
}
