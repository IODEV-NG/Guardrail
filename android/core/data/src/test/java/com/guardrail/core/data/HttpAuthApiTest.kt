package com.guardrail.core.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpAuthApiTest {

    @Test
    fun `login sends the exact contract body and parses the token pair`() = runBlocking {
        var capturedPath = ""
        var capturedBody = ""
        val server = server { exchange ->
            capturedPath = exchange.requestURI.path
            capturedBody = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            respond(
                exchange,
                200,
                """{"access_token":"access","token_type":"bearer","expires_in":900,"refresh_token":"refresh"}""",
            )
        }
        try {
            val api = api(server)
            val result = api.login(LoginRequest("user@example.test", "p\"ass"))

            assertTrue(result is ApiResult.Success)
            assertEquals("/api/v1/auth/login", capturedPath)
            assertEquals(
                """{"email":"user@example.test","password":"p\"ass"}""",
                capturedBody,
            )
            val pair = (result as ApiResult.Success).value
            assertEquals("access", pair.accessToken)
            assertEquals(900, pair.expiresIn)
            assertEquals("refresh", pair.refreshToken)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `register accepts only the 202 accepted body and never creates tokens`() = runBlocking {
        val server = server { exchange ->
            respond(exchange, 202, """{"status":"accepted"}""")
        }
        try {
            val result = api(server).register(RegisterRequest("user@example.test", "password"))
            assertEquals(ApiResult.Success(RegisterResponse("accepted")), result)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `refresh failure retains the stable code and retry metadata`() = runBlocking {
        val server = server { exchange ->
            exchange.responseHeaders.add("Retry-After", "120")
            respond(exchange, 429, """{"error":{"code":"rate_limited","message":"Too many"}}""")
        }
        try {
            val result = api(server).refresh("refresh")
            val failure = result as ApiResult.Failure
            assertEquals(429, failure.code)
            assertEquals("rate_limited", failure.errorCode)
            assertEquals(120L, failure.retryAfterSeconds)
            assertEquals("The request was not accepted.", failure.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `login 401 keeps the backend error code without exposing its message`() = runBlocking {
        val server = server { exchange ->
            respond(
                exchange,
                401,
                """{"error":{"code":"authentication_failed","message":"Invalid email or password."}}""",
            )
        }
        try {
            val result = api(server).login(LoginRequest("user@example.test", "wrong"))
            val failure = result as ApiResult.Failure
            assertEquals(401, failure.code)
            assertEquals("authentication_failed", failure.errorCode)
            assertEquals("The request was not accepted.", failure.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `logout succeeds only for 204 and does not expose the token`() = runBlocking {
        var body = ""
        val server = server { exchange ->
            body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        try {
            val result = api(server).logout("refresh-secret")
            assertEquals(ApiResult.Success(Unit), result)
            assertEquals("""{"refresh_token":"refresh-secret"}""", body)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `malformed success body is rejected without using partial fields`() = runBlocking {
        val server = server { exchange ->
            respond(
                exchange,
                200,
                """{"access_token":"access","token_type":"bearer","expires_in":900}""",
            )
        }
        try {
            val result = api(server).login(LoginRequest("user@example.test", "password"))
            val failure = result as ApiResult.Failure
            assertEquals("invalid_response", failure.errorCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `redirects are not followed`() = runBlocking {
        var requests = 0
        val server = server { exchange ->
            requests++
            exchange.responseHeaders.add("Location", "/somewhere-else")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        try {
            val result = api(server).login(LoginRequest("user@example.test", "password"))
            assertEquals(302, (result as ApiResult.Failure).code)
            assertEquals(1, requests)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `cleartext is refused unless explicitly allowed for a local backend`() = runBlocking {
        val result = HttpAuthApi("http://127.0.0.1:1", allowCleartext = false)
            .login(LoginRequest("user@example.test", "password"))
        assertEquals("insecure_transport", (result as ApiResult.Failure).errorCode)
    }

    private fun api(server: HttpServer): HttpAuthApi =
        HttpAuthApi(
            baseUrl = "http://127.0.0.1:${server.address.port}",
            allowCleartext = true,
            connectTimeoutMillis = 2_000,
            readTimeoutMillis = 2_000,
        )

    private fun server(handler: (HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                try {
                    handler(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }

    private fun respond(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
