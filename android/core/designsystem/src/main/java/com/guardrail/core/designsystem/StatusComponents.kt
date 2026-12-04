package com.guardrail.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.HealthEvidencePolicy
import com.guardrail.core.model.ProtectionSnapshot
import com.guardrail.core.model.ProtectionState

@Composable
fun ProtectionStatusHero(
    snapshot: ProtectionSnapshot?,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = snapshot?.displayState ?: ProtectionState.UNVERIFIED
    val palette = protectionPalette(state)
    val label = protectionLabel(state)
    val definition = protectionDefinition(state)
    val heroShape = RoundedCornerShape(28.dp)
    val freshness = snapshot?.healthFreshness ?: HealthEvidenceFreshness.MISSING
    val cachedNote = if (snapshot?.isCached == true) {
        androidx.compose.ui.res.stringResource(R.string.state_cached_note)
    } else {
        null
    }
    val freshnessNote = when (freshness) {
        HealthEvidenceFreshness.STALE -> androidx.compose.ui.res.stringResource(
            R.string.state_health_stale_note,
            HealthEvidencePolicy.MAX_AGE_MINUTES,
        )
        HealthEvidenceFreshness.INVALID ->
            androidx.compose.ui.res.stringResource(R.string.state_health_invalid_note)
        HealthEvidenceFreshness.FRESH, HealthEvidenceFreshness.MISSING -> null
    }
    // Prefer the local health observation for "Last check". The device
    // heartbeat is display metadata, not proof of local DNS health.
    val lastCheckAt = snapshot?.healthEvidenceAt ?: snapshot?.lastHeartbeatAt
    val relative = lastCheckAt?.let { relativeTime(it) } ?: "No check-in yet"
    val exact = lastCheckAt?.let { exactTime(it) }
    val badgeLabel = when {
        snapshot == null -> null
        snapshot.isDemo -> "Sample"
        state == ProtectionState.DISABLED -> "Off"
        state == ProtectionState.OFFLINE_OR_UNREACHABLE -> "Offline"
        freshness == HealthEvidenceFreshness.STALE -> "Stale"
        freshness == HealthEvidenceFreshness.INVALID -> "Check invalid"
        !snapshot.isLive -> "Not live"
        else -> "Live"
    }
    val heroDescription = buildString {
        append("Protection status: $label. $definition. Last check $relative")
        if (exact != null) append(", $exact")
        append(".")
        if (badgeLabel != null) append(" Status: $badgeLabel.")
        if (cachedNote != null) append(" $cachedNote")
        if (freshnessNote != null) append(" $freshnessNote")
        if (snapshot?.isDemo == true) append(" Sample data, not a real device state.")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(heroShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(GuardrailColors.Midnight600, GuardrailColors.Midnight800),
                ),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(GuardrailColors.Cyan.copy(alpha = 0.18f), Color.Transparent),
                        center = Offset(size.width * 0.82f, size.height * 0.05f),
                        radius = size.width * 0.85f,
                    ),
                )
            }
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = heroDescription
                    heading()
                },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.heroAccent.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, palette.heroAccent.copy(alpha = 0.4f)),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        StateIcon(state = state, color = palette.heroAccent, size = 32.dp)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.headlineLarge,
                        color = GuardrailColors.White,
                    )
                    Text(
                        text = definition,
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardrailColors.White.copy(alpha = 0.82f),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (lastCheckAt == null) {
                        "No check-in yet"
                    } else {
                        "Last check $relative"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardrailColors.White.copy(alpha = 0.72f),
                )
                if (snapshot != null && badgeLabel != null) {
                    Spacer(Modifier.width(2.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = GuardrailColors.White.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = badgeLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = GuardrailColors.White.copy(alpha = 0.85f),
                        )
                    }
                }
            }
            if (cachedNote != null) {
                Text(
                    text = cachedNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardrailColors.White.copy(alpha = 0.78f),
                )
            }
            if (freshnessNote != null) {
                Text(
                    text = freshnessNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardrailColors.White.copy(alpha = 0.78f),
                )
            }
        }
        Button(
            onClick = onAction,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
                containerColor = GuardrailColors.White,
                contentColor = GuardrailColors.Midnight600,
            ),
        ) {
            Text(actionLabel, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun ProtectionStateBadge(
    state: ProtectionState,
    modifier: Modifier = Modifier,
    prefix: String? = null,
) {
    val palette = protectionPalette(state)
    val label = protectionLabel(state)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = palette.background,
        border = BorderStroke(1.dp, palette.border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StateIcon(state = state, color = palette.text, size = 16.dp)
            Text(
                text = prefix?.let { "$it: $label" } ?: label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.text,
            )
        }
    }
}

@Composable
fun StateGuideRow(state: ProtectionState, modifier: Modifier = Modifier) {
    val palette = protectionPalette(state)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = palette.background,
        border = BorderStroke(1.dp, palette.border),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            StateIcon(state = state, color = palette.text, size = 28.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = protectionLabel(state),
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.text,
                )
                Text(
                    text = protectionDefinition(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.text,
                )
            }
        }
    }
}

@Composable
fun PolicyRow(
    label: String,
    available: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            StateIcon(
                state = if (available) ProtectionState.PROTECTED else ProtectionState.DISABLED,
                color = if (available) GuardrailColors.Success700 else GuardrailColors.Off700,
                size = 22.dp,
            )
        }
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = if (available) "Configured" else "Unavailable",
            style = MaterialTheme.typography.labelMedium,
            color = if (available) GuardrailColors.Success700 else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun EvidenceRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1.15f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
