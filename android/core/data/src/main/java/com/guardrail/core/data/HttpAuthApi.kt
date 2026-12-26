package com.guardrail.core.data

/**
 * Dependency-free implementation of the auth routes.
 *
 * Transport and redaction rules live in [HttpApiClient]. This class only owns
 * auth request shapes and strict response parsing.
 */
class HttpAuthApi(
    baseUrl: String,
    allowCleartext: Boolean = false,
    connectTimeoutMillis: Int = 10_000,
    readTimeoutMillis: Int = 15_000,
) : AuthApi {

    private val client = HttpApiClient(
        baseUrl = baseUrl,
        allowCleartext = allowCleartext,
        connectTimeoutMillis = connectTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
    )

    override suspend fun register(request: RegisterRequest): ApiResult<RegisterResponse> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/register",
            body = """{"email":${Json.encodeString(request.email)},"password":${Json.encodeString(request.password)}}""",
            expectedStatuses = setOf(202),
        ) { json ->
            val root = json.asObject("response")
            val status = root.string("status")
            if (status != "accepted") throw JsonParseException("Unexpected registration status")
            RegisterResponse(status)
        }

    override suspend fun login(request: LoginRequest): ApiResult<TokenPairResponse> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/login",
            body = """{"email":${Json.encodeString(request.email)},"password":${Json.encodeString(request.password)}}""",
            expectedStatuses = setOf(200),
            parse = ::parseTokenPair,
        )

    override suspend fun refresh(refreshToken: String): ApiResult<TokenPairResponse> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/refresh",
            body = """{"refresh_token":${Json.encodeString(refreshToken)}}""",
            expectedStatuses = setOf(200),
            parse = ::parseTokenPair,
        )

    override suspend fun logout(refreshToken: String): ApiResult<Unit> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/logout",
            body = """{"refresh_token":${Json.encodeString(refreshToken)}}""",
            expectedStatuses = setOf(204),
        ) { Unit }

    override suspend fun requestPasswordReset(email: String): ApiResult<Unit> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/password-reset/request",
            body = """{"email":${Json.encodeString(email)}}""",
            expectedStatuses = setOf(202),
        ) { json ->
            val status = json.asObject("response").string("status")
            if (status != "accepted") throw JsonParseException("Unexpected reset status")
            Unit
        }

    override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequest): ApiResult<Unit> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/password-reset/confirm",
            body = """{"email":${Json.encodeString(request.email)},"code":${Json.encodeString(request.code)},"new_password":${Json.encodeString(request.newPassword)}}""",
            expectedStatuses = setOf(204),
        ) { Unit }

    override suspend fun deleteAccount(accessToken: String, password: String): ApiResult<Unit> =
        client.request(
            method = "POST",
            path = "/api/v1/auth/account/delete",
            body = """{"password":${Json.encodeString(password)}}""",
            bearerToken = accessToken,
            expectedStatuses = setOf(204),
        ) { Unit }

    private fun parseTokenPair(json: JsonValue): TokenPairResponse {
        val root = json.asObject("response")
        val accessToken = root.string("access_token")
        val tokenType = root.string("token_type")
        val expiresIn = root.number("expires_in")
        val refreshToken = root.string("refresh_token")

        if (!tokenType.equals("bearer", ignoreCase = true)) {
            throw JsonParseException("Unsupported token type")
        }
        if (accessToken.isBlank() || accessToken.length > 8192) {
            throw JsonParseException("Invalid access token")
        }
        if (expiresIn <= 0 || expiresIn > 86_400) {
            throw JsonParseException("Invalid token lifetime")
        }
        if (refreshToken.isBlank() || refreshToken.length > 512) {
            throw JsonParseException("Invalid refresh token")
        }
        return TokenPairResponse(
            accessToken = accessToken,
            tokenType = "bearer",
            expiresIn = expiresIn,
            refreshToken = refreshToken,
        )
    }

    private fun JsonValue.asObject(context: String): JsonValue.ObjectValue =
        this as? JsonValue.ObjectValue ?: throw JsonParseException("$context must be an object")

    private fun JsonValue.ObjectValue.string(key: String): String =
        (entries[key] as? JsonValue.StringValue)?.value
            ?: throw JsonParseException("Missing string: $key")

    private fun JsonValue.ObjectValue.number(key: String): Long =
        (entries[key] as? JsonValue.NumberValue)?.value
            ?: throw JsonParseException("Missing number: $key")
}
