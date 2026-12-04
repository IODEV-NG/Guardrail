package com.guardrail.core.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpDeviceApiTest {

    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val keyId = "22222222-2222-4222-8222-222222222222"

    @Test
    fun `register sends the exact backend body with bearer auth and parses the response`() =
        runBlocking {
            var path = ""
            var body = ""
            var authorization = ""
            val server = server { exchange ->
                path = exchange.requestURI.path
                body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
                authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                respond(
                    exchange,
                    201,
                    """{"device_id":"$deviceId","key_id":"$keyId","algorithm":"ES256-DER","status":"active","protection_state":"unverified","enrolled_at":"2026-11-17T10:15:30Z"}""",
                )
            }
            try {
                val result = api(server).register(
                    "access-token",
                    DeviceRegisterRequest(
                        deviceName = "Pixel 8",
                        platform = "android",
                        osVersion = "15",
                        appVersion = "1.0.0",
                        enrollmentMode = "consumer",
                        algorithm = "ES256-DER",
                        publicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE",
                    ),
                )

                val response = (result as ApiResult.Success).value
                assertEquals("/api/v1/devices/register", path)
                assertEquals("Bearer access-token", authorization)
                assertEquals(deviceId, response.deviceId)
                assertEquals(keyId, response.keyId)
                assertEquals(
                    """{"device_name":"Pixel 8","platform":"android","os_version":"15","app_version":"1.0.0","enrollment_mode":"consumer","algorithm":"ES256-DER","public_key":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE"}""",
                    body,
                )
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun `duplicate key and device limit preserve their stable error codes`() = runBlocking {
        val server = server { exchange ->
            respond(
                exchange,
                409,
                """{"error":{"code":"device_limit_reached","message":"Limit reached"}}""",
            )
        }
        try {
            val result = api(server).register(
                "access-token",
                DeviceRegisterRequest("Pixel", "android", null, null, "consumer", "ES256-DER", "key"),
            )
            val failure = result as ApiResult.Failure
            assertEquals(409, failure.code)
            assertEquals("device_limit_reached", failure.errorCode)
            assertEquals("The request was not accepted.", failure.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `list and detail parse only contract fields and keep policy version`() = runBlocking {
        val server = server { exchange ->
            when (exchange.requestURI.path) {
                "/api/v1/devices" -> respond(
                    exchange,
                    200,
                    """{"devices":[${summaryJson(status = "active")}]}""",
                )
                "/api/v1/devices/$deviceId" -> respond(
                    exchange,
                    200,
                    """{${summaryFields(status = "active")},"key_id":"$keyId","algorithm":"ES256-DER","policy_version":9}""",
                )
                else -> respond(exchange, 404, """{"error":{"code":"device_not_found"}}""")
            }
        }
        try {
            val api = api(server)
            val list = api.list("access-token") as ApiResult.Success
            assertEquals(1, list.value.devices.size)
            assertEquals(deviceId, list.value.devices.single().deviceId)
            assertEquals("android", list.value.devices.single().platform)

            val detail = api.detail("access-token", deviceId) as ApiResult.Success
            assertEquals(9, detail.value.policyVersion)
            assertEquals(keyId, detail.value.keyId)
            assertEquals(deviceId, detail.value.summary.deviceId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `revoke accepts only 204 and refuses a malformed device id without a request`() =
        runBlocking {
            var calls = 0
            val server = server { exchange ->
                calls += 1
                respond(exchange, 204, "")
            }
            try {
                val api = api(server)
                val malformed = api.revoke("access-token", "../../accounts/me")
                assertEquals(0, calls)
                assertEquals(0, (malformed as ApiResult.Failure).code)

                assertTrue(api.revoke("access-token", deviceId) is ApiResult.Success)
                assertEquals(1, calls)
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun `malformed device response is rejected rather than partially trusted`() = runBlocking {
        val server = server { exchange ->
            respond(
                exchange,
                200,
                """{"devices":[${summaryJson(status = "active").replace(deviceId, "not-a-uuid")}]}""",
            )
        }
        try {
            val result = api(server).list("access-token")
            val failure = result as ApiResult.Failure
            assertEquals(0, failure.code)
            assertEquals("invalid_response", failure.errorCode)
        } finally {
            server.stop(0)
        }
    }

    private fun api(server: HttpServer) = HttpDeviceApi(
        baseUrl = "http://127.0.0.1:${server.address.port}",
        allowCleartext = true,
    )

    private fun summaryJson(status: String): String =
        """{${summaryFields(status = status)}}"""

    private fun summaryFields(status: String): String =
        """"device_id":"$deviceId","device_name":"Pixel 8","platform":"android","os_version":"15","app_version":"1.0.0","enrollment_mode":"consumer","status":"$status","protection_state":"unverified","last_heartbeat_at":null,"enrolled_at":"2026-11-17T10:15:30Z","revoked_at":null"""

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
