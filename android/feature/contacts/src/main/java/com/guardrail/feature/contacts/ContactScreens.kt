package com.guardrail.feature.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.guardrail.core.designsystem.BannerTone
import com.guardrail.core.designsystem.ContactAvatar
import com.guardrail.core.designsystem.ContactRow
import com.guardrail.core.designsystem.ContactStatusChip
import com.guardrail.core.designsystem.DeliveryRow
import com.guardrail.core.designsystem.EmptyState
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailCard
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailConfirmDialog
import com.guardrail.core.designsystem.GuardrailPrimaryButton
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.GuardrailSecondaryButton
import com.guardrail.core.designsystem.GuardrailTextButton
import com.guardrail.core.designsystem.GuardrailTextField
import com.guardrail.core.designsystem.SectionHeader
import com.guardrail.core.designsystem.alertClassLabel
import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.Contact
import com.guardrail.core.model.ContactStatus
import com.guardrail.core.model.Delivery
import com.guardrail.core.model.NotificationPreferences

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactsScreen(
    contacts: List<Contact>,
    onInvite: () -> Unit,
    onContact: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by rememberSaveable { mutableStateOf(ContactFilter.ACTIVE) }
    val sorted = when (filter) {
        ContactFilter.ACTIVE -> contacts.filter { it.status == ContactStatus.ACCEPTED }
        ContactFilter.INVITATIONS -> contacts.filter { it.status == ContactStatus.PENDING }
        ContactFilter.ENDED -> contacts.filter { it.status == ContactStatus.REVOKED }
    }.sortedWith(
        compareBy(
            { it.status != ContactStatus.ACCEPTED },
            { it.status == ContactStatus.REVOKED },
            { it.name.lowercase() },
        ),
    )

    GuardrailScreen(
        title = "Trusted contacts",
        modifier = modifier,
        topBarAction = {
            GuardrailTextButton(text = "Invite", onClick = onInvite)
        },
    ) {
        Text(
            "People who can be told when protection needs attention.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "${contacts.count { it.status == ContactStatus.ACCEPTED }} of 5 contacts accepted",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ContactFilter.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = {
                        Text(
                            "${item.label} ${
                                contacts.count {
                                    when (item) {
                                        ContactFilter.ACTIVE -> it.status == ContactStatus.ACCEPTED
                                        ContactFilter.INVITATIONS -> it.status == ContactStatus.PENDING
                                        ContactFilter.ENDED -> it.status == ContactStatus.REVOKED
                                    }
                                }
                            }",
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (sorted.isEmpty()) {
            EmptyState(
                title = "No contacts here.",
                body = "Trusted contacts are optional. An alert is sent only when both people allow it.",
                actionLabel = "Invite someone",
                onAction = onInvite,
            )
        } else {
            sorted.forEach { contact ->
                ContactRow(contact = contact, onClick = { onContact(contact.id) })
                Spacer(Modifier.height(8.dp))
            }
        }
        Text(
            "Contact emails are visible only in the owner’s authenticated app. They never appear in alert emails.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class ContactFilter(val label: String) {
    ACTIVE("Active"),
    INVITATIONS("Invitations"),
    ENDED("Ended"),
}

@Composable
fun InviteContactScreen(
    onBack: () -> Unit,
    onSubmit: (String, String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var sent by rememberSaveable { mutableStateOf(false) }

    GuardrailScreen(title = "Invite a contact", onBack = onBack, modifier = modifier) {
        Text(
            "They’ll get an email from Guardrail with a link to review and accept. You’ll see when they accept.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        GuardrailTextField(
            value = name,
            onValueChange = { name = it; error = null },
            label = "Name",
            error = error,
        )
        Spacer(Modifier.height(12.dp))
        GuardrailTextField(
            value = email,
            onValueChange = { email = it; error = null },
            label = "Email",
            helper = "The invitation email is requested, not delivered by this app.",
        )
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            Text("What they can receive", style = MaterialTheme.typography.headlineSmall)
            AlertClass.entries.forEach { alertClass ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = GuardrailColors.Blue700,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(alertClassLabel(alertClass), style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "They choose their own consent. You’ll choose what you share after they accept. Both must be on.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Invitation links are single-use and expire. Guardrail never shows you the link or token.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailPrimaryButton(
            text = "Send invitation",
            enabled = name.isNotBlank() && email.isNotBlank(),
            onClick = {
                if (!email.contains("@")) {
                    error = "Enter a valid email."
                } else {
                    onSubmit(name.trim(), email.trim())
                    sent = true
                }
            },
        )
        GuardrailSecondaryButton(text = "Cancel", onClick = onBack)
    }

    if (sent) {
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Invitation requested") },
            text = {
                Text(
                    "The invitation is pending until they respond. It expires in 72 hours. If it doesn’t arrive, remove the contact and invite again later.",
                )
            },
            confirmButton = {
                TextButton(onClick = onDone) { Text("Done") }
            },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }
}

@Composable
fun ContactDetailScreen(
    contact: Contact?,
    deliveries: List<Delivery>,
    onBack: () -> Unit,
    onEditPermissions: () -> Unit,
    onSuspend: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (contact == null) {
        EmptyState(
            title = "This contact was removed.",
            body = "It may have been removed on another device.",
            actionLabel = "Back to contacts",
            onAction = onBack,
            modifier = modifier,
        )
        return
    }
    var dialog by remember { mutableStateOf<ContactAction?>(null) }
    val contactDeliveries = deliveries.filter { it.contactId == contact.id }.take(5)

    GuardrailScreen(title = "Contact", onBack = onBack, modifier = modifier) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContactAvatar(contact.name, size = 56.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(contact.name, style = MaterialTheme.typography.headlineSmall)
                Text(
                    contact.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                ContactStatusChip(contact.status)
            }
        }
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            when (contact.status) {
                ContactStatus.PENDING -> Text(
                    contact.inviteExpiresAt?.let { expiresAt ->
                        val relative = com.guardrail.core.designsystem.timeUntil(expiresAt)
                        "Waiting for them to review the invitation. Expires $relative (${com.guardrail.core.designsystem.exactTime(expiresAt)})."
                    } ?: "Waiting for them to review the invitation.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                ContactStatus.ACCEPTED -> Text(
                    "They agreed on ${contact.consentTimestamp?.let { com.guardrail.core.designsystem.exactTime(it) } ?: "an earlier date"}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                ContactStatus.REVOKED -> Text(
                    "This contact no longer receives alerts. Access ended.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (contact.status == ContactStatus.ACCEPTED) {
            Spacer(Modifier.height(16.dp))
            Text("What you both allow", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            AlertClass.entries.forEach { alertClass ->
                PermissionMatrixRow(
                    label = alertClassLabel(alertClass),
                    contactConsent = contact.consents[alertClass] == true,
                    ownerPermission = contact.ownerPermissions[alertClass] == true,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "An alert is eligible only when both sides allow it and the account is not paused.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        GuardrailCard {
            Text("Recent alert emails", style = MaterialTheme.typography.headlineSmall)
            if (contactDeliveries.isEmpty()) {
                Text(
                    "No alert emails have been requested for this contact.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                contactDeliveries.forEach { delivery ->
                    DeliveryRow(delivery, contact.name)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        when (contact.status) {
            ContactStatus.ACCEPTED -> {
                GuardrailPrimaryButton("Edit alert permissions", onEditPermissions)
                Spacer(Modifier.height(8.dp))
                GuardrailSecondaryButton("Suspend contact", { dialog = ContactAction.SUSPEND })
                GuardrailTextButton(
                    "Remove permanently",
                    { dialog = ContactAction.REMOVE },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
            else -> {
                GuardrailPrimaryButton("Remove contact", { dialog = ContactAction.REMOVE })
            }
        }
    }

    when (dialog) {
        ContactAction.SUSPEND -> GuardrailConfirmDialog(
            title = "Stop alerts for ${contact.name}?",
            body = "They will stop receiving new alert emails and their link will stop working. Their history stays visible. This can’t be undone; to restore access, remove them and invite them again.",
            confirmLabel = "Suspend contact",
            destructive = true,
            onConfirm = { dialog = null; onSuspend() },
            onDismiss = { dialog = null },
        )
        ContactAction.REMOVE -> GuardrailConfirmDialog(
            title = "Remove ${contact.name} permanently?",
            body = "This deletes their contact details, consent, and queued invitations or alerts. This can’t be undone.",
            confirmLabel = "Remove permanently",
            destructive = true,
            onConfirm = { dialog = null; onRemove() },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

private enum class ContactAction { SUSPEND, REMOVE }

@Composable
private fun PermissionMatrixRow(
    label: String,
    contactConsent: Boolean,
    ownerPermission: Boolean,
) {
    val effective = contactConsent && ownerPermission
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                if (contactConsent) "They allow" else "They opted out",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (ownerPermission) "You allow" else "You haven’t allowed it",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (effective) "On" else "Off",
            style = MaterialTheme.typography.labelMedium,
            color = if (effective) GuardrailColors.Success700 else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun AlertPreferencesScreen(
    contacts: List<Contact>,
    preferences: NotificationPreferences,
    onBack: () -> Unit,
    onPause: (Boolean) -> Unit,
    onPermission: (String, AlertClass, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pauseDialog by remember { mutableStateOf(false) }
    GuardrailScreen(title = "Alert preferences", onBack = onBack, modifier = modifier) {
        GuardrailCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pause all alert emails", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Stops new alert emails for every contact. Protection continues. Already-sent emails can’t be recalled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = preferences.paused,
                    onCheckedChange = { checked ->
                        if (checked) pauseDialog = true else onPause(false)
                    },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Per-contact permissions", style = MaterialTheme.typography.headlineSmall)
        Text(
            "The contact’s consent and your permission are separate. An alert is eligible only when both are on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        val accepted = contacts.filter { it.status == ContactStatus.ACCEPTED }
        if (accepted.isEmpty()) {
            EmptyState(
                title = "No accepted contacts.",
                body = "Invite someone to choose which alert classes you’re willing to share.",
            )
        } else {
            accepted.forEach { contact ->
                val owner = preferences.permissions[contact.id] ?: contact.ownerPermissions
                GuardrailCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ContactAvatar(contact.name)
                        Spacer(Modifier.size(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(contact.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${AlertClass.entries.count { contact.consents[it] == true && owner[it] == true }} of 5 active",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    AlertClass.entries.forEach { alertClass ->
                        val consent = contact.consents[alertClass] == true
                        val checked = owner[alertClass] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(alertClassLabel(alertClass), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (consent) "They allow" else "They haven’t opted in, so this won’t send yet.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                if (consent && checked) "On" else "Off",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (consent && checked) GuardrailColors.Success700 else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Switch(
                                checked = checked,
                                onCheckedChange = { onPermission(contact.id, alertClass, it) },
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        Text(
            "Changing a permission never changes what the contact agreed to. Contact consent is set on the invitation page.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (pauseDialog) {
        GuardrailConfirmDialog(
            title = "Pause alert emails?",
            body = "No new alert emails will be handed to the email service. Protection keeps running on your devices. Messages already sent can’t be recalled.",
            confirmLabel = "Pause alerts",
            destructive = true,
            onConfirm = {
                pauseDialog = false
                onPause(true)
            },
            onDismiss = { pauseDialog = false },
        )
    }
}
