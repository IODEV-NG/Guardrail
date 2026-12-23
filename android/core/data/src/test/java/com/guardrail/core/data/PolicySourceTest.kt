package com.guardrail.core.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicySourceTest {
    private val deviceId = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"

    // ---- HttpProtectionApi.policy -------------------------------------------------------

    @Test
    fun `200 returns the raw body and the validator, with device id and bearer token`() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val server = server { exchange ->
            seen += exchange.requestURI.toString()
            seen += exchange.requestHeaders.getFirst("Authorization").orEmpty()
            seen += exchange.requestHeaders.getFirst("If-None-Match") ?: "<none>"
            exchange.responseHeaders.add("ETag", "\"abc\"")
            respond(exchange, 200, """{"policy_version":7}""")
        }
        try {
            val result = api(server).policy("token-1", deviceId.uppercase(), etag = null)
            val document = (result as ApiResult.Success).value as PolicyFetch.Document
            assertArrayEquals("""{"policy_version":7}""".toByteArray(), document.body)
            assertEquals("\"abc\"", document.etag)
            assertEquals(listOf("/api/v1/protection/policy?device_id=$deviceId", "Bearer token-1", "<none>"), seen)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `validator is sent and 304 is not modified`() = runBlocking {
        val sent = CopyOnWriteArrayList<String?>()
        val server = server { exchange ->
            sent += exchange.requestHeaders.getFirst("If-None-Match")
            exchange.sendResponseHeaders(304, -1)
            exchange.close()
        }
        try {
            val result = api(server).policy("t", deviceId, etag = "\"abc\"")
            assertEquals(PolicyFetch.NotModified, (result as ApiResult.Success).value)
            assertEquals(listOf<String?>("\"abc\""), sent)
            // Without a validator a 304 is not an accepted status.
            val unexpected = api(server).policy("t", deviceId, etag = null)
            assertEquals(304, (unexpected as ApiResult.Failure).code)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `errors keep only the status, stable code and retry-after`() = runBlocking {
        val server = server { exchange ->
            exchange.responseHeaders.add("Retry-After", "120")
            respond(exchange, 429, """{"error":{"code":"rate_limited","message":"secret detail"}}""")
        }
        try {
            val failure = api(server).policy("t", deviceId, null) as ApiResult.Failure
            assertEquals(429, failure.code)
            assertEquals("rate_limited", failure.errorCode)
            assertEquals(120L, failure.retryAfterSeconds)
            assertTrue("secret" !in failure.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `redirects are not followed`() = runBlocking {
        val server = server { exchange ->
            exchange.responseHeaders.add("Location", "https://elsewhere.example.invalid/")
            respond(exchange, 302, "")
        }
        try {
            assertEquals(302, (api(server).policy("t", deviceId, null) as ApiResult.Failure).code)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `body over the size limit is a network failure, not a document`() = runBlocking {
        val server = server { exchange -> respond(exchange, 200, "x".repeat(70 * 1024)) }
        try {
            val failure = api(server).policy("t", deviceId, null) as ApiResult.Failure
            assertEquals(0, failure.code)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `bad device id and unconfigured backend never send a request`() = runBlocking {
        val bad = HttpProtectionApi("https://api.example.invalid").policy("t", "not-a-uuid", null)
        assertEquals("invalid_response", (bad as ApiResult.Failure).errorCode)
        val none = HttpProtectionApi("").policy("t", deviceId, null)
        assertEquals("backend_not_configured", (none as ApiResult.Failure).errorCode)
        val clear = HttpProtectionApi("http://api.example.invalid").policy("t", deviceId, null)
        assertEquals("insecure_transport", (clear as ApiResult.Failure).errorCode)
    }

    // ---- ApiPolicySource classification ------------------------------------------------

    @Test
    fun `source maps documents, not modified and failures`() = runBlocking {
        val api = ScriptedPolicyApi()
        val source = ApiPolicySource(api, PassThroughSessions(), FixedIdentityStore(active()))

        api.next = ApiResult.Success(PolicyFetch.Document(byteArrayOf(1), "\"e\""))
        val document = source.fetch("\"old\"") as PolicySourceResult.Document
        assertEquals("\"e\"", document.etag)
        assertEquals(listOf<String?>("\"old\""), api.etags)
        assertEquals(listOf(deviceId), api.devices)

        api.next = ApiResult.Success(PolicyFetch.NotModified)
        assertEquals(PolicySourceResult.NotModified, source.fetch("\"e\""))

        val cases = listOf(
            failure(0, "network_error") to PolicySourceResult.Retry("network_error"),
            failure(0, "invalid_response") to PolicySourceResult.Retry("invalid_response"),
            failure(0, "backend_not_configured") to PolicySourceResult.Stop("backend_not_configured"),
            failure(0, "insecure_transport") to PolicySourceResult.Stop("insecure_transport"),
            failure(0, "not_supported") to PolicySourceResult.Stop("not_supported"),
            failure(401, "invalid_token") to PolicySourceResult.Stop("session_required"),
            failure(403, "account_disabled") to PolicySourceResult.Stop("account_disabled"),
            failure(403, null) to PolicySourceResult.Stop("forbidden"),
            failure(404, "device_revoked") to PolicySourceResult.Stop("device_revoked"),
            failure(404, "device_not_found") to PolicySourceResult.Stop("device_not_found"),
            failure(429, "rate_limited", 30) to PolicySourceResult.Retry("rate_limited", 30),
            failure(503, null, 10) to PolicySourceResult.Retry("server_error", 10),
            failure(500, null) to PolicySourceResult.Retry("server_error", null),
            failure(304, null) to PolicySourceResult.Retry("http_304"),
        )
        for ((given, expected) in cases) {
            api.next = given
            assertEquals("$given", expected, source.fetch(null))
        }
    }

    @Test
    fun `source waits for enrolment and stops for a revoked device without calling the backend`() = runBlocking {
        val api = ScriptedPolicyApi()
        assertEquals(
            PolicySourceResult.Retry("no_device"),
            ApiPolicySource(api, PassThroughSessions(), FixedIdentityStore(null)).fetch(null),
        )
        assertEquals(
            PolicySourceResult.Retry("no_device"),
            ApiPolicySource(api, PassThroughSessions(), FixedIdentityStore(active().copy(pending = true))).fetch(null),
        )
        assertEquals(
            PolicySourceResult.Stop("device_revoked"),
            ApiPolicySource(
                api,
                PassThroughSessions(),
                FixedIdentityStore(active().copy(status = StoredDeviceStatus.REVOKED)),
            ).fetch(null),
        )
        assertTrue(api.devices.isEmpty())
    }

    @Test
    fun `default protection api has no policy route`() = runBlocking {
        val legacy = object : ProtectionApi {
            override suspend fun heartbeat(accessToken: String, heartbeat: SignedHeartbeat) =
                throw UnsupportedOperationException()
            override suspend fun status(accessToken: String, deviceId: String) =
                throw UnsupportedOperationException()
        }
        assertEquals("not_supported", (legacy.policy("t", deviceId, null) as ApiResult.Failure).errorCode)
    }

    // ---- helpers ------------------------------------------------------------------------

    private fun active() = StoredDeviceIdentity(
        deviceId = deviceId,
        keyId = "key-1",
        ownerHash = "owner",
        status = StoredDeviceStatus.ACTIVE,
    )

    private fun failure(code: Int, errorCode: String?, retryAfter: Long? = null) =
        ApiResult.Failure(code, "The request was not accepted.", errorCode, retryAfter)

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
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }
}

private class ScriptedPolicyApi : ProtectionApi {
    var next: ApiResult<PolicyFetch> = ApiResult.Failure(0, "unset", "network_error")
    val etags = CopyOnWriteArrayList<String?>()
    val devices = CopyOnWriteArrayList<String>()

    override suspend fun heartbeat(accessToken: String, heartbeat: SignedHeartbeat) =
        throw UnsupportedOperationException()

    override suspend fun status(accessToken: String, deviceId: String) =
        throw UnsupportedOperationException()

    override suspend fun policy(accessToken: String, deviceId: String, etag: String?): ApiResult<PolicyFetch> {
        devices += deviceId
        etags += etag
        return next
    }
}

private class FixedIdentityStore(private val identity: StoredDeviceIdentity?) : DeviceIdentityStore {
    override fun read() = identity
    override fun write(identity: StoredDeviceIdentity) = throw UnsupportedOperationException()
    override fun clear() = throw UnsupportedOperationException()
}

private class PassThroughSessions : AuthSessionManager {
    override val state = MutableStateFlow<AuthSessionState>(AuthSessionState.SignedIn("person@example.test"))
    override suspend fun restore(): AuthResult = throw UnsupportedOperationException()
    override suspend fun register(email: String, password: String): AuthResult = throw UnsupportedOperationException()
    override suspend fun login(email: String, password: String): AuthResult = throw UnsupportedOperationException()
    override suspend fun logout(): LogoutResult = throw UnsupportedOperationException()
    override suspend fun acknowledgeSessionEnd() = throw UnsupportedOperationException()
    override suspend fun <T> authorized(request: suspend (accessToken: String) -> ApiResult<T>): ApiResult<T> =
        request("access-token")
}
