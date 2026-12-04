package com.guardrail.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.Contact
import com.guardrail.core.model.ContactStatus
import com.guardrail.core.model.Delivery
import com.guardrail.core.model.DeliveryClass
import com.guardrail.core.model.DeliveryStatus

fun alertClassLabel(value: DeliveryClass): String = when (value) {
    DeliveryClass.OFFLINE -> "Phone not reporting"
    DeliveryClass.TAMPERED -> "Protection integrity problem"
    DeliveryClass.FILTERING_UNAVAILABLE -> "Filtering unavailable"
    DeliveryClass.DISABLED -> "Protection turned off"
    DeliveryClass.RECOVERY -> "Protection restored"
    DeliveryClass.INVITATION -> "Invitation"
}

fun alertClassLabel(value: AlertClass): String = when (value) {
    AlertClass.OFFLINE -> "Phone not reporting"
    AlertClass.TAMPERED -> "Protection integrity problem"
    AlertClass.FILTERING -> "Filtering unavailable"
    AlertClass.DISABLED -> "Protection turned off"
    AlertClass.RECOVERY -> "Protection restored"
}

fun deliveryStatusLabel(value: DeliveryStatus): String = when (value) {
    DeliveryStatus.PENDING -> "Queued"
    DeliveryStatus.RETRYING -> "Trying again"
    DeliveryStatus.HANDED_OFF -> "Handed to email service"
    DeliveryStatus.SENT -> "Email service accepted"
    DeliveryStatus.DEAD -> "Couldn’t send"
}

fun contactStatusLabel(value: ContactStatus): String = when (value) {
    ContactStatus.PENDING -> "Pending"
    ContactStatus.ACCEPTED -> "Accepted"
    ContactStatus.REVOKED -> "Access ended"
}

@Composable
fun ContactAvatar(name: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val initials = name.trim().split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "?" }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(size),
            shape = CircleShape,
            color = GuardrailColors.Blue100,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardrailColors.Blue700,
                )
            }
        }
    }
}

@Composable
fun ContactStatusChip(status: ContactStatus, modifier: Modifier = Modifier) {
    val (background, foreground) = when (status) {
        ContactStatus.ACCEPTED -> GuardrailColors.Success50 to GuardrailColors.Success700
        ContactStatus.PENDING -> GuardrailColors.Warning50 to GuardrailColors.Warning700
        ContactStatus.REVOKED -> GuardrailColors.Off50 to GuardrailColors.Off700
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = background,
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.2f)),
    ) {
        Text(
            text = contactStatusLabel(status),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
        )
    }
}

@Composable
fun ContactRow(
    contact: Contact,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 72.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContactAvatar(contact.name)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = contact.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = contact.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when (contact.status) {
                    ContactStatus.ACCEPTED -> {
                        Text(
                            text = "${contact.activeAlertCount()} of 5 alert types active",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        contact.consentTimestamp?.let { acceptedAt ->
                            Text(
                                text = "Accepted ${relativeTime(acceptedAt)}",
                                modifier = Modifier.semantics {
                                    contentDescription = "Accepted ${relativeTime(acceptedAt)}, ${exactTime(acceptedAt)}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    ContactStatus.PENDING -> contact.inviteExpiresAt?.let { expiresAt ->
                        Text(
                            text = "Expires ${timeUntil(expiresAt)}",
                            modifier = Modifier.semantics {
                                contentDescription = "Expires ${timeUntil(expiresAt)}, ${exactTime(expiresAt)}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ContactStatus.REVOKED -> Text(
                        text = "Access ended",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ContactStatusChip(contact.status)
        }
    }
}

@Composable
fun DeliveryStatusChip(status: DeliveryStatus, modifier: Modifier = Modifier) {
    val (background, foreground) = when (status) {
        DeliveryStatus.SENT -> GuardrailColors.Success50 to GuardrailColors.Success700
        DeliveryStatus.HANDED_OFF -> GuardrailColors.Blue50 to GuardrailColors.Blue700
        DeliveryStatus.PENDING -> GuardrailColors.Blue50 to GuardrailColors.Blue700
        DeliveryStatus.RETRYING -> GuardrailColors.Warning50 to GuardrailColors.Warning700
        DeliveryStatus.DEAD -> GuardrailColors.Off50 to GuardrailColors.Off700
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = background,
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.2f)),
    ) {
        Text(
            text = deliveryStatusLabel(status),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
        )
    }
}

@Composable
fun DeliveryRow(
    delivery: Delivery,
    contactName: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val container = if (onClick == null) {
        Modifier
    } else {
        Modifier
    }
    Surface(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = modifier
            .fillMaxWidth()
            .then(container),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            val state = when (delivery.deliveryClass) {
                DeliveryClass.OFFLINE -> com.guardrail.core.model.ProtectionState.OFFLINE_OR_UNREACHABLE
                DeliveryClass.TAMPERED -> com.guardrail.core.model.ProtectionState.DEGRADED
                DeliveryClass.FILTERING_UNAVAILABLE -> com.guardrail.core.model.ProtectionState.DEGRADED
                DeliveryClass.DISABLED -> com.guardrail.core.model.ProtectionState.DISABLED
                DeliveryClass.RECOVERY -> com.guardrail.core.model.ProtectionState.PROTECTED
                DeliveryClass.INVITATION -> com.guardrail.core.model.ProtectionState.UNVERIFIED
            }
            val palette = protectionPalette(state)
            StateIcon(state = state, color = palette.text, size = 24.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = alertClassLabel(delivery.deliveryClass),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (delivery.attempts > 1) {
                        "$contactName · ${delivery.attempts} attempts"
                    } else {
                        contactName
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = relativeTime(delivery.createdAt),
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                contentDescription = "${relativeTime(delivery.createdAt)}, ${exactTime(delivery.createdAt)}"
                            },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DeliveryStatusChip(delivery.status)
                }
            }
        }
    }
}

