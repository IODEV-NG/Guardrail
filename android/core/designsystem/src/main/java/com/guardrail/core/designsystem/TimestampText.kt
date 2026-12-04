package com.guardrail.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val exactFormatter = DateTimeFormatter
    .ofPattern("d MMMM yyyy 'at' HH:mm", Locale.getDefault())
    .withZone(ZoneOffset.UTC)

fun relativeTime(then: Instant, now: Instant = Instant.now()): String {
    val seconds = Duration.between(then, now).seconds.coerceAtLeast(0)
    return when {
        seconds < 60 -> "Just now"
        seconds < 3_600 -> "${seconds / 60} min ago"
        seconds < 86_400 -> "${seconds / 3_600} hr ago"
        else -> "${seconds / 86_400} days ago"
    }
}

fun exactTime(then: Instant): String = exactFormatter.format(then) + " UTC"

fun timeUntil(instant: Instant, now: Instant = Instant.now()): String {
    val seconds = Duration.between(now, instant).seconds
    return when {
        seconds <= 0 -> "Expired"
        seconds < 60 -> "in less than a minute"
        seconds < 3_600 -> "in ${seconds / 60} min"
        seconds < 86_400 -> "in ${seconds / 3_600} hr"
        else -> "in ${seconds / 86_400} days"
    }
}

@Composable
fun TimestampText(
    instant: Instant?,
    modifier: Modifier = Modifier,
    prefix: String = "Last check",
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val text = if (instant == null) {
        "No check-in yet"
    } else {
        "$prefix ${relativeTime(instant)}"
    }
    val description = if (instant == null) {
        "No check-in yet"
    } else {
        "$prefix ${relativeTime(instant)}, ${exactTime(instant)}"
    }
    Text(
        text = text,
        modifier = modifier.semantics { contentDescription = description },
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}
