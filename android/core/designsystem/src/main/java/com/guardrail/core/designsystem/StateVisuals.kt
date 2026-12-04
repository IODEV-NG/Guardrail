package com.guardrail.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.guardrail.core.model.ProtectionState

data class ProtectionPalette(
    val background: Color,
    val accent: Color,
    val text: Color,
    val border: Color,
    val heroAccent: Color,
)

@Composable
@ReadOnlyComposable
fun protectionPalette(state: ProtectionState): ProtectionPalette {
    val dark = isSystemInDarkTheme()
    val accent = when (state) {
        ProtectionState.PROTECTED -> GuardrailColors.Success500
        ProtectionState.DEGRADED -> GuardrailColors.Warning500
        ProtectionState.UNVERIFIED -> GuardrailColors.Blue500
        ProtectionState.DISABLED -> GuardrailColors.Off500
        ProtectionState.OFFLINE_OR_UNREACHABLE -> GuardrailColors.Offline500
    }
    val lightText = when (state) {
        ProtectionState.PROTECTED -> GuardrailColors.Success700
        ProtectionState.DEGRADED -> GuardrailColors.Warning700
        ProtectionState.UNVERIFIED -> GuardrailColors.Blue700
        ProtectionState.DISABLED -> GuardrailColors.Off700
        ProtectionState.OFFLINE_OR_UNREACHABLE -> GuardrailColors.Offline700
    }
    val lightBackground = when (state) {
        ProtectionState.PROTECTED -> GuardrailColors.Success50
        ProtectionState.DEGRADED -> GuardrailColors.Warning50
        ProtectionState.UNVERIFIED -> GuardrailColors.Blue50
        ProtectionState.DISABLED -> GuardrailColors.Off50
        ProtectionState.OFFLINE_OR_UNREACHABLE -> GuardrailColors.Offline50
    }
    return ProtectionPalette(
        background = if (dark) GuardrailColors.Neutral800 else lightBackground,
        accent = accent,
        text = if (dark) GuardrailColors.Ice else lightText,
        border = accent.copy(alpha = if (dark) 0.45f else 0.2f),
        heroAccent = when (state) {
            ProtectionState.PROTECTED -> GuardrailColors.Success500
            ProtectionState.DEGRADED -> GuardrailColors.Warning500
            ProtectionState.UNVERIFIED -> GuardrailColors.Blue300
            ProtectionState.DISABLED -> GuardrailColors.Neutral300
            ProtectionState.OFFLINE_OR_UNREACHABLE -> GuardrailColors.Violet300
        },
    )
}

@StringRes
fun protectionLabelRes(state: ProtectionState): Int = when (state) {
    ProtectionState.PROTECTED -> R.string.state_protected_label
    ProtectionState.DEGRADED -> R.string.state_degraded_label
    ProtectionState.UNVERIFIED -> R.string.state_unverified_label
    ProtectionState.DISABLED -> R.string.state_disabled_label
    ProtectionState.OFFLINE_OR_UNREACHABLE -> R.string.state_offline_label
}

@StringRes
fun protectionDefinitionRes(state: ProtectionState): Int = when (state) {
    ProtectionState.PROTECTED -> R.string.state_protected_definition
    ProtectionState.DEGRADED -> R.string.state_degraded_definition
    ProtectionState.UNVERIFIED -> R.string.state_unverified_definition
    ProtectionState.DISABLED -> R.string.state_disabled_definition
    ProtectionState.OFFLINE_OR_UNREACHABLE -> R.string.state_offline_definition
}

@Composable
@ReadOnlyComposable
fun protectionLabel(state: ProtectionState): String = stringResource(protectionLabelRes(state))

@Composable
@ReadOnlyComposable
fun protectionDefinition(state: ProtectionState): String =
    stringResource(protectionDefinitionRes(state))
