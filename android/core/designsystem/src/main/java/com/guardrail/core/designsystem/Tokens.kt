package com.guardrail.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Verbatim values from Guardrail-Brand-Kit/tokens/guardrail-tokens.json v1.0. */
object GuardrailColors {
    val Blue50 = Color(0xFFEBF4FF)
    val Blue100 = Color(0xFFD6E8FF)
    val Blue200 = Color(0xFFADD1FF)
    val Blue300 = Color(0xFF75B1FF)
    val Blue500 = Color(0xFF0080FB)
    val Blue600 = Color(0xFF0066D6)
    val Blue700 = Color(0xFF0050AD)
    val Blue900 = Color(0xFF002552)

    val Midnight600 = Color(0xFF0A1F5C)
    val Midnight700 = Color(0xFF071E4A)
    val Midnight800 = Color(0xFF071636)
    val Midnight900 = Color(0xFF050F26)

    val Ink900 = Color(0xFF0B1430)
    val Slate500 = Color(0xFF5E7094)
    val Slate600 = Color(0xFF3F5073)
    val Neutral100 = Color(0xFFE8EFFB)
    val Neutral200 = Color(0xFFD3E5FB)
    val Neutral300 = Color(0xFFB7C5DE)
    val Neutral800 = Color(0xFF141F3D)

    val Ice = Color(0xFFF4F8FF)
    val White = Color(0xFFFFFFFF)
    val Cyan = Color(0xFF00F2FC)
    val Violet = Color(0xFF4915F8)
    val Violet100 = Color(0xFFE7E0FF)
    val Violet300 = Color(0xFFA58DFC)
    val Violet700 = Color(0xFF3410B8)

    val Success50 = Color(0xFFE6F6EC)
    val Success500 = Color(0xFF12A150)
    val Success700 = Color(0xFF0B7A3B)
    val Warning50 = Color(0xFFFFF4DB)
    val Warning500 = Color(0xFFF5A300)
    val Warning700 = Color(0xFF8A5A00)
    val Error50 = Color(0xFFFDECEC)
    val Error500 = Color(0xFFE5484D)
    val Error700 = Color(0xFFB42328)
    val Off50 = Color(0xFFE8EFFB)
    val Off500 = Color(0xFF5E7094)
    val Off700 = Color(0xFF3F5073)
    val Offline50 = Color(0xFFE7E0FF)
    val Offline500 = Color(0xFF4915F8)
    val Offline700 = Color(0xFF3A2A8F)
}

/**
 * Poppins and Inter binaries are not in the brand kit and must not be fetched at
 * runtime. The platform sans fallback is an explicit M1 visual limitation.
 */
private val GuardrailSans = FontFamily.SansSerif

val GuardrailTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 44.sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Normal,
        fontSize = 17.sp,
        lineHeight = 26.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = GuardrailSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 2.sp,
    ),
)

val GuardrailShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

data class GuardrailSpacing(
    val xs: androidx.compose.ui.unit.Dp = 4.dp,
    val sm: androidx.compose.ui.unit.Dp = 8.dp,
    val md: androidx.compose.ui.unit.Dp = 12.dp,
    val lg: androidx.compose.ui.unit.Dp = 16.dp,
    val xl: androidx.compose.ui.unit.Dp = 20.dp,
    val xxl: androidx.compose.ui.unit.Dp = 24.dp,
    val xxxl: androidx.compose.ui.unit.Dp = 32.dp,
    val huge: androidx.compose.ui.unit.Dp = 40.dp,
    val giant: androidx.compose.ui.unit.Dp = 48.dp,
)

val LocalGuardrailSpacing = staticCompositionLocalOf { GuardrailSpacing() }
