package com.guardrail.feature.home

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.guardrail.core.designsystem.BannerTone
import com.guardrail.core.designsystem.ContactAvatar
import com.guardrail.core.designsystem.DeliveryRow
import com.guardrail.core.designsystem.EvidenceRow
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailCard
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailPrimaryButton
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.GuardrailSecondaryButton
import com.guardrail.core.designsystem.GuardrailTextButton
import com.guardrail.core.designsystem.PolicyRow
import com.guardrail.core.designsystem.ProtectionStateBadge
import com.guardrail.core.designsystem.ProtectionStatusHero
import com.guardrail.core.designsystem.SectionHeader
import com.guardrail.core.designsystem.StateGuideRow
import com.guardrail.core.designsystem.StateIcon
import com.guardrail.core.designsystem.TimestampText
import com.guardrail.core.designsystem.exactTime
import com.guardrail.core.designsystem.protectionLabel
import com.guardrail.core.designsystem.relativeTime
import com.guardrail.core.model.AppSnapshot
import com.guardrail.core.model.Device
import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.HealthEvidencePolicy
import com.guardrail.core.model.HeartbeatReportingState
import com.guardrail.core.model.ProtectionReason
import com.guardrail.core.model.ProtectionState
import com.guardrail.core.model.ProtectionSnapshot

@Composable
fun HomeScreen(
    snapshot: AppSnapshot,
    onSelectDevice: () -> Unit,
    onViewDetails: () -> Unit,
    onEnableProtection: () -> Unit,
    onCheckAgain: () -> Unit,
    onManageContacts: () -> Unit,
    onInviteContact: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenPreferences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = snapshot.protection?.displayState ?: ProtectionState.UNVERIFIED
    val action = when (state) {
        ProtectionState.PROTECTED -> "View details"
        ProtectionState.DEGRADED, ProtectionState.UNVERIFIED -> "Review protection"
        ProtectionState.DISABLED -> "Turn on protection"
        ProtectionState.OFFLINE_OR_UNREACHABLE -> "Check again"
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HomeTopBar(
            deviceName = snapshot.selectedDevice?.name ?: "This phone",
            onSelectDevice = onSelectDevice,
        )
        if (snapshot.preferences.paused) {
            GuardrailBanner(
                title = "Alerts are paused. Protection is not affected.",
                actionLabel = "Manage",
                onAction = onOpenPreferences,
                tone = BannerTone.Info,
            )
        }
        ProtectionStatusHero(
            snapshot = snapshot.protection,
            actionLabel = action,
            onAction = when (state) {
                ProtectionState.DISABLED -> onEnableProtection
                ProtectionState.OFFLINE_OR_UNREACHABLE -> onCheckAgain
                else -> onViewDetails
            },
        )
        val staleHealth = snapshot.protection?.healthFreshness == HealthEvidenceFreshness.STALE
        if (staleHealth) {
            GuardrailBanner(
                title = "DNS health check is stale",
                body = "The tunnel still exists, but the last successful DNS health check is older than " +
                    "${HealthEvidencePolicy.MAX_AGE_MINUTES} minutes. That is not current health evidence.",
                tone = BannerTone.Warning,
            )
        }
        if (!staleHealth &&
            snapshot.protection?.localReason == ProtectionReason.PASS_THROUGH_NO_POLICY
        ) {
            GuardrailBanner(
                title = "DNS-only mode",
                body = "The tunnel is forwarding DNS, but no filtering policy is installed. Sites are not blocked.",
                tone = BannerTone.Warning,
            )
        }
        when (snapshot.checkIn.reporting) {
            HeartbeatReportingState.DEVICE_REVOKED -> GuardrailBanner(
                title = "This device was removed",
                body = "Server check-ins have stopped. Protection on this phone is shown separately. Set up this phone again to report.",
                tone = BannerTone.Warning,
            )
            HeartbeatReportingState.KEY_INVALIDATED -> GuardrailBanner(
                title = "Check-in key unavailable",
                body = "Guardrail cannot sign server check-ins on this phone. Local protection is unchanged; set up this phone again to report.",
                tone = BannerTone.Warning,
            )
            HeartbeatReportingState.RECOVERY_REQUIRED -> GuardrailBanner(
                title = "Check-in needs attention",
                body = "Guardrail could not safely continue this phone’s check-in sequence. Local protection is unchanged. Set up this phone again to report.",
                tone = BannerTone.Warning,
            )
            HeartbeatReportingState.SESSION_REQUIRED -> GuardrailBanner(
                title = "Check-in paused",
                body = "Sign in to resume server check-ins. This does not change local protection.",
                tone = BannerTone.Info,
            )
            else -> Unit
        }
        PolicyCard(snapshot = snapshot, onViewAll = onViewDetails)
        ContactsCard(
            snapshot = snapshot,
            onManage = onManageContacts,
            onInvite = onInviteContact,
        )
        RecentActivityCard(snapshot = snapshot, onViewAll = onOpenActivity)
    }
}

