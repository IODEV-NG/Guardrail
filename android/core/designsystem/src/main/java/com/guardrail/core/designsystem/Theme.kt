package com.guardrail.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private val LightScheme = lightColorScheme(
    primary = GuardrailColors.Blue600,
    onPrimary = GuardrailColors.White,
    primaryContainer = GuardrailColors.Blue50,
    onPrimaryContainer = GuardrailColors.Blue900,
    secondary = GuardrailColors.Midnight600,
    onSecondary = GuardrailColors.White,
    secondaryContainer = GuardrailColors.Blue100,
    onSecondaryContainer = GuardrailColors.Midnight600,
    background = GuardrailColors.Ice,
    onBackground = GuardrailColors.Ink900,
    surface = GuardrailColors.White,
    onSurface = GuardrailColors.Ink900,
    surfaceVariant = GuardrailColors.Blue50,
    onSurfaceVariant = GuardrailColors.Slate600,
    outline = GuardrailColors.Neutral200,
    outlineVariant = GuardrailColors.Neutral100,
    error = GuardrailColors.Error700,
    onError = GuardrailColors.White,
    errorContainer = GuardrailColors.Error50,
    onErrorContainer = GuardrailColors.Error700,
)

private val DarkScheme = darkColorScheme(
    primary = GuardrailColors.Blue300,
    onPrimary = GuardrailColors.Blue900,
    primaryContainer = GuardrailColors.Midnight600,
    onPrimaryContainer = GuardrailColors.Blue50,
    secondary = GuardrailColors.Blue100,
    onSecondary = GuardrailColors.Blue900,
    secondaryContainer = GuardrailColors.Neutral800,
    onSecondaryContainer = GuardrailColors.Blue50,
    background = GuardrailColors.Midnight900,
    onBackground = GuardrailColors.Ice,
    surface = GuardrailColors.Midnight800,
    onSurface = GuardrailColors.Ice,
    surfaceVariant = GuardrailColors.Neutral800,
    onSurfaceVariant = GuardrailColors.Neutral300,
    outline = GuardrailColors.Slate500,
    outlineVariant = GuardrailColors.Midnight600,
    error = GuardrailColors.Error500,
    onError = GuardrailColors.White,
    errorContainer = GuardrailColors.Midnight800,
    onErrorContainer = GuardrailColors.Error50,
)

@Composable
fun GuardrailTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalGuardrailSpacing provides GuardrailSpacing()) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = GuardrailTypography,
            shapes = GuardrailShapes,
            content = content,
        )
    }
}
