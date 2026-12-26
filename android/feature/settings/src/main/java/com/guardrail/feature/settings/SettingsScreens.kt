package com.guardrail.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.guardrail.core.designsystem.BannerTone
import com.guardrail.core.designsystem.EmptyState
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailCard
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailConfirmDialog
import com.guardrail.core.designsystem.GuardrailDivider
import com.guardrail.core.designsystem.GuardrailPasswordField
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.GuardrailSecondaryButton
import com.guardrail.core.designsystem.GuardrailTextButton
import com.guardrail.core.designsystem.ProtectionStateBadge
import com.guardrail.core.designsystem.SectionHeader
import com.guardrail.core.designsystem.SettingsRow
import com.guardrail.core.designsystem.TimestampText
import com.guardrail.core.designsystem.exactTime
import com.guardrail.core.model.AppSnapshot
import com.guardrail.core.model.Device
import com.guardrail.core.model.DeviceStatus

@Composable
fun SettingsScreen(
    snapshot: AppSnapshot,
    deviceCount: Int?,
    onDevices: () -> Unit,
    onContacts: () -> Unit,
    onPreferences: () -> Unit,
    onPrivacy: () -> Unit,
    onAccount: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSignOut by remember { mutableStateOf(false) }
    val email = (snapshot.session as? com.guardrail.core.model.SessionState.SignedIn)?.email
    GuardrailScreen(title = "Settings", modifier = modifier) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = GuardrailColors.Midnight600,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Signed in", style = MaterialTheme.typography.labelMedium, color = GuardrailColors.Blue200)
                Text(
                    email ?: "Email unavailable on this device",
                    style = MaterialTheme.typography.bodyLarge,
                    color = GuardrailColors.White,
                )
                Text(
                    "No profile endpoint is available in this build.",
                    style = MaterialTheme.typography.labelMedium,
                    color = GuardrailColors.Blue200,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        SectionHeader("Protection")
        SettingsRow(
            title = "Devices",
            subtitle = "Manage phones registered to this account",
            value = deviceCount?.toString(),
            icon = Icons.Filled.Phone,
            onClick = onDevices,
        )
        SettingsRow(
            title = "Trusted contacts",
            subtitle = "People who can receive alerts",
            value = snapshot.contacts.count { it.status == com.guardrail.core.model.ContactStatus.ACCEPTED }.toString(),
            icon = Icons.Filled.Person,
            onClick = onContacts,
        )
        SettingsRow(
            title = "Alert preferences",
            subtitle = if (snapshot.preferences.paused) "Paused" else "Email alerts",
            icon = Icons.Filled.Notifications,
            onClick = onPreferences,
        )
        GuardrailDivider()
        SectionHeader("Privacy")
        SettingsRow(
            title = "Privacy & data",
            subtitle = "No browsing history. No page content.",
            icon = Icons.Filled.Lock,
            onClick = onPrivacy,
        )
        GuardrailDivider()
        SectionHeader("Account")
        SettingsRow(
            title = "Your account",
            subtitle = "Email and session",
            icon = Icons.Filled.Person,
            onClick = onAccount,
        )
        SettingsRow(
            title = "Sign out",
            icon = Icons.AutoMirrored.Filled.ExitToApp,
            onClick = { showSignOut = true },
            destructive = true,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "Guardrail 0.1.0 · M4 DNS-only preview",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (showSignOut) {
        SignOutDialog(onDismiss = { showSignOut = false }, onSignOut = onSignOut)
    }
}

@Composable
private fun SignOutDialog(onDismiss: () -> Unit, onSignOut: () -> Unit) {
    GuardrailConfirmDialog(
        title = "Sign out of Guardrail?",
        body = "You’ll need your email and password to sign in again. Protection on this phone is not changed by signing out.",
        confirmLabel = "Sign out",
        onConfirm = {
            onSignOut()
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    GuardrailScreen(title = "Privacy & data", onBack = onBack, modifier = modifier) {
        Text(
            "Guardrail never collects browsing history, page content, messages, or keystrokes.",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            Text("What Guardrail receives", style = MaterialTheme.typography.headlineSmall)
            Bullet("Device state, signed heartbeat time, and applied policy version.")
            Bullet("Protection event class and limited evidence codes.")
            Bullet("Account email, trusted-contact details, and email delivery status.")
        }
        Spacer(Modifier.height(10.dp))
        GuardrailCard {
            Text("What it never collects", style = MaterialTheme.typography.headlineSmall)
            Bullet("Domains, URLs, page titles, search terms, or browsing history.")
            Bullet("Screenshots, keystrokes, messages, precise location, or app contents.")
        }
        Spacer(Modifier.height(10.dp))
        GuardrailCard {
            Text("Filtering scope", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Guardrail filters supported DNS destinations only. It does not inspect page content, images, or video inside apps, or content in downloaded files.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        GuardrailBanner(
            title = "Legal copy is not final",
            body = "Retention windows, the full privacy policy, and support paths require product and legal approval before release.",
            tone = BannerTone.Warning,
        )
    }
}

@Composable
private fun Bullet(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = GuardrailColors.Success700,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun AccountScreen(
    email: String?,
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    onDeleteAccount: (password: String) -> Unit = {},
    deleting: Boolean = false,
    deleteError: String? = null,
    onDismissDeleteError: () -> Unit = {},
) {
    var showSignOut by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    GuardrailScreen(title = "Your account", onBack = onBack, modifier = modifier) {
        Text(
            email ?: "Email unavailable on this device",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            "Email used to sign in",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailCard {
            Text("Session", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Signed in on this phone. There is no device/session list endpoint in this build.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        GuardrailCard {
            Text("Password", style = MaterialTheme.typography.headlineSmall)
            Text(
                "To change your password, sign out and choose “Forgot password?” on the sign-in screen. We’ll email you a code.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(20.dp))
        GuardrailSecondaryButton(text = "Sign out", onClick = { showSignOut = true })
        Spacer(Modifier.height(28.dp))
        GuardrailCard {
            Text("Delete account", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Deletes your account and everything in it at once: your devices and their history, your protection settings, and your trusted contacts. Contacts who accepted your invitation get one email saying the account was deleted. This can’t be undone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            GuardrailTextButton(
                text = "Delete account…",
                onClick = { showDelete = true },
                enabled = email != null,
            )
        }
    }
    if (showSignOut) {
        SignOutDialog(onDismiss = { showSignOut = false }, onSignOut = onSignOut)
    }
    if (showDelete) {
        DeleteAccountDialog(
            deleting = deleting,
            error = deleteError,
            onDelete = onDeleteAccount,
            onDismiss = {
                showDelete = false
                onDismissDeleteError()
            },
        )
    }
}

@Composable
private fun DeleteAccountDialog(
    deleting: Boolean,
    error: String?,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text("Delete your Guardrail account?") },
        text = {
            Column {
                Text(
                    "Enter your password to confirm. Protection on this phone keeps running until you turn it off or uninstall Guardrail, but nobody will receive reports from it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                GuardrailPasswordField(
                    value = password,
                    onValueChange = { password = it },
                    error = error,
                    enabled = !deleting,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onDelete(password) },
                enabled = !deleting && password.isNotEmpty(),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(if (deleting) "Deleting…" else "Delete account")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !deleting) {
                Text("Cancel")
            }
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
fun DevicesScreen(
    devices: List<Device>,
    onBack: () -> Unit,
    onDevice: (String) -> Unit,
    onAddDevice: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    error: String? = null,
    onRetry: () -> Unit = {},
    canResetIdentity: Boolean = false,
    onResetIdentity: () -> Unit = {},
) {
    val active = devices.filter { it.status == DeviceStatus.ACTIVE }
    val removed = devices.filter { it.status == DeviceStatus.REVOKED }
    var confirmReset by remember { mutableStateOf(false) }
    GuardrailScreen(title = "Devices", onBack = onBack, modifier = modifier) {
        Text(
            "${active.size} of 10 active devices",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (loading && devices.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(12.dp))
                Text("Loading devices…", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(12.dp))
        }
        if (error != null) {
            GuardrailBanner(
                title = "Devices couldn’t be loaded",
                body = error,
                tone = BannerTone.Warning,
                actionLabel = "Retry",
                onAction = onRetry,
            )
            Spacer(Modifier.height(12.dp))
        }
        if (active.isEmpty() && !loading && error == null) {
            EmptyState(
                title = "No devices registered.",
                body = "Set up this phone to register a device identity.",
            )
        } else {
            active.forEach { device ->
                DeviceCard(device = device, onClick = { onDevice(device.id) })
                Spacer(Modifier.height(8.dp))
            }
        }
        GuardrailTextButton(
            text = "Add a device",
            onClick = onAddDevice,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        if (removed.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionHeader("Removed devices")
            removed.forEach { device ->
                DeviceCard(device = device, onClick = { onDevice(device.id) })
                Spacer(Modifier.height(8.dp))
            }
        }
        Text(
            "List states are last reported, not live. Removal stops reports and policy delivery but does not remotely disable filtering.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (canResetIdentity) {
            Spacer(Modifier.height(20.dp))
            GuardrailDivider()
            Spacer(Modifier.height(12.dp))
            GuardrailSecondaryButton(
                text = "Set up this phone again",
                onClick = { confirmReset = true },
            )
            Text(
                "This removes the local device identity and revokes this phone if it is still registered. Other devices are not affected.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (confirmReset) {
        GuardrailConfirmDialog(
            title = "Set up this phone again?",
            body = "Guardrail will revoke this phone’s device record if it still exists, delete the identity key from Android Keystore, and return you to device setup. You stay signed in.",
            confirmLabel = "Set up again",
            destructive = true,
            onConfirm = {
                confirmReset = false
                onResetIdentity()
            },
            onDismiss = { confirmReset = false },
        )
    }
}

@Composable
private fun DeviceCard(device: Device, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Phone,
                contentDescription = null,
                tint = if (device.status == DeviceStatus.ACTIVE) GuardrailColors.Blue700 else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (device.isCurrent) "This phone" else device.osVersion,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (device.status == DeviceStatus.ACTIVE) {
                    ProtectionStateBadge(device.lastReportedState, prefix = "Last reported")
                    TimestampText(device.lastHeartbeatAt, prefix = "Last check")
                } else {
                    Text(
                        "Removed ${device.revokedAt?.let { exactTime(it) } ?: ""}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun DeviceDetailScreen(
    device: Device?,
    onBack: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    error: String? = null,
    onRetry: () -> Unit = {},
) {
    if (device == null) {
        if (loading) {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(12.dp))
                Text("Loading device…", style = MaterialTheme.typography.bodyMedium)
            }
            return
        }
        EmptyState(
            title = if (error != null) "This device couldn’t be loaded." else "This device was removed.",
            body = error ?: "Return to the device list to refresh.",
            actionLabel = if (error != null) "Retry" else "Back",
            onAction = if (error != null) onRetry else onBack,
            modifier = modifier,
        )
        return
    }
    var confirm by remember { mutableStateOf(false) }
    GuardrailScreen(title = "Device", onBack = onBack, modifier = modifier) {
        if (error != null) {
            GuardrailBanner(
                title = "Couldn’t refresh this device",
                body = error,
                tone = BannerTone.Warning,
                actionLabel = "Retry",
                onAction = onRetry,
            )
            Spacer(Modifier.height(12.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Phone, contentDescription = null, modifier = Modifier.size(32.dp))
            Column {
                Text(device.name, style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${device.platform} · ${device.osVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (device.status == DeviceStatus.ACTIVE) {
            ProtectionStateBadge(device.lastReportedState, prefix = "Last reported")
            Spacer(Modifier.height(12.dp))
            Text(
                "This list state is last reported. A live status read is available from Home.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text("Removed", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            Text("Device details", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            DeviceMeta("App version", device.appVersion)
            DeviceMeta("Enrolled", exactTime(device.enrolledAt))
            DeviceMeta("Last check-in", device.lastHeartbeatAt?.let { exactTime(it) } ?: "No check-in yet")
            DeviceMeta("Applied policy", device.policyVersion?.let { "Version $it" } ?: "Unavailable")
            if (device.isCurrent) DeviceMeta("This phone", "Yes")
        }
        Spacer(Modifier.height(12.dp))
        GuardrailCard {
            Text("What removal does", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Guardrail stops accepting reports from this device. Its policy and alert delivery stop. This does not remotely turn off filtering on the phone, and no alert is sent to trusted contacts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (device.isCurrent) {
                Text(
                    "You’ll stay signed in on this account.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (device.status == DeviceStatus.ACTIVE) {
            Spacer(Modifier.height(20.dp))
            GuardrailSecondaryButton(text = "Remove device", onClick = { confirm = true })
        }
    }
    if (confirm) {
        GuardrailConfirmDialog(
            title = "Remove ${device.name}?",
            body = "Guardrail stops accepting reports from this device. This does not remotely turn off filtering, and no alert is sent to trusted contacts.",
            confirmLabel = "Remove device",
            destructive = true,
            onConfirm = {
                confirm = false
                onRemove(device.id)
                onBack()
            },
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun DeviceMeta(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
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
fun AddDeviceScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    GuardrailScreen(title = "Add another device", onBack = onBack, modifier = modifier) {
        Text(
            "Cross-device setup does not use a pairing code in this release.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            StepNumber(1, "Install Guardrail on the other phone.")
            StepNumber(2, "Sign in with this account.")
            StepNumber(3, "Choose Set up this phone and follow the protection steps.")
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "The device limit is 10 active devices. Adding a new phone does not move protection from an old one.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StepNumber(number: Int, text: String) {
    Row(
        modifier = Modifier.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = GuardrailColors.Blue50,
            border = BorderStroke(1.dp, GuardrailColors.Blue200),
        ) {
            Text(
                number.toString(),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = GuardrailColors.Blue700,
            )
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
