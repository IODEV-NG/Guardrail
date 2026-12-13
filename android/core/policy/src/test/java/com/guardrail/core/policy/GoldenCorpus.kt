package com.guardrail.core.policy

/** Loads the golden corpus the backend producer writes (`python -m app.policy_artifacts.cli vectors`). */
object GoldenCorpus {
    fun bytes(name: String): ByteArray =
        requireNotNull(GoldenCorpus::class.java.getResourceAsStream("/grdpol/$name")) { "missing corpus file $name" }
            .use { it.readBytes() }

    val vectors: Map<String, Json> by lazy { StrictJsonForTests.parseLoose(bytes("vectors.json")).obj("vectors") }

    val keyring: PolicyKeyring by lazy { PolicyKeyring.parse(bytes("keyring.json")) }

    val verifyAt: Long by lazy { PolicyFormat.parseTimestamp(vectors.str("verify_at", "v"))!! }

    val valid: Map<String, Json> by lazy { vectors.getValue("valid").obj("v") }

    fun verifier() = PolicyArtifactVerifier(keyring)
}

/** vectors.json is pretty-printed, not canonical; StrictJson still parses it. */
object StrictJsonForTests {
    fun parseLoose(bytes: ByteArray): Json = StrictJson.parse(bytes)
}
