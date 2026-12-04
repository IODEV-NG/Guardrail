package com.guardrail.core.designsystem

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.guardrail.core.model.ProtectionState

/**
 * Decorative shield glyph. The visible label and grouped semantics carry the
 * state, so this icon is deliberately not announced on its own.
 */
@Composable
fun StateIcon(
    state: ProtectionState,
    color: Color,
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val width = this.size.width
        val height = this.size.height
        val stroke = Stroke(
            width = width * 0.075f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val shield = Path().apply {
            moveTo(width * 0.5f, height * 0.08f)
            lineTo(width * 0.84f, height * 0.20f)
            lineTo(width * 0.84f, height * 0.50f)
            cubicTo(
                width * 0.84f,
                height * 0.70f,
                width * 0.69f,
                height * 0.84f,
                width * 0.50f,
                height * 0.93f,
            )
            cubicTo(
                width * 0.31f,
                height * 0.84f,
                width * 0.16f,
                height * 0.70f,
                width * 0.16f,
                height * 0.50f,
            )
            lineTo(width * 0.16f, height * 0.20f)
            close()
        }

        when (state) {
            ProtectionState.PROTECTED -> {
                drawPath(shield, color, style = stroke)
                val check = Path().apply {
                    moveTo(width * 0.35f, height * 0.51f)
                    lineTo(width * 0.46f, height * 0.62f)
                    lineTo(width * 0.67f, height * 0.38f)
                }
                drawPath(check, color, style = stroke)
            }

            ProtectionState.DEGRADED -> {
                clipPath(shield) {
                    drawRect(
                        color = color.copy(alpha = 0.24f),
                        topLeft = Offset(0f, 0f),
                        size = Size(width * 0.5f, height),
                    )
                }
                drawPath(shield, color, style = stroke)
                drawLine(
                    color = color,
                    start = Offset(width * 0.5f, height * 0.22f),
                    end = Offset(width * 0.5f, height * 0.77f),
                    strokeWidth = width * 0.065f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = color,
                    start = Offset(width * 0.38f, height * 0.54f),
                    end = Offset(width * 0.62f, height * 0.54f),
                    strokeWidth = width * 0.065f,
                    cap = StrokeCap.Round,
                )
            }

            ProtectionState.UNVERIFIED -> {
                val dotted = Stroke(
                    width = width * 0.06f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(width * 0.09f, width * 0.065f),
                    ),
                )
                drawPath(shield, color, style = dotted)
                val paint = Paint().apply {
                    isAntiAlias = true
                    this.color = color.toArgb()
                    textSize = width * 0.38f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val baseline = height * 0.68f
                drawContext.canvas.nativeCanvas.drawText("?", width * 0.5f, baseline, paint)
            }

            ProtectionState.DISABLED -> {
                drawPath(shield, color, style = stroke)
                drawLine(
                    color = color,
                    start = Offset(width * 0.27f, height * 0.77f),
                    end = Offset(width * 0.72f, height * 0.27f),
                    strokeWidth = width * 0.085f,
                    cap = StrokeCap.Round,
                )
            }

            ProtectionState.OFFLINE_OR_UNREACHABLE -> {
                drawPath(shield, color, style = stroke)
                val cloud = Path().apply {
                    moveTo(width * 0.31f, height * 0.59f)
                    cubicTo(
                        width * 0.25f,
                        height * 0.59f,
                        width * 0.23f,
                        height * 0.49f,
                        width * 0.31f,
                        height * 0.46f,
                    )
                    cubicTo(
                        width * 0.35f,
                        height * 0.36f,
                        width * 0.53f,
                        height * 0.38f,
                        width * 0.56f,
                        height * 0.47f,
                    )
                    cubicTo(
                        width * 0.69f,
                        height * 0.45f,
                        width * 0.75f,
                        height * 0.58f,
                        width * 0.68f,
                        height * 0.63f,
                    )
                    lineTo(width * 0.31f, height * 0.63f)
                }
                drawPath(cloud, color, style = Stroke(width = width * 0.055f, cap = StrokeCap.Round))
                drawLine(
                    color = color,
                    start = Offset(width * 0.30f, height * 0.69f),
                    end = Offset(width * 0.69f, height * 0.34f),
                    strokeWidth = width * 0.075f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
