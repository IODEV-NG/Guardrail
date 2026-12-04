package com.guardrail.feature.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.guardrail.core.designsystem.BannerTone
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailCard
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailPrimaryButton
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.GuardrailSecondaryButton
import com.guardrail.core.designsystem.GuardrailTextButton
import com.guardrail.core.designsystem.GuardrailTextField
import com.guardrail.core.designsystem.ProtectionStatusHero
import com.guardrail.core.designsystem.StateIcon
import com.guardrail.core.designsystem.protectionLabel
import com.guardrail.core.model.ProtectionReason
import com.guardrail.core.model.ProtectionSnapshot
import com.guardrail.core.model.ProtectionState
import com.guardrail.service.vpn.LocalProtectionStatus
import java.time.Instant
import kotlinx.coroutines.delay

@Composable
private fun ProgressHeader(step: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Step $step of 4",
            style = MaterialTheme.typography.labelMedium,
            color = GuardrailColors.Blue700,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(4) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(
                            color = if (index < step) GuardrailColors.Blue600 else GuardrailColors.Blue100,
                            shape = CircleShape,
                        ),
                )
            }
        }
    }
}

@Composable
fun WhatGuardrailDoesScreen(
    onContinue: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GuardrailScreen(title = "", modifier = modifier) {
        ProgressHeader(1)
        Spacer(Modifier.height(20.dp))
        Text(
            "Let’s set up Guardrail on this phone.",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Guardrail can forward this phone’s DNS through a local, DNS-only tunnel and report whether that path is working. This build has no filtering policy, so it does not block websites or app content.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        InfoRow("What this build does", "Forwards A and AAAA DNS queries through a local DNS-only tunnel.")
        InfoRow("What it reports", "Local tunnel and DNS health, never browsing history.")
        InfoRow("What it never sees", "URLs, page titles, messages, or keystrokes; HTTPS is not decrypted.")
        InfoRow("What it does not do yet", "No approved blocklist is installed, so no domain is blocked.")
        Spacer(Modifier.height(16.dp))
        GuardrailBanner(
            title = "Filtering is not active in this build",
            body = "The DNS path may be healthy while every allowed query is passed through. Guardrail reports that as partly protected, never fully protected.",
            tone = BannerTone.Warning,
        )
        Spacer(Modifier.height(24.dp))
        GuardrailPrimaryButton(text = "Continue", onClick = onContinue)
        GuardrailTextButton(
            text = "Sign out",
            onClick = onSignOut,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun InfoRow(title: String, body: String) {
    Row(
        modifier = Modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = GuardrailColors.Success700,
            modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NameDeviceScreen(
    onBack: () -> Unit,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by rememberSaveable { mutableStateOf("My phone") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    GuardrailScreen(title = "Name this phone", onBack = onBack, modifier = modifier) {
        ProgressHeader(2)
        Spacer(Modifier.height(20.dp))
        Text(
            "Name this phone.",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Use a name you’ll recognise in Devices. You can’t rename it later in this build.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailTextField(
            value = name,
            onValueChange = { name = it; error = null },
            label = "Device name",
            helper = "Up to 100 characters.",
            error = error,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailCard {
            Text("What will be registered", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            MetadataRow("Platform", "Android")
            MetadataRow("OS version", "Preview build")
            MetadataRow("App version", "0.1.0")
        }
        Spacer(Modifier.height(20.dp))
        GuardrailPrimaryButton(
            text = "Continue",
            onClick = {
                val trimmed = name.trim()
                if (trimmed.isBlank()) {
                    error = "Give this device a name."
                } else {
                    onContinue(trimmed.take(100))
                }
            },
        )
        GuardrailSecondaryButton(text = "Back", onClick = onBack)
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun EnableProtectionScreen(
    status: LocalProtectionStatus,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onNotNow: () -> Unit,
    notificationPermissionDenied: Boolean = false,
    modifier: Modifier = Modifier,
) {
    GuardrailScreen(title = "Enable protection", onBack = onBack, modifier = modifier) {
        ProgressHeader(3)
        Spacer(Modifier.height(20.dp))
        Text(
            "Android will ask to allow a VPN connection.",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Guardrail uses a DNS-only local tunnel. It does not route browsing through Guardrail servers and it does not decrypt HTTPS.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailCard {
            SafePoint("Only DNS is handled", "No default route, no TLS interception, and no page-content inspection.")
            SafePoint("You can turn it off", "Android settings can revoke the VPN at any time.")
            SafePoint("Protection is never assumed", "A tunnel is not called protected until policy and DNS checks pass.")
            SafePoint(
                "A quiet notice stays visible",
                "Android shows an ongoing notification while the DNS tunnel is active. If notification permission is denied, the notice may only appear in Android’s task manager; the VPN can still run.",
            )
        }
        Spacer(Modifier.height(16.dp))
        when (status.reason) {
            ProtectionReason.PASS_THROUGH_NO_POLICY -> GuardrailBanner(
                title = "DNS-only pass-through",
                body = "DNS forwarding is working, but no filtering policy is installed. Sites are not blocked and Guardrail reports partly protected.",
                tone = BannerTone.Warning,
            )
            ProtectionReason.UPSTREAM_FAILURE -> GuardrailBanner(
                title = "DNS forwarding is not healthy",
                body = "The tunnel is present, but upstream DNS did not answer the last check. Guardrail reports partly protected.",
                tone = BannerTone.Warning,
            )
            ProtectionReason.NETWORK_UNAVAILABLE -> GuardrailBanner(
                title = "No usable network",
                body = "Guardrail can start the tunnel, but DNS cannot be checked until a network is available.",
                tone = BannerTone.Offline,
            )
            ProtectionReason.PERMISSION_DENIED,
            ProtectionReason.SERVICE_START_FAILED,
            -> GuardrailBanner(
                title = "Protection did not start",
                body = "Android VPN consent or the foreground service was not available. Protection stays off.",
                tone = BannerTone.Warning,
            )
            else -> GuardrailBanner(
                title = "This build does not filter content",
                body = "No approved blocklist artifact exists. The tunnel can forward DNS, but it must not be described as full content filtering.",
                tone = BannerTone.Info,
            )
        }
        if (notificationPermissionDenied) {
            Spacer(Modifier.height(12.dp))
            NotificationPermissionBanner()
        }
        Spacer(Modifier.height(24.dp))
        val active = status.state == ProtectionState.PROTECTED ||
            status.state == ProtectionState.DEGRADED ||
            status.state == ProtectionState.UNVERIFIED
        GuardrailPrimaryButton(
            text = if (active) "Continue" else "Allow VPN and continue",
            onClick = onContinue,
        )
        GuardrailSecondaryButton(text = "Not now", onClick = onNotNow)
    }
}

@Composable
private fun SafePoint(title: String, body: String) {
    Row(
        modifier = Modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = GuardrailColors.Success700,
            modifier = Modifier.size(20.dp),
        )
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SettingUpScreen(
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeStep by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        for (step in 1..4) {
            delay(450)
            activeStep = step
        }
        delay(250)
        onComplete()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Surface(
            shape = CircleShape,
            color = GuardrailColors.Blue50,
            modifier = Modifier.size(96.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(64.dp),
                    strokeWidth = 4.dp,
                    color = GuardrailColors.Blue600,
                )
            }
        }
        Text(
            "Setting up protection.",
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            "This is a preview of the setup sequence. No key is created and no server request is sent in this build.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SetupStep("Creating a private key on this phone", activeStep >= 1, "Preview only")
            SetupStep("Registering this phone", activeStep >= 2, "Preview only")
            SetupStep("Getting protection settings", activeStep >= 3, "Preview only")
            SetupStep("Checking protection", activeStep >= 4, "Preview data")
        }
    }
}

@Composable
private fun SetupStep(title: String, complete: Boolean, detail: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (complete) GuardrailColors.Success50 else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (complete) GuardrailColors.Success500.copy(alpha = 0.3f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (complete) Icons.Filled.Check else Icons.Filled.Info,
                contentDescription = null,
                tint = if (complete) GuardrailColors.Success700 else GuardrailColors.Blue700,
                modifier = Modifier.size(20.dp),
            )
            Column {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

enum class DeviceSetupStatus {
    NotStarted,
    Working,
    Enrolled,
    Uncertain,
    Failed,
    KeyInvalidated,
    Revoked,
}

/**
 * Real M3 enrollment status. Unlike the M1 preview above, this screen never
 * advances on a timer. The key and registration steps reflect actual results,
 * and a successful registration never claims that filtering is active.
 */
@Composable
fun DeviceEnrollmentScreen(
    status: DeviceSetupStatus,
    deviceName: String?,
    message: String?,
    busy: Boolean,
    onContinue: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Surface(
            shape = CircleShape,
            color = if (status == DeviceSetupStatus.Enrolled) GuardrailColors.Success50 else GuardrailColors.Blue50,
            modifier = Modifier.size(96.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (status == DeviceSetupStatus.Working || busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(64.dp),
                        strokeWidth = 4.dp,
                        color = GuardrailColors.Blue600,
                    )
                } else {
                    Icon(
                        imageVector = if (status == DeviceSetupStatus.Enrolled) Icons.Filled.Check else Icons.Filled.Info,
                        contentDescription = null,
                        tint = if (status == DeviceSetupStatus.Enrolled) GuardrailColors.Success700 else GuardrailColors.Blue700,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
        }
        Text(
            text = when (status) {
                DeviceSetupStatus.NotStarted -> "Set up this phone."
                DeviceSetupStatus.Working -> "Registering this phone."
                DeviceSetupStatus.Enrolled -> "This phone is registered."
                DeviceSetupStatus.Uncertain -> "We couldn’t confirm registration."
                DeviceSetupStatus.Failed -> "This phone wasn’t registered."
                DeviceSetupStatus.KeyInvalidated -> "This phone’s key can’t be used."
                DeviceSetupStatus.Revoked -> "This phone was removed."
            },
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = when (status) {
                DeviceSetupStatus.NotStarted ->
                    "No device identity exists on this phone yet. Set up creates a private key in Android Keystore and registers it with Guardrail."
                DeviceSetupStatus.Working -> "Creating a private key in Android Keystore and registering its public key with Guardrail."
                DeviceSetupStatus.Enrolled ->
                    "${deviceName ?: "This phone"} is registered to your account. The private key stays in Android Keystore and cannot be exported."
                DeviceSetupStatus.Uncertain ->
                    "The request may have reached Guardrail. Checking again reuses the same key and will not create a second device."
                DeviceSetupStatus.Failed -> "Nothing was registered on this phone."
                DeviceSetupStatus.KeyInvalidated ->
                    "The private key is missing or no longer usable. Guardrail will not create a replacement silently."
                DeviceSetupStatus.Revoked ->
                    "This phone’s device record was removed. You can set it up again deliberately."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!message.isNullOrBlank()) {
            GuardrailBanner(
                title = "What happened",
                body = message,
                tone = if (status == DeviceSetupStatus.Enrolled) BannerTone.Success else BannerTone.Warning,
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SetupStep(
                "Private key created on this phone",
                complete = status != DeviceSetupStatus.Working && status != DeviceSetupStatus.NotStarted,
                detail = "Android Keystore · non-exportable P-256",
            )
            SetupStep(
                "Phone registered",
                complete = status == DeviceSetupStatus.Enrolled,
                detail = when (status) {
                    DeviceSetupStatus.Enrolled -> "Registered with Guardrail"
                    DeviceSetupStatus.Uncertain -> "Confirmation pending"
                    DeviceSetupStatus.Working -> "Waiting for Guardrail"
                    DeviceSetupStatus.NotStarted -> "Not started"
                    else -> "Not registered"
                },
            )
        }
        GuardrailBanner(
            title = "Device identity only",
            body = "This step registers a device key. Next, Android will ask for VPN consent to run the local DNS-only tunnel; no filtering policy is installed in this build.",
            tone = BannerTone.Info,
        )
        Spacer(Modifier.height(4.dp))
        when (status) {
            DeviceSetupStatus.NotStarted -> GuardrailPrimaryButton(
                text = "Start setup",
                onClick = onReset,
                enabled = !busy,
            )
            DeviceSetupStatus.Working -> GuardrailPrimaryButton(
                text = "Registering this phone…",
                onClick = {},
                loading = true,
            )
            DeviceSetupStatus.Enrolled -> GuardrailPrimaryButton(
                text = "Continue",
                onClick = onContinue,
                enabled = !busy,
            )
            DeviceSetupStatus.Uncertain -> {
                GuardrailPrimaryButton(
                    text = "Check registration",
                    onClick = onRetry,
                    loading = busy,
                )
                GuardrailSecondaryButton(text = "Back", onClick = onBack)
            }
            DeviceSetupStatus.Failed -> {
                GuardrailPrimaryButton(text = "Try again", onClick = onRetry, loading = busy)
                GuardrailSecondaryButton(text = "Back", onClick = onBack)
            }
            DeviceSetupStatus.KeyInvalidated, DeviceSetupStatus.Revoked -> {
                GuardrailPrimaryButton(
                    text = "Set up this phone again",
                    onClick = onReset,
                    loading = busy,
                )
                GuardrailSecondaryButton(text = "Back", onClick = onBack)
            }
        }
    }
}

@Composable
fun SetupResultScreen(
    snapshot: ProtectionSnapshot?,
    onContinue: () -> Unit,
    onReview: () -> Unit,
    onStateGuide: () -> Unit,
    onRetry: () -> Unit,
    onCheckAgain: () -> Unit,
    modifier: Modifier = Modifier,
    stateOverride: ProtectionState? = null,
    notificationPermissionDenied: Boolean = false,
) {
    val state = stateOverride ?: snapshot?.displayState ?: ProtectionState.UNVERIFIED
    val reason = snapshot?.localReason
    val heroSnapshot = when {
        snapshot != null -> snapshot
        stateOverride == null -> null
        else -> ProtectionSnapshot(
            state = stateOverride,
            evidence = null,
            lastHeartbeatAt = null,
            evaluatedAt = Instant.now(),
            policyVersion = null,
            policyVersionLatest = null,
            isLive = false,
        )
    }
    val actionLabel = when (state) {
        ProtectionState.PROTECTED -> "Continue"
        ProtectionState.DEGRADED, ProtectionState.UNVERIFIED -> "Review protection"
        ProtectionState.DISABLED -> "Try protection again"
        ProtectionState.OFFLINE_OR_UNREACHABLE -> "Check again"
    }
    val action = when (state) {
        ProtectionState.PROTECTED -> onContinue
        ProtectionState.DEGRADED, ProtectionState.UNVERIFIED -> onReview
        ProtectionState.DISABLED -> onRetry
        ProtectionState.OFFLINE_OR_UNREACHABLE -> onCheckAgain
    }
    GuardrailScreen(title = "Setup result", modifier = modifier) {
        ProgressHeader(4)
        Spacer(Modifier.height(16.dp))
        ProtectionStatusHero(
            snapshot = heroSnapshot,
            actionLabel = actionLabel,
            onAction = action,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            when {
                stateOverride == ProtectionState.DISABLED ->
                    "Protection stays off because VPN consent was not granted or protection was declined."
                reason == ProtectionReason.PASS_THROUGH_NO_POLICY ->
                    "The DNS tunnel is working, but no filtering policy is installed. Every valid query is passed through, so Guardrail reports partly protected."
                reason == ProtectionReason.UPSTREAM_FAILURE ->
                    "The tunnel is present, but upstream DNS did not answer the last check. Guardrail reports partly protected."
                reason == ProtectionReason.HEALTH_EVIDENCE_STALE ->
                    "The tunnel is still present, but the last successful DNS health check is stale. Guardrail will not treat it as current evidence."
                reason == ProtectionReason.NETWORK_UNAVAILABLE ->
                    "No usable network is available. The tunnel cannot verify DNS forwarding right now."
                else ->
                    "Protection needs a fresh tunnel, healthy DNS forwarding, and a verified filtering policy. A tunnel alone is not a protection claim."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (reason == ProtectionReason.PASS_THROUGH_NO_POLICY) {
            Spacer(Modifier.height(12.dp))
            GuardrailBanner(
                title = "No content filtering",
                body = "This build has no approved blocklist. DNS-only pass-through is not the same as blocking adult sites or app content.",
                tone = BannerTone.Warning,
            )
        }
        if (notificationPermissionDenied) {
            Spacer(Modifier.height(12.dp))
            NotificationPermissionBanner()
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "You can change or remove this device later in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state != ProtectionState.PROTECTED) {
            Spacer(Modifier.height(12.dp))
            GuardrailSecondaryButton(
                text = if (state == ProtectionState.DISABLED) {
                    "Continue without protection"
                } else {
                    "Continue"
                },
                onClick = onContinue,
            )
        }
        GuardrailTextButton(
            text = "How states work",
            onClick = onStateGuide,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun NotificationPermissionBanner() {
    GuardrailBanner(
        title = "Notifications are hidden",
        body = "Android denied notification permission. The DNS tunnel can still run, but its ongoing notice may only appear in Android’s task manager. You can change this later in Android Settings.",
        tone = BannerTone.Info,
    )
}

@Composable
fun InviteSomeoneScreen(
    onInvite: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StateIcon(ProtectionState.PROTECTED, GuardrailColors.Success500, 52.dp)
            StateIcon(ProtectionState.PROTECTED, GuardrailColors.Blue500, 52.dp)
        }
        Text(
            "Protection is stronger with someone in the loop.",
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "A trusted contact can get an email when protection needs attention. They never see your browsing history, and they cannot control your phone.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        GuardrailBanner(
            title = "Two-sided consent",
            body = "They choose what they receive. You choose what you’re willing to share. An alert is sent only when you both agree.",
            tone = BannerTone.Info,
        )
        Spacer(Modifier.height(4.dp))
        GuardrailPrimaryButton(text = "Invite a trusted contact", onClick = onInvite)
        GuardrailSecondaryButton(text = "Not now", onClick = onSkip)
    }
}
