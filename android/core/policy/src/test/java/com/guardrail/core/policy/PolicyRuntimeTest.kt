package com.guardrail.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FakeClock(var wall: Long, var elapsed: Long = 1_000_000L, var boot: String = "boot-1") : PolicyClock {
    override fun wallSeconds() = wall
    override fun elapsedMillis() = elapsed
    override fun bootId() = boot
    fun advance(seconds: Long) {
        wall += seconds
        elapsed += seconds * 1000
    }
}

class PolicyRuntimeTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val host = "artifacts.example.invalid"
    private val valid = GoldenCorpus.bytes("valid.grdpol")
    private val descriptorJson = String(StrictJson.canonicalize(GoldenCorpus.valid.getValue("descriptor")))
    private val clock = FakeClock(GoldenCorpus.verifyAt)
    private var served: FetchResult = FetchResult.Success(valid)
    private val fetches = mutableListOf<String>()
    private val rejections = mutableListOf<String>()

    private fun runtime(dir: File = temp.root) = PolicyRuntime(
        store = PolicyStore(File(dir, "policy"), GoldenCorpus.verifier()),
        fetcher = { descriptor, _ -> fetches += descriptor.url; served },
        clock = clock,
        onRejected = { rejections += it },
    ).also { it.start() }

    private fun target(
        version: Long = 7,
        descriptor: String? = descriptorJson,
        adultContent: Boolean = true,
    ): PolicyTarget {
        val artifact = descriptor?.let { ""","artifact":$it""" } ?: ""
        val body = """{"policy_version":$version,"adult_content":"${if (adultContent) "block" else "allow"}","adult_ads":"block"$artifact}"""
        return PolicyDescriptors.parseResponse(body.toByteArray(), setOf(host))
    }

    private fun descriptorWith(field: String, value: String): String =
        descriptorJson.replace(Regex("\"$field\":(\"[^\"]*\"|\\d+|\\[[^\\]]*\\])"), "\"$field\":$value")

    @Test
    fun `DT-01 no descriptor keeps pass-through and claims nothing`() {
        val runtime = runtime()
        assertEquals(UpdateResult.UNCHANGED, runtime.update(target(descriptor = null)))
        assertFalse(runtime.decide("adult.example.test").blocked)
        assertFalse(runtime.evidence().policyVerified)
        assertTrue(fetches.isEmpty())
    }

    @Test
    fun `DT-11 valid descriptor and artifact activate and block`() {
        val runtime = runtime()
        assertEquals(UpdateResult.INSTALLED, runtime.update(target()))
        assertEquals(PolicyDecision(true, "adult_content"), runtime.decide("x.adult.example.test"))
        assertFalse(runtime.decide("safe.adult.example.test").blocked)
        val evidence = runtime.evidence()
        assertTrue(evidence.enforcing && evidence.policyVerified)
        assertEquals(7L, evidence.policyVersion)
        // Same descriptor again is a no-op, with no second download.
        assertEquals(UpdateResult.UNCHANGED, runtime.update(target()))
        assertEquals(1, fetches.size)
    }

    @Test
    fun `DT-02 to DT-08 any descriptor mismatch refuses activation`() {
        val cases = mapOf(
            target(version = 8) to "descriptor_version_mismatch",
            target(descriptor = descriptorWith("size", "623")) to "descriptor_digest_mismatch",
            target(descriptor = descriptorWith("sha256", "\"${"0".repeat(64)}\"")) to "descriptor_digest_mismatch",
            target(descriptor = descriptorWith("key_id", "\"m54-synthetic-test-2\"")) to "descriptor_key_mismatch",
            target(descriptor = descriptorWith("expires_at", "\"2026-12-09T00:00:00Z\"")) to "descriptor_expiry_mismatch",
            target(descriptor = descriptorWith("categories", "[\"malware_phishing\",\"adult_content\"]")) to "descriptor_category_mismatch",
            target(descriptor = descriptorWith("categories", "[\"malware_phishing\",\"adult_content\",\"adult_ads\",\"known_proxies\"]")) to
                "descriptor_category_mismatch",
        )
        for ((t, reason) in cases) {
            rejections.clear()
            val runtime = runtime(temp.newFolder())
            assertEquals(reason, UpdateResult.REJECTED, runtime.update(t))
            assertEquals(listOf(reason), rejections)
            assertFalse(runtime.evidence().enforcing)
        }
    }

    @Test
    fun `DT-09 a required category missing from the signed set refuses activation`() {
        val t = target()
        try {
            PolicyDescriptors.checkRequiredCategories(t, setOf("malware_phishing", "adult_ads"))
            fail()
        } catch (e: PolicyRejected) {
            assertEquals("required_category_missing", e.reason)
        }
        PolicyDescriptors.checkRequiredCategories(target(adultContent = false), setOf("adult_ads"))
    }

    @Test
    fun `DT-14 DT-15 DT-23 unavailable artifact keeps the last known good`() {
        val runtime = runtime()
        runtime.update(target())
        val newer = target(version = 8, descriptor = descriptorWith("sha256", "\"${"1".repeat(64)}\""))
        served = FetchResult.Gone
        assertEquals(UpdateResult.RETRY_LATER, runtime.update(newer))
        served = FetchResult.RetryLater
        assertEquals(UpdateResult.RETRY_LATER, runtime.update(newer))
        assertTrue(runtime.decide("phish.example.test").blocked)
        assertEquals(7L, runtime.evidence().policyVersion)
    }

    @Test
    fun `DT-21 a lower version is ignored`() {
        val runtime = runtime()
        runtime.update(target())
        assertEquals(UpdateResult.DOWNGRADE_IGNORED, runtime.update(target(version = 6)))
        assertEquals(1, fetches.size)
    }

    @Test
    fun `DT-20 same version with different bytes is refused`() {
        val runtime = runtime()
        runtime.update(target())
        val other = GoldenCorpus.bytes("contradictory.grdpol")
        val policy = GoldenCorpus.verifier().verify(other, GoldenCorpus.verifyAt)
        assertEquals(7L, policy.policyVersion)
        served = FetchResult.Success(other)
        val changed = descriptorWith("sha256", "\"${policy.payloadSha256}\"").let {
            Regex("\"size\":\\d+").replace(it, "\"size\":${policy.payloadSize}")
        }
        assertEquals(UpdateResult.REJECTED, runtime.update(target(descriptor = changed)))
        assertEquals("policy_version_reused", rejections.last())
    }

    @Test
    fun `expired policy is still enforced but not PROTECTED`() {
        val runtime = runtime()
        runtime.update(target())
        clock.advance(7 * 24 * 3600L)
        val evidence = runtime.evidence()
        assertEquals(Freshness.EXPIRED, evidence.freshness)
        assertTrue(evidence.enforcing)
        assertFalse(evidence.policyVerified)
        assertTrue(runtime.decide("adult.example.test").blocked)
    }

    @Test
    fun `wall clock rolled back on the same boot is untrusted`() {
        val runtime = runtime()
        runtime.update(target())
        clock.elapsed += 3_600_000
        clock.wall -= 3 * 24 * 3600L
        assertEquals(Freshness.TIME_UNTRUSTED, runtime.evidence().freshness)
        assertFalse(runtime.evidence().policyVerified)
        assertTrue(runtime.decide("adult.example.test").blocked)
    }

    @Test
    fun `wall clock below the persisted floor after reboot is untrusted`() {
        val runtime = runtime()
        runtime.update(target())
        clock.boot = "boot-2"
        clock.elapsed = 5_000
        clock.wall -= 2 * 24 * 3600L
        assertEquals(Freshness.TIME_UNTRUSTED, runtime().evidence().freshness)
    }

    @Test
    fun `first use refuses a policy far older than the device clock`() {
        clock.wall += 3 * 24 * 3600L
        val runtime = runtime()
        assertEquals(UpdateResult.REJECTED, runtime.update(target()))
        assertEquals("policy_time_untrusted", rejections.last())
    }

    @Test
    fun `PA-35 restart loads the last known good without the network`() {
        runtime().update(target())
        served = FetchResult.RetryLater
        val restarted = runtime()
        assertTrue(restarted.decide("ads.example.test").blocked)
        assertTrue(restarted.evidence().policyVerified)
    }

    @Test
    fun `PA-36 corrupt state falls back to the highest verified slot and rewrites state`() {
        runtime().update(target())
        val state = File(temp.root, "policy/state.json")
        state.writeText("{not json")
        val restarted = runtime()
        assertTrue(restarted.decide("ads.example.test").blocked)
        assertTrue(StrictJson.parse(state.readBytes()) is Json.Obj)
        // Without a trustworthy install record it enforces but does not claim PROTECTED.
        assertFalse(restarted.evidence().policyVerified)
    }

    @Test
    fun `PA-37 a corrupt active slot never falls back below the accepted version`() {
        runtime().update(target())
        val slot = File(temp.root, "policy").listFiles()!!.single { it.name.startsWith("slot-") }
        slot.writeBytes(slot.readBytes().copyOf(100))
        val restarted = runtime()
        assertNull(restarted.evidence().policyVersion)
        assertFalse(restarted.decide("ads.example.test").blocked)
    }

    @Test
    fun `PA-38 leftover staging and temp files are never trusted and are removed`() {
        val dir = File(temp.root, "policy").apply { mkdirs() }
        File(dir, "staging.deadbeef.part").writeBytes(valid)
        File(dir, "state.cafe.tmp").writeText("{}")
        val runtime = runtime()
        assertFalse(runtime.decide("ads.example.test").blocked)
        assertEquals(listOf("lock"), dir.list()!!.sorted())
    }

    @Test
    fun `PA-39 install writes the inactive slot and keeps one state file`() {
        val runtime = runtime()
        runtime.update(target())
        val names = File(temp.root, "policy").list()!!.sorted()
        assertEquals(listOf("lock", "slot-a.grdpol", "state.json"), names)
        assertNotNull(PolicyStore(File(temp.root, "policy"), GoldenCorpus.verifier()).load())
    }

    @Test
    fun `DT-17 DT-25 DT-26 DT-27 descriptor shape and URL rules`() {
        val bad = mapOf(
            descriptorJson.replace("{", "{\"extra\":1,") to "descriptor_keys",
            descriptorWith("categories", "[\"adult_ads\",\"adult_ads\"]") to "descriptor_duplicate_category",
            descriptorWith("schema_version", "2") to "descriptor_schema_version",
            descriptorWith("url", "\"http://$host/p/7.grdpol\"") to "url_scheme",
            descriptorWith("url", "\"https://u:p@$host/p/7.grdpol\"") to "url_userinfo",
            descriptorWith("url", "\"https://$host/p/7.grdpol?device=1\"") to "url_query",
            descriptorWith("url", "\"https://$host:8443/p/7.grdpol\"") to "url_port",
            descriptorWith("url", "\"https://192.0.2.1/p/7.grdpol\"") to "url_ip_literal",
            descriptorWith("url", "\"https://[2001:db8::1]/p/7.grdpol\"") to "url_ip_literal",
            descriptorWith("url", "\"https://other.example.invalid/p/7.grdpol\"") to "url_host",
        )
        for ((descriptor, reason) in bad) {
            try {
                target(descriptor = descriptor)
                fail(reason)
            } catch (e: PolicyRejected) {
                assertEquals(descriptor, reason, e.reason)
            }
        }
    }

    @Test
    fun `fetcher refuses a non-allowlisted URL before any network use`() {
        val fetcher = HttpsArtifactFetcher(setOf("only.example.invalid"))
        val descriptor = target().descriptor!!
        val result = fetcher.fetch(descriptor, 1024)
        assertTrue(result is FetchResult.Refused && result.reason == "url_host")
    }
}
