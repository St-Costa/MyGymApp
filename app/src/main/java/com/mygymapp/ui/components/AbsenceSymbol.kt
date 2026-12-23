package com.mygymapp.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mygymapp.data.model.AbsenceReason

/** A single-colour, hand-drawn absence glyph, in the same spirit as the sleep faces. */
@Composable
fun AbsenceSymbol(
    reason: AbsenceReason,
    color: Color,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawAbsenceSymbol(reason, color)
        }
    }
}

private fun DrawScope.drawAbsenceSymbol(reason: AbsenceReason, color: Color) {
    val stroke = Stroke(width = size.minDimension * 0.095f)
    when (reason) {
        AbsenceReason.TOO_TIRED -> {
            val left = size.width * 0.16f
            val top = size.height * 0.29f
            val width = size.width * 0.70f
            val height = size.height * 0.43f
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = CornerRadius(4f, 4f),
                style = stroke,
            )
            // Small battery terminal: an outlined, centred nub rather than a single stray line.
            drawRoundRect(
                color = color,
                topLeft = Offset(left + width - stroke.width * 0.1f, size.height * 0.43f),
                size = Size(size.width * 0.12f, size.height * 0.14f),
                cornerRadius = CornerRadius(1.5f, 1.5f),
            )
            val slotWidth = width * 0.18f
            for (i in 0 until 3) {
                val slotLeft = left + width * 0.16f + i * width * 0.25f
                drawRoundRect(
                    color = if (i == 0) color else color.copy(alpha = 0.28f),
                    topLeft = Offset(slotLeft, top + height * 0.25f),
                    size = Size(slotWidth, height * 0.50f),
                    cornerRadius = CornerRadius(2f, 2f),
                )
            }
        }
        AbsenceReason.BAD_WEATHER -> {
            val cloud = Path().apply {
                moveTo(size.width * 0.18f, size.height * 0.57f)
                cubicTo(size.width * 0.09f, size.height * 0.43f, size.width * 0.20f, size.height * 0.28f, size.width * 0.35f, size.height * 0.33f)
                cubicTo(size.width * 0.40f, size.height * 0.12f, size.width * 0.70f, size.height * 0.12f, size.width * 0.75f, size.height * 0.36f)
                cubicTo(size.width * 0.92f, size.height * 0.32f, size.width * 0.98f, size.height * 0.54f, size.width * 0.84f, size.height * 0.61f)
                lineTo(size.width * 0.22f, size.height * 0.61f)
                close()
            }
            drawPath(cloud, color, style = stroke)
            for (x in listOf(0.32f, 0.50f, 0.68f)) {
                drawLine(
                    color,
                    Offset(size.width * x, size.height * 0.73f),
                    Offset(size.width * (x - 0.10f), size.height * 0.92f),
                    strokeWidth = stroke.width,
                )
            }
        }
        AbsenceReason.ILL -> {
            val left = size.width * 0.16f
            val top = size.height * 0.28f
            val width = size.width * 0.68f
            val height = size.height * 0.54f
            // Draw the handle first: the case's top border then masks its lower ends,
            // leaving only the upper arch visible instead of a second little rectangle.
            val handle = Path().apply {
                moveTo(size.width * 0.38f, top + size.height * 0.02f)
                lineTo(size.width * 0.38f, size.height * 0.18f)
                quadraticTo(
                    size.width * 0.50f,
                    size.height * 0.06f,
                    size.width * 0.62f,
                    size.height * 0.18f,
                )
                lineTo(size.width * 0.62f, top + size.height * 0.02f)
            }
            drawPath(handle, color, style = stroke)
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = CornerRadius(4f, 4f),
                style = stroke,
            )
            drawLine(color, Offset(size.width * 0.50f, size.height * 0.42f), Offset(size.width * 0.50f, size.height * 0.68f), strokeWidth = stroke.width)
            drawLine(color, Offset(size.width * 0.37f, size.height * 0.55f), Offset(size.width * 0.63f, size.height * 0.55f), strokeWidth = stroke.width)
        }
        AbsenceReason.WORK -> {
            val handle = Path().apply {
                moveTo(size.width * 0.36f, size.height * 0.30f)
                lineTo(size.width * 0.36f, size.height * 0.20f)
                lineTo(size.width * 0.64f, size.height * 0.20f)
                lineTo(size.width * 0.64f, size.height * 0.30f)
            }
            drawPath(handle, color, style = stroke)
            drawRoundRect(
                color = color,
                topLeft = Offset(size.width * 0.14f, size.height * 0.30f),
                size = Size(size.width * 0.72f, size.height * 0.49f),
                cornerRadius = CornerRadius(size.minDimension * 0.06f),
                style = stroke,
            )
            drawLine(color, Offset(size.width * 0.16f, size.height * 0.49f), Offset(size.width * 0.84f, size.height * 0.49f), strokeWidth = stroke.width)
            drawLine(color, Offset(size.width * 0.50f, size.height * 0.46f), Offset(size.width * 0.50f, size.height * 0.56f), strokeWidth = stroke.width)
        }
    }
}