@Composable
private fun HomeTopBar(deviceName: String, onSelectDevice: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StateIcon(ProtectionState.PROTECTED, GuardrailColors.Blue600, 28.dp)
        Text(
            text = "Guardrail",
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.weight(1f))
        Surface(
            onClick = onSelectDevice,
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Phone,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = deviceName,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PolicyCard(snapshot: AppSnapshot, onViewAll: () -> Unit) {
    val offline = snapshot.protection?.displayState == ProtectionState.OFFLINE_OR_UNREACHABLE
    GuardrailCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (offline) "Last applied policy" else "Applied policy",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = snapshot.policy?.let { "Version ${it.policyVersion}" }
                        ?: if (snapshot.protection?.localReason == ProtectionReason.PASS_THROUGH_NO_POLICY) {
                            "No filtering policy installed"
                        } else {
                            "Policy unavailable"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GuardrailTextButton(text = "See all", onClick = onViewAll)
        }
        if (offline) {
            Text(
                "Current enforcement not verified.",
                style = MaterialTheme.typography.labelMedium,
                color = GuardrailColors.Warning700,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        snapshot.policy?.let { policy ->
            PolicyRow("Known adult domains", policy.adultContent)
            PolicyRow("Adult ads", policy.adultAds)
            PolicyRow("Safe search", policy.safeSearch)
        } ?: Text("No policy is available yet.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "Rows describe the last applied configuration, not a guarantee of current enforcement.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContactsCard(
    snapshot: AppSnapshot,
    onManage: () -> Unit,
    onInvite: () -> Unit,
) {
    val accepted = snapshot.acceptedContacts
    val pending = snapshot.pendingContacts
    GuardrailCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Trusted contacts", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${accepted.size} accepted · ${pending.size} pending",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GuardrailTextButton(
                text = if (accepted.isEmpty() && pending.isEmpty()) "Invite someone" else "Manage",
                onClick = if (accepted.isEmpty() && pending.isEmpty()) onInvite else onManage,
            )
        }
        if (accepted.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                accepted.take(4).forEach { contact ->
                    ContactAvatar(contact.name, size = 30.dp)
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    "Two-sided consent is required for every alert.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                "No one is being notified. Trusted contacts are optional.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecentActivityCard(snapshot: AppSnapshot, onViewAll: () -> Unit) {
    val contactNames = snapshot.contacts.associate { it.id to it.name }
    GuardrailCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Recent alert activity", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Email delivery attempts, not browsing history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GuardrailTextButton(text = "View activity", onClick = onViewAll)
        }
        val deliveries = snapshot.alertDeliveries.take(3)
        if (deliveries.isEmpty()) {
            Text(
                "No alert emails have been requested.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            deliveries.forEach { delivery ->
                DeliveryRow(
                    delivery = delivery,
                    contactName = contactNames[delivery.contactId] ?: "Former contact",
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        Text(
            "Sent means the email service accepted the message. It doesn’t confirm delivery or reading.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun ProtectionDetailsScreen(
    snapshot: AppSnapshot,
    onBack: () -> Unit,
    onCheckAgain: () -> Unit,
    onStopProtection: () -> Unit,
    onEnableProtection: () -> Unit,
    onStateGuide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val protection = snapshot.protection
    val state = protection?.displayState ?: ProtectionState.UNVERIFIED
    GuardrailScreen(
        title = "Protection status",
        onBack = onBack,
        modifier = modifier,
        topBarAction = {
            GuardrailTextButton(text = "Check", onClick = onCheckAgain)
        },
    ) {
        ProtectionStateBadge(state = state)
        Spacer(Modifier.height(12.dp))
        if (protection?.isDemo == true) {
            GuardrailBanner(
                title = "Sample protection data",
                body = "This is not a server or device result. Account and device fields are sample data; a DNS-only tunnel result is reported separately when this device runs one.",
                tone = BannerTone.Warning,
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(
            text = protectionLabel(state),
            style = MaterialTheme.typography.headlineLarge,
        )
        Text(
            text = "Local state: ${protection?.state?.name ?: "UNVERIFIED"}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = when {
                state == ProtectionState.DEGRADED &&
                    protection?.healthFreshness == HealthEvidenceFreshness.STALE ->
                    "The tunnel is still present, but the last successful DNS health check is older than " +
                        "${HealthEvidencePolicy.MAX_AGE_MINUTES} minutes. Guardrail cannot claim current DNS health from stale evidence."
                state == ProtectionState.DEGRADED &&
                    protection?.localReason == ProtectionReason.PASS_THROUGH_NO_POLICY ->
                    "The DNS tunnel is healthy, but no filtering policy is installed. Every valid query is passed through; this is not content filtering."
                state == ProtectionState.DEGRADED ->
                    "Some checks passed, but DNS forwarding or policy verification is incomplete."
                state == ProtectionState.PROTECTED ->
                    "A fresh tunnel, healthy DNS forwarding, and a verified filtering policy passed the last local check."
                state == ProtectionState.UNVERIFIED ->
                    "Guardrail hasn’t confirmed a fresh tunnel and the local checks yet."
                state == ProtectionState.DISABLED ->
                    "Protection is currently off on this phone."
                else ->
                    "No usable network or no recent check-in. This does not confirm protection was removed."
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailCard {
            Text("Evidence", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            EvidenceRow(
                "Last server check-in",
                snapshot.checkIn.lastSuccessfulAt?.let { relativeTime(it) } ?: "No check-in yet",
            )
            EvidenceRow(
                "Server reports",
                snapshot.checkIn.serverState?.let { protectionLabel(it) } ?: "No acknowledgement yet",
            )
            EvidenceRow("Check-in status", snapshot.checkIn.reporting.label())
            EvidenceRow(
                "Last health evidence",
                protection?.healthEvidenceAt?.let { relativeTime(it) } ?: "No successful check yet",
            )
            EvidenceRow("Health evidence", protection?.healthFreshness?.freshnessLabel() ?: "Unavailable")
            EvidenceRow("Evaluated", protection?.evaluatedAt?.let { exactTime(it) } ?: "Unavailable")
            EvidenceRow("Applied policy", protection?.policyVersion?.let { "Version $it" } ?: "Unavailable")
            EvidenceRow("Latest policy", protection?.policyVersionLatest?.let { "Version $it" } ?: "Unavailable")
        }
        Spacer(Modifier.height(12.dp))
        GuardrailCard {
            Text("Applied policy", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            snapshot.policy?.let { policy ->
                PolicyRow("Known adult domains", policy.adultContent)
                PolicyRow("Adult ads", policy.adultAds)
                PolicyRow("Safe search", policy.safeSearch)
                PolicyRow("Restricted YouTube", policy.youtubeRestrictedMode)
                PolicyRow("Known proxies", policy.knownProxies)
            } ?: Text("No policy is available yet.", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        GuardrailCard {
            Text("Local checks", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            EvidenceRow("Fresh tunnel", protection?.evidence?.freshTun.yesNo() ?: "Unavailable")
            EvidenceRow("Policy verified", protection?.evidence?.policyVerified.yesNo() ?: "Unavailable")
            EvidenceRow("Resolver healthy", protection?.evidence?.resolverHealthy.yesNo() ?: "Unavailable")
            EvidenceRow("DNS forwarding", protection?.evidence?.dnsForwardingHealthy.yesNo() ?: "Unavailable")
        }
        Spacer(Modifier.height(12.dp))
        GuardrailCard {
            Text("What this check covers", style = MaterialTheme.typography.headlineSmall)
            Text(
                "This phone’s own TUN descriptor, DNS forwarding health, and whether an approved filtering policy is installed. It does not inspect page content, images, or video inside apps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("What it does not cover", style = MaterialTheme.typography.headlineSmall)
            Text(
                "DoH/DoT or apps with hardcoded resolvers can bypass a DNS-only tunnel. HTTPS is not decrypted. No blocklist is installed in M4, so no site is blocked.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(20.dp))
        if (state == ProtectionState.DISABLED) {
            GuardrailPrimaryButton(text = "Turn on protection", onClick = onEnableProtection)
        } else {
            GuardrailPrimaryButton(text = "Check again", onClick = onCheckAgain)
            if (protection?.localReason == ProtectionReason.PASS_THROUGH_NO_POLICY ||
                protection?.localReason == ProtectionReason.UPSTREAM_FAILURE ||
                protection?.localReason == ProtectionReason.NETWORK_UNAVAILABLE ||
                protection?.localReason == ProtectionReason.HEALTH_EVIDENCE_STALE
            ) {
                GuardrailSecondaryButton(text = "Turn off protection", onClick = onStopProtection)
            }
        }
        GuardrailSecondaryButton(text = "How states work", onClick = onStateGuide)
        if (snapshot.preferences.paused) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Alerts are paused. Protection is not affected.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Boolean?.yesNo(): String = when (this) {
    true -> "Passed"
    false -> "Did not pass"
    null -> "Unavailable"
}

private fun HeartbeatReportingState.label(): String = when (this) {
    HeartbeatReportingState.NOT_STARTED -> "Not started"
    HeartbeatReportingState.CURRENT -> "Current"
    HeartbeatReportingState.RETRY_SCHEDULED -> "Temporary failure; retrying"
    HeartbeatReportingState.SESSION_REQUIRED -> "Sign in required"
    HeartbeatReportingState.ACCOUNT_DISABLED -> "Account disabled"
    HeartbeatReportingState.DEVICE_REVOKED -> "Device removed"
    HeartbeatReportingState.KEY_INVALIDATED -> "Key unavailable"
    HeartbeatReportingState.RECOVERY_REQUIRED -> "Setup required"
    HeartbeatReportingState.CONTRACT_ERROR -> "Check-in stopped"
    HeartbeatReportingState.STOPPED -> "Stopped"
}

private fun HealthEvidenceFreshness.freshnessLabel(): String = when (this) {
    HealthEvidenceFreshness.FRESH -> "Fresh"
    HealthEvidenceFreshness.STALE -> "Stale"
    HealthEvidenceFreshness.MISSING -> "No successful check yet"
    HealthEvidenceFreshness.INVALID -> "Invalid timestamp"
}

@Composable
fun DeviceSelectorScreen(
    devices: List<Device>,
    selectedDeviceId: String?,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    onManageDevices: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GuardrailScreen(title = "Choose a device", onBack = onBack, modifier = modifier) {
        Text(
            "Only the selected device gets a live status check. List states are last reported.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        val active = devices.filter { it.status == com.guardrail.core.model.DeviceStatus.ACTIVE }
        if (active.isEmpty()) {
            Text("No active devices.", style = MaterialTheme.typography.bodyLarge)
        } else {
            active.forEach { device ->
                val selected = device.id == selectedDeviceId
                Surface(
                    onClick = { onSelect(device.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    shape = MaterialTheme.shapes.large,
                    color = if (selected) GuardrailColors.Blue50 else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (selected) GuardrailColors.Blue200 else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Phone, contentDescription = null, modifier = Modifier.size(24.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(device.name, style = MaterialTheme.typography.bodyLarge)
                            ProtectionStateBadge(
                                state = device.lastReportedState,
                                prefix = "Last reported",
                            )
                            Text(
                                text = device.lastHeartbeatAt?.let { "Last check ${relativeTime(it)}" }
                                    ?: "No check-in yet",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = "Selected",
                                tint = GuardrailColors.Blue700,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        GuardrailTextButton(
            text = "Manage devices",
            onClick = onManageDevices,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
fun StateGuideScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GuardrailScreen(title = "What the states mean", onBack = onBack, modifier = modifier) {
        Text(
            "Guardrail uses five distinct states. Missing check-ins are not evidence of tampering.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        ProtectionState.entries.forEach { state ->
            StateGuideRow(state = state)
            Spacer(Modifier.height(10.dp))
        }
        GuardrailBanner(
            title = "Not reporting is not an accusation",
            body = "No recent check-in means Guardrail does not know the current state. It does not prove the protection was removed.",
            tone = BannerTone.Offline,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Missing alerts do not prove tampering either. Alerts are email delivery attempts, not a device event timeline.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
