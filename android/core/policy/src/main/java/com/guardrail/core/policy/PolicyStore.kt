package com.guardrail.core.policy

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom

/** What the store keeps about the active policy besides its bytes. */
data class PolicyState(
    val activeSlot: String,
    val activeVersion: Long,
    val activeContainerSha256: String,
    val highestAcceptedVersion: Long,
    /** Whether the backend's required flags were met by the signed categories at install (DT-09). */
    val requiredCategoriesMet: Boolean,
    val clock: ClockEvidence?,
)

class InstalledPolicy(
    val state: PolicyState,
    val policy: VerifiedPolicy,
    val index: PolicyIndex,
)

/**
 * Two-slot, crash-safe policy storage (PAR-05) under the app's no-backup
 * directory (`policy/`): `slot-a.grdpol`, `slot-b.grdpol`, `state.json`,
 * `staging.<random>.part`, `state.<random>.tmp` and `lock`.
 *
 * Install: verify, write staging, fsync, re-read and verify the staged bytes,
 * rename onto the inactive slot, write state to a temp file, fsync, rename,
 * and only then return the new snapshot to publish. A crash at any step leaves
 * either the old state (old slot active) or the new one; staging files are
 * never trusted and are deleted on startup.
 */
class PolicyStore(
    private val directory: File,
    private val verifier: PolicyArtifactVerifier,
) {
    private val random = SecureRandom()
    private val monitor = Any()

    /**
     * Startup recovery. Loads the highest-version slot that verifies and is not
     * below `highest_accepted_version`. A corrupt state file with a valid slot
     * falls back to the highest verified slot and rewrites the state.
     */
    fun load(): InstalledPolicy? = withLock {
        directory.listFiles()?.forEach { file ->
            if (file.name.startsWith("staging.") || (file.name.startsWith("state.") && file.name.endsWith(".tmp"))) {
                file.delete()
            }
        }
        val state = readState()
        val candidates = SLOTS.mapNotNull { slot ->
            val bytes = slotFile(slot).takeIf { it.isFile }?.readBytes() ?: return@mapNotNull null
            val policy = try {
                verifier.verify(bytes, null)
            } catch (_: PolicyRejected) {
                return@mapNotNull null
            }
            Triple(slot, bytes, policy)
        }
        val floor = state?.highestAcceptedVersion ?: 0L
        val best = candidates.filter { it.third.policyVersion >= floor }.maxByOrNull { it.third.policyVersion }
            ?: return@withLock null
        val (slot, bytes, policy) = best
        val index = try {
            PolicyIndex.from(policy)
        } catch (_: PolicyRejected) {
            return@withLock null
        }
        val sha = PolicyArtifactVerifier.sha256Hex(bytes)
        val recovered = if (state != null && state.activeSlot == slot && state.activeContainerSha256 == sha) {
            state
        } else {
            PolicyState(
                activeSlot = slot,
                activeVersion = policy.policyVersion,
                activeContainerSha256 = sha,
                highestAcceptedVersion = maxOf(floor, policy.policyVersion),
                // Without a trustworthy record of the install-time check, do not claim it.
                requiredCategoriesMet = state?.takeIf { it.activeContainerSha256 == sha }?.requiredCategoriesMet ?: false,
                clock = state?.clock,
            ).also { writeState(it) }
        }
        InstalledPolicy(recovered, policy, index)
    }

    /**
     * Installs a downloaded container that already passed [precheck]. Returns
     * the new snapshot, or throws [PolicyRejected] and leaves the store as it was.
     */
    fun install(
        container: ByteArray,
        current: PolicyState?,
        precheck: (VerifiedPolicy) -> Boolean,
        clock: ClockEvidence?,
        nowEpochSeconds: Long,
    ): InstalledPolicy = withLock {
        directory.mkdirs()
        val policy = verifier.verify(container, nowEpochSeconds)
        val highest = current?.highestAcceptedVersion ?: 0L
        ensure(policy.policyVersion >= highest, "policy_downgrade")
        val sha = PolicyArtifactVerifier.sha256Hex(container)
        if (current != null && policy.policyVersion == current.activeVersion) {
            ensure(sha == current.activeContainerSha256, "policy_version_reused")
        }
        val requiredMet = precheck(policy)
        val index = PolicyIndex.from(policy)

        val staging = File(directory, "staging.${token()}.part")
        try {
            writeSynced(staging, container)
            val staged = staging.readBytes()
            ensure(staged.contentEquals(container), "staging_mismatch")
            verifier.verify(staged, nowEpochSeconds)
            val target = if (current?.activeSlot == "a") "b" else "a"
            move(staging, slotFile(target))
            val state = PolicyState(target, policy.policyVersion, sha, maxOf(highest, policy.policyVersion), requiredMet, clock)
            writeState(state)
            InstalledPolicy(state, policy, index)
        } finally {
            staging.delete()
        }
    }

    /** Persists new clock evidence for the active policy. */
    fun recordClock(state: PolicyState, clock: ClockEvidence): PolicyState = withLock {
        state.copy(clock = clock).also { writeState(it) }
    }

    private fun slotFile(slot: String) = File(directory, "slot-$slot.grdpol")

    private fun readState(): PolicyState? {
        val file = File(directory, STATE)
        if (!file.isFile || file.length() > 4096) return null
        return try {
            val root = StrictJson.parse(file.readBytes()).obj("state")
            ensure(root.keys == STATE_KEYS, "state")
            ensure((root["schema_version"] as? Json.Num)?.value == 1L, "state")
            val slot = root.str("active_slot", "state", 1)
            ensure(slot in SLOTS, "state")
            val sha = root.str("active_container_sha256", "state", 64)
            ensure(PolicyFormat.isSha256Hex(sha), "state")
            val clock = (root["clock"] as? Json.Obj)?.fields?.let {
                ensure(it.keys == CLOCK_KEYS, "state")
                ClockEvidence(
                    wallFloor = it.long("wall_floor", 0..Long.MAX_VALUE, "state"),
                    bootId = it.str("boot_id", "state", 128),
                    anchorWall = it.long("anchor_wall", 0..Long.MAX_VALUE, "state"),
                    anchorElapsedMillis = it.long("anchor_elapsed_ms", 0..Long.MAX_VALUE, "state"),
                )
            }
            ensure(clock != null || root["clock"] is Json.Bool, "state")
            PolicyState(
                activeSlot = slot,
                activeVersion = root.long("active_version", 1..PolicyFormat.MAX_POLICY_VERSION, "state"),
                activeContainerSha256 = sha,
                highestAcceptedVersion = root.long("highest_accepted_version", 1..PolicyFormat.MAX_POLICY_VERSION, "state"),
                requiredCategoriesMet = root.bool("required_categories_met", "state"),
                clock = clock,
            )
        } catch (_: PolicyRejected) {
            null
        } catch (_: JsonRejected) {
            null
        } catch (_: IOException) {
            null
        }
    }

    private fun writeState(state: PolicyState) {
        val clock: Json = state.clock?.let {
            Json.Obj(
                mapOf(
                    "wall_floor" to Json.Num(it.wallFloor),
                    "boot_id" to Json.Str(it.bootId),
                    "anchor_wall" to Json.Num(it.anchorWall),
                    "anchor_elapsed_ms" to Json.Num(it.anchorElapsedMillis),
                ),
            )
        } ?: Json.Bool(false)
        val document = Json.Obj(
            mapOf(
                "schema_version" to Json.Num(1),
                "active_slot" to Json.Str(state.activeSlot),
                "active_version" to Json.Num(state.activeVersion),
                "active_container_sha256" to Json.Str(state.activeContainerSha256),
                "highest_accepted_version" to Json.Num(state.highestAcceptedVersion),
                "required_categories_met" to Json.Bool(state.requiredCategoriesMet),
                "clock" to clock,
            ),
        )
        val tmp = File(directory, "state.${token()}.tmp")
        try {
            writeSynced(tmp, StrictJson.canonicalize(document))
            move(tmp, File(directory, STATE))
        } finally {
            tmp.delete()
        }
    }

    private fun writeSynced(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            throw PolicyRejected("store_atomic_move")
        }
    }

    private fun token(): String = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** In-process monitor plus an OS file lock, so two processes never interleave installs. */
    private fun <T> withLock(block: () -> T): T = synchronized(monitor) {
        directory.mkdirs()
        RandomAccessFile(File(directory, LOCK), "rw").use { file ->
            file.channel.lock().use { block() }
        }
    }

    companion object {
        private val SLOTS = listOf("a", "b")
        private const val STATE = "state.json"
        private const val LOCK = "lock"
        private val STATE_KEYS = setOf(
            "schema_version", "active_slot", "active_version", "active_container_sha256",
            "highest_accepted_version", "required_categories_met", "clock",
        )
        private val CLOCK_KEYS = setOf("wall_floor", "boot_id", "anchor_wall", "anchor_elapsed_ms")
    }
}
