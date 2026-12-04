package com.guardrail.core.data

/**
 * A refresh session is the only credential persisted by the client. The access
 * token is deliberately absent: it lives in repository memory only.
 */
data class StoredSession(
    val email: String,
    val refreshToken: String,
)

/**
 * Persistence boundary for the rotating refresh token.
 *
 * Implementations must make [saveSession] atomic and must not leave partial
 * ciphertext behind. A read failure caused by key invalidation or corrupt
 * ciphertext is surfaced as [SessionStorageException] rather than treated as
 * "no session": silently creating a replacement session would hide a security
 * event.
 */
interface SessionStore {
    @Throws(SessionStorageException::class)
    fun readSession(): StoredSession?

    @Throws(SessionStorageException::class)
    fun saveSession(session: StoredSession)

    @Throws(SessionStorageException::class)
    fun clearSession()
}

class SessionStorageException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Test/demo implementation. It stores only what the production interface stores. */
class InMemorySessionStore(
    initial: StoredSession? = null,
) : SessionStore {
    private var session: StoredSession? = initial

    override fun readSession(): StoredSession? = session

    override fun saveSession(session: StoredSession) {
        this.session = session
    }

    override fun clearSession() {
        session = null
    }
}
