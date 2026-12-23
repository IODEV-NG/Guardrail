package com.guardrail.core.data

import com.guardrail.core.policy.FetchResult
import com.guardrail.core.policy.Json
import com.guardrail.core.policy.PolicyArtifactVerifier
import com.guardrail.core.policy.PolicyClock
import com.guardrail.core.policy.PolicyFormat
import com.guardrail.core.policy.PolicyKeyring
import com.guardrail.core.policy.PolicyRuntime
import com.guardrail.core.policy.PolicyStore
import com.guardrail.core.policy.StrictJson
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class UpdaterTestClock(var wall: Long) : PolicyClock {
    var elapsed = 1_000_000L
    override fun wallSeconds() = wall
    override fun elapsedMillis() = elapsed
    override fun bootId() = "boot-1"
}

/** The synthetic signed corpus written by the backend producer (test keys only). */
private object Corpus {
    fun bytes(name: String): ByteArray =
        requireNotNull(Corpus::class.java.getResourceAsStream("/grdpol/$name")) { "missing $name" }.use { it.readBytes() }

    private val vectors by lazy { (StrictJson.parse(bytes("vectors.json")) as Json.Obj).fields }
    private val valid by lazy { (vectors.getValue("valid") as Json.Obj).fields }

    val keyring: PolicyKeyring by lazy { PolicyKeyring.parse(bytes("keyring.json")) }
    val verifyAt: Long by lazy { PolicyFormat.parseTimestamp((vectors.getValue("verify_at") as Json.Str).value)!! }
    val descriptor: String by lazy { String(StrictJson.canonicalize(valid.getValue("descriptor"))) }
    const val HOST = "artifacts.example.invalid"
}

class PolicyUpdaterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val clock = UpdaterTestClock(Corpus.verifyAt)
    private var artifact: FetchResult = FetchResult.Success(Corpus.bytes("valid.grdpol"))
    private val artifactFetches = CopyOnWriteArrayList<String>()
    private val answers = ArrayDeque<PolicySourceResult>()
    private val sentEtags = CopyOnWriteArrayList<String?>()
    private val events = CopyOnWriteArrayList<Pair<PolicyRefreshOutcome, String?>>()
    private var installs = 0

    private val timing = PolicyUpdateTiming(
        cadenceMillis = 6 * 3_600_000L,
        jitterMillis = 0,
        staleCadenceMillis = 900_000L,
        retryBackoffMillis = listOf(60_000L, 300_000L, 900_000L, 3_600_000L),
        maxRetryAfterMillis = 6 * 3_600_000L,
    )

    private fun runtime(dir: File = temp.root) = PolicyRuntime(
        store = PolicyStore(File(dir, "policy"), PolicyArtifactVerifier(Corpus.keyring)),
        fetcher = { descriptor, _ -> artifactFetches += descriptor.url; artifact },
        clock = clock,
    ).also { it.start() }

    private fun updater(runtime: PolicyRuntime, timing: PolicyUpdateTiming = this.timing) = PolicyUpdater(
        source = { etag ->
            sentEtags += etag
            synchronized(answers) { answers.removeFirstOrNull() } ?: PolicySourceResult.Retry("no_answer_scripted")
        },
        runtime = runtime,
        allowedHosts = setOf(Corpus.HOST),
        timing = timing,
        onInstalled = { installs += 1 },
        onEvent = { outcome, reason -> events += outcome to reason },
        ioDispatcher = Dispatchers.Unconfined,
        random = Random(1),
    )

    private fun document(
        version: Long = 7,
        descriptor: String? = Corpus.descriptor,
        etag: String? = "\"etag-$version\"",
    ): PolicySourceResult.Document {
        val artifactField = descriptor?.let { ""","artifact":$it""" } ?: ""
        val body = """{"policy_version":$version,"adult_content":"block","adult_ads":"block",""" +
            """"safe_search":true,"updated_at":"2026-12-01T00:00:00Z"$artifactField}"""
        return PolicySourceResult.Document(body.toByteArray(), etag)
    }

    private fun answer(vararg results: PolicySourceResult) = synchronized(answers) { answers.addAll(results) }

    @Test
    fun `first document installs the signed policy and schedules the normal check`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document())

        val result = updater.refreshOnce()

        assertEquals(PolicyRefreshOutcome.INSTALLED, result.outcome)
        assertEquals(timing.cadenceMillis, result.nextDelayMillis)
        assertEquals(1, installs)
        assertTrue(runtime.decide("x.adult.example.test").blocked)
        assertTrue(runtime.evidence().policyVerified)
        assertEquals(listOf<String?>(null), sentEtags)
    }

    @Test
    fun `applied validator is reused and a 304 keeps the active policy`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(), PolicySourceResult.NotModified)

        updater.refreshOnce()
        val second = updater.refreshOnce()

        assertEquals(PolicyRefreshOutcome.NOT_MODIFIED, second.outcome)
        assertEquals(timing.cadenceMillis, second.nextDelayMillis)
        assertEquals(listOf(null, "\"etag-7\""), sentEtags)
        assertEquals(1, artifactFetches.size)
        assertTrue(runtime.decide("x.adult.example.test").blocked)
    }

    @Test
    fun `same document again is unchanged with no second download`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(), document())

        updater.refreshOnce()
        val second = updater.refreshOnce()

        assertEquals(PolicyRefreshOutcome.UNCHANGED, second.outcome)
        assertEquals(1, artifactFetches.size)
        assertEquals(1, installs)
    }

    @Test
    fun `artifact unavailable keeps no validator and walks the backoff`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        artifact = FetchResult.RetryLater
        answer(document(), document(), document())

        val delays = List(3) { updater.refreshOnce() }

        assertTrue(delays.all { it.outcome == PolicyRefreshOutcome.RETRY_LATER })
        assertEquals(listOf(60_000L, 300_000L, 900_000L), delays.map { it.nextDelayMillis })
        // A failed install never earns a validator, so the next ask gets a full document.
        assertEquals(listOf<String?>(null, null, null), sentEtags)
        assertFalse(runtime.evidence().enforcing)
        assertEquals(0, installs)

        // Recovery resets the ladder.
        artifact = FetchResult.Success(Corpus.bytes("valid.grdpol"))
        answer(document(), PolicySourceResult.Retry("network_error"))
        assertEquals(PolicyRefreshOutcome.INSTALLED, updater.refreshOnce().outcome)
        assertEquals(60_000L, updater.refreshOnce().nextDelayMillis)
    }

    @Test
    fun `backoff stops growing at its last step`() = runBlocking {
        val updater = updater(runtime())
        repeat(6) { answer(PolicySourceResult.Retry("network_error")) }
        val delays = List(6) { updater.refreshOnce().nextDelayMillis }
        assertEquals(listOf(60_000L, 300_000L, 900_000L, 3_600_000L, 3_600_000L, 3_600_000L), delays)
    }

    @Test
    fun `retry-after is honoured but capped and never shorter than the backoff`() = runBlocking {
        val updater = updater(runtime())
        answer(
            PolicySourceResult.Retry("rate_limited", retryAfterSeconds = 600),
            PolicySourceResult.Retry("rate_limited", retryAfterSeconds = 86_400),
            PolicySourceResult.Retry("rate_limited", retryAfterSeconds = 1),
        )
        assertEquals(600_000L, updater.refreshOnce().nextDelayMillis)
        assertEquals(6 * 3_600_000L, updater.refreshOnce().nextDelayMillis)
        assertEquals(900_000L, updater.refreshOnce().nextDelayMillis)
    }

    @Test
    fun `a rejected artifact keeps the last known good policy enforcing`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document())
        updater.refreshOnce()

        // Version 8 whose artifact bytes do not match its descriptor.
        artifact = FetchResult.Success(Corpus.bytes("reject-bad-magic.grdpol"))
        val newer = Corpus.descriptor.replace(Regex("\"sha256\":\"[0-9a-f]{64}\""), "\"sha256\":\"${"1".repeat(64)}\"")
        answer(document(version = 8, descriptor = newer))
        val result = updater.refreshOnce()

        assertEquals(PolicyRefreshOutcome.REJECTED, result.outcome)
        assertEquals("artifact_rejected", result.reason)
        assertEquals(60_000L, result.nextDelayMillis)
        assertTrue(runtime.decide("x.adult.example.test").blocked)
        assertEquals(7L, runtime.evidence().policyVersion)
        // The validator from version 7 was dropped when version 8 arrived.
        answer(PolicySourceResult.Retry("network_error"))
        updater.refreshOnce()
        assertNull(sentEtags.last())
    }

    @Test
    fun `a malformed response or a host outside the allowlist is rejected without download`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        val otherHost = Corpus.descriptor.replace(Corpus.HOST, "evil.example.invalid")
        answer(
            PolicySourceResult.Document("{not json".toByteArray(), "\"x\""),
            document(descriptor = otherHost),
        )

        val malformed = updater.refreshOnce()
        val foreign = updater.refreshOnce()

        assertEquals(PolicyRefreshOutcome.REJECTED, malformed.outcome)
        assertTrue(malformed.reason!!.startsWith("response_"))
        assertEquals(PolicyRefreshOutcome.REJECTED, foreign.outcome)
        assertEquals("url_host", foreign.reason)
        assertTrue(artifactFetches.isEmpty())
        assertFalse(runtime.evidence().enforcing)
    }

    @Test
    fun `older version than accepted is ignored`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(), document(version = 6))
        updater.refreshOnce()
        val result = updater.refreshOnce()
        assertEquals(PolicyRefreshOutcome.DOWNGRADE_IGNORED, result.outcome)
        assertEquals(7L, runtime.evidence().policyVersion)
    }

    @Test
    fun `no artifact yet means pass-through and the shorter check`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(descriptor = null))
        val result = updater.refreshOnce()
        assertEquals(PolicyRefreshOutcome.UNCHANGED, result.outcome)
        assertEquals(timing.staleCadenceMillis, result.nextDelayMillis)
        assertFalse(runtime.decide("x.adult.example.test").blocked)
    }

    @Test
    fun `an expired active policy keeps blocking and is checked on the shorter cadence`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(), PolicySourceResult.NotModified)
        updater.refreshOnce()
        clock.wall += 7 * 86_400L
        clock.elapsed += 7 * 86_400_000L
        val result = updater.refreshOnce()
        assertEquals(timing.staleCadenceMillis, result.nextDelayMillis)
        assertTrue(runtime.decide("x.adult.example.test").blocked)
        assertFalse(runtime.evidence().policyVerified)
    }

    @Test
    fun `a 304 to a request without a validator is not trusted`() = runBlocking {
        val updater = updater(runtime())
        answer(PolicySourceResult.NotModified)
        val result = updater.refreshOnce()
        assertEquals(PolicyRefreshOutcome.RETRY_LATER, result.outcome)
        assertEquals("unexpected_not_modified", result.reason)
    }

    @Test
    fun `stop answers end the schedule and leave the policy in place`() = runBlocking {
        val runtime = runtime()
        val updater = updater(runtime)
        answer(document(), PolicySourceResult.Stop("device_revoked"))
        updater.refreshOnce()
        val result = updater.refreshOnce()
        assertEquals(PolicyRefreshOutcome.STOPPED, result.outcome)
        assertNull(result.nextDelayMillis)
        assertTrue(runtime.decide("x.adult.example.test").blocked)
        assertEquals(PolicyRefreshOutcome.STOPPED to "device_revoked", events.last())
    }

    @Test
    fun `a source that throws is treated as retry later`() = runBlocking {
        val updater = PolicyUpdater(
            source = { throw IllegalStateException("boom") },
            runtime = runtime(),
            allowedHosts = setOf(Corpus.HOST),
            timing = timing,
            ioDispatcher = Dispatchers.Unconfined,
        )
        val result = updater.refreshOnce()
        assertEquals(PolicyRefreshOutcome.RETRY_LATER, result.outcome)
        assertEquals("unexpected_error", result.reason)
    }

    @Test
    fun `the schedule checks at once, honours requests, and stops`() = runBlocking {
        val fast = PolicyUpdateTiming(
            cadenceMillis = 60_000L,
            jitterMillis = 0,
            staleCadenceMillis = 60_000L,
            retryBackoffMillis = listOf(60_000L),
            minGapMillis = 0,
            debounceMillis = 10,
        )
        val updater = updater(runtime(), fast)
        answer(document(), PolicySourceResult.NotModified, PolicySourceResult.NotModified)

        updater.start()
        updater.start() // idempotent
        withTimeout(5_000) { while (sentEtags.size < 1) delay(5) }
        updater.requestNow()
        withTimeout(5_000) { while (sentEtags.size < 2) delay(5) }
        updater.stop()
        updater.requestNow()
        delay(200)

        assertEquals(2, sentEtags.size)
        assertEquals(1, installs)
        assertEquals(listOf(PolicyRefreshOutcome.INSTALLED, PolicyRefreshOutcome.NOT_MODIFIED), events.map { it.first })
    }

    @Test
    fun `the schedule ends by itself on a stop answer`() = runBlocking {
        val updater = updater(runtime())
        answer(PolicySourceResult.Stop("session_required"))
        updater.start()
        withTimeout(5_000) { while (events.isEmpty()) delay(5) }
        updater.requestNow()
        delay(200)
        assertEquals(1, sentEtags.size)
    }
}
