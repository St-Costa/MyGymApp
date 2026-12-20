package com.mygymapp.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Custom rest-day glyph: a crescent with two plus signs, matching the supplied reference. */
@Composable
fun RestDaySymbol(
    color: Color,
    background: Color,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRestDaySymbol(color, background)
        }
    }
}

private fun DrawScope.drawRestDaySymbol(color: Color, background: Color) {
    val min = size.minDimension
    val outerRadius = min * 0.46f
    val outerCenter = Offset(min * 0.46f, min * 0.54f)
    val cutoutRadius = min * 0.35f
    val cutoutCenter = Offset(min * 0.59f, min * 0.36f)

    // The overlapping background circle cuts the upper-right out of the solid disc and
    // leaves the same broad, low crescent as the reference icon.
    drawCircle(color, outerRadius, outerCenter)
    drawCircle(background, cutoutRadius, cutoutCenter)

    fun plus(center: Offset, arm: Float) {
        drawRect(color, Offset(center.x - arm * 0.5f, center.y - arm * 1.5f), androidx.compose.ui.geometry.Size(arm, arm * 3f))
        drawRect(color, Offset(center.x - arm * 1.5f, center.y - arm * 0.5f), androidx.compose.ui.geometry.Size(arm * 3f, arm))
    }

    plus(Offset(min * 0.70f, min * 0.13f), min * 0.065f)
    plus(Offset(min * 0.80f, min * 0.33f), min * 0.050f)
}
