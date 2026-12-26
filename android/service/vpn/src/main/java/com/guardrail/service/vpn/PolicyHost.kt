package com.guardrail.service.vpn

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.guardrail.core.policy.HttpsArtifactFetcher
import com.guardrail.core.policy.PolicyArtifactVerifier
import com.guardrail.core.policy.PolicyClock
import com.guardrail.core.policy.PolicyKeyring
import com.guardrail.core.policy.PolicyRejected
import com.guardrail.core.policy.PolicyRuntime
import com.guardrail.core.policy.PolicyStore
import java.io.File
import java.io.IOException

/**
 * Builds the on-device policy runtime for the VPN service.
 *
 * Production swap points (nothing else changes):
 * - [KEYRING_ASSET]: the public keyring shipped in the app. Without it the
 *   service runs exactly as before: no blocking and `policyVerified = false`.
 * - [ARTIFACT_HOSTS]: the CDN host(s) policy files may be fetched from, set at
 *   build time by `policyArtifactHosts` (docs/frontend-implementation/release-build.md).
 *
 * Only the last known good policy is loaded here. New policies are fetched on
 * a schedule by `PolicyUpdater` (`:core:data`), which the VPN service starts
 * once the tunnel is up.
 */
internal object PolicyHost {
    private const val TAG = "GuardrailPolicy"
    const val KEYRING_ASSET = "policy/keyring.json"
    /** From `policyArtifactHosts` in `android/release.properties`; empty by default. */
    val ARTIFACT_HOSTS: Set<String> = BuildConfig.POLICY_ARTIFACT_HOSTS
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    /** Blocking file I/O and signature checks: call off the main thread. */
    fun create(context: Context): PolicyRuntime? {
        val keyring = try {
            context.assets.open(KEYRING_ASSET).use { PolicyKeyring.parse(it.readBytes()) }
        } catch (_: IOException) {
            return null
        } catch (rejected: PolicyRejected) {
            Log.e(TAG, "keyring_rejected:${rejected.reason}")
            return null
        } catch (failure: RuntimeException) {
            Log.e(TAG, "keyring_unreadable", failure)
            return null
        }
        val store = PolicyStore(File(context.noBackupFilesDir, "policy"), PolicyArtifactVerifier(keyring))
        return PolicyRuntime(
            store = store,
            fetcher = HttpsArtifactFetcher(ARTIFACT_HOSTS),
            clock = AndroidPolicyClock,
            // Reasons are fixed codes; domains are never logged.
            onRejected = { reason -> Log.w(TAG, "policy_rejected:$reason") },
        ).also { runtime ->
            try {
                runtime.start()
            } catch (failure: Exception) {
                Log.e(TAG, "policy_load_failed", failure)
            }
        }
    }
}

internal object AndroidPolicyClock : PolicyClock {
    private val boot: String by lazy {
        try {
            File("/proc/sys/kernel/random/boot_id").readText().trim().ifEmpty { null }
        } catch (_: IOException) {
            null
        } ?: "boot-${System.currentTimeMillis() - SystemClock.elapsedRealtime()}"
    }

    override fun wallSeconds(): Long = System.currentTimeMillis() / 1000
    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
    override fun bootId(): String = boot
}
