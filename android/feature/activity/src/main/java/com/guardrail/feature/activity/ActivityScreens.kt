package com.guardrail.feature.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.guardrail.core.designsystem.DeliveryRow
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailCard
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.StateIcon
import com.guardrail.core.designsystem.alertClassLabel
import com.guardrail.core.designsystem.deliveryStatusLabel
import com.guardrail.core.designsystem.exactTime
import com.guardrail.core.model.Contact
import com.guardrail.core.model.Delivery
import com.guardrail.core.model.ProtectionState
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ActivityScreen(
    deliveries: List<Delivery>,
    contacts: List<Contact>,
    onOpenInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val names = contacts.associate { it.id to it.name }
    var selected by remember { mutableStateOf<Delivery?>(null) }
    GuardrailScreen(
        title = "Activity",
        modifier = modifier,
        topBarAction = {
            IconButton(onClick = onOpenInfo) {
                Icon(Icons.Filled.Info, contentDescription = "How alerts work")
            }
        },
    ) {
        Text(
            "This shows alert emails Guardrail tried to send. It does not show browsing history or every protection check.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        if (deliveries.isEmpty()) {
            GuardrailCard {
                Text("No alert emails yet.", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "That’s normal. Guardrail only sends when an allowed alert condition occurs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val today = LocalDate.now()
            deliveries.groupBy {
                it.createdAt.atZone(ZoneId.systemDefault()).toLocalDate()
            }.forEach { (date, rows) ->
                Text(
                    dateLabel(date, today),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                rows.forEach { delivery ->
                    DeliveryRow(
                        delivery = delivery,
                        contactName = names[delivery.contactId] ?: "Former contact",
                        onClick = { selected = delivery },
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        StatusLegend()
        Spacer(Modifier.height(8.dp))
        Text(
            "Sent means the email service accepted the message. It doesn’t confirm it was delivered or read. Newest 100 delivery rows only.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    selected?.let { delivery ->
        AlertDetailsDialog(
            delivery = delivery,
            contactName = names[delivery.contactId] ?: "Former contact",
            onDismiss = { selected = null },
        )
    }
}

@Composable
private fun StatusLegend() {
    GuardrailCard {
        Text("Status legend", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Queued — waiting to hand off. Trying again — a retry is scheduled. Handed to email service — relay has it. Email service accepted — relay accepted it, not proof of delivery or reading. Couldn’t send — no further attempt.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun dateLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
}

@Composable
private fun AlertDetailsDialog(
    delivery: Delivery,
    contactName: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(alertClassLabel(delivery.deliveryClass)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Contact: $contactName", style = MaterialTheme.typography.bodyMedium)
                Text("Status: ${deliveryStatusLabel(delivery.status)}", style = MaterialTheme.typography.bodyMedium)
                Text("Attempts: ${delivery.attempts}", style = MaterialTheme.typography.bodyMedium)
                Text("Created: ${exactTime(delivery.createdAt)}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "This is a delivery record, not proof that the email was read or that the phone is currently in this state.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
fun AlertTypesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GuardrailScreen(title = "How alerts work", onBack = onBack, modifier = modifier) {
        Text(
            "Alerts are email notices about protection state. They are not a feed of what you browse.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        AlertTypeCard(
            state = ProtectionState.OFFLINE_OR_UNREACHABLE,
            title = "Phone not reporting",
            body = "No recent signed heartbeat. The cause is unknown; this is not a tampering conclusion.",
        )
        AlertTypeCard(
            state = ProtectionState.DISABLED,
            title = "Protection turned off",
            body = "The device reported that filtering is off. This may be a user or operating-system action.",
        )
        AlertTypeCard(
            state = ProtectionState.DEGRADED,
            title = "Protection integrity problem",
            body = "The device reported an integrity failure with evidence. The UI never receives browsing content.",
        )
        AlertTypeCard(
            state = ProtectionState.DEGRADED,
            title = "Filtering unavailable",
            body = "The device reported that filtering is not fully active. This delivery class maps to the filtering consent key.",
        )
        AlertTypeCard(
            state = ProtectionState.PROTECTED,
            title = "Protection restored",
            body = "The device reported protection again after a gap.",
        )
        Spacer(Modifier.height(8.dp))
        GuardrailBanner(
            title = "Two keys are required",
            body = "The contact must allow the class and you must permit it. An eligible alert can still be grouped or capped by the server.",
            tone = BannerTone.Info,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Guardrail never includes domains, URLs, page titles, app names, or browsing history in an alert. Delivery status is not a read receipt.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AlertTypeCard(
    state: ProtectionState,
    title: String,
    body: String,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StateIcon(state, GuardrailColors.Blue700, 22.dp)
                Text(title, style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
