package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * "Glass" look: soft translucent panels with a bright top edge, floating over a deep gradient with colour glows.
 * The frosted effect is simulated with translucency and highlights. Real per-panel background blur is too heavy for Fire TV.
 */
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp), focused: Boolean = false, tint: Color = Color.Transparent): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(Color(0x20FFFFFF), Color(0x0AFFFFFF))), shape)
    .background(tint, shape)
    .background(if (focused) Theme.accent.copy(alpha=0.18f) else Color.Transparent, shape)
    .border(
        if (focused) 2.dp else 1.dp,
        if (focused) Brush.linearGradient(listOf(Color.White, Theme.accent.copy(alpha=0.9f)))
        else Brush.linearGradient(listOf(Color(0x45FFFFFF), Color(0x12FFFFFF))),
        shape)

/** App backdrop: deep indigo-to-teal gradient with three soft colour glows for the glass to sit on. */
fun Modifier.glassBackdrop(): Modifier = this
    .background(Brush.linearGradient(listOf(Theme.base, Theme.panel.copy(alpha=1f), Theme.base)))
    .drawBehind {
        fun glow(c: Color, x: Float, y: Float, r: Float) {
            val center = Offset(size.width * x, size.height * y)
            drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center = center, radius = r), radius = r, center = center)
        }
        val r = size.maxDimension * 0.55f
        glow(Theme.accent.copy(alpha=0.24f), 0.10f, 0.05f, r)
        glow(Theme.glow.copy(alpha=0.32f), 0.95f, 0.50f, r)
        glow(Theme.accent.copy(alpha=0.14f), 0.25f, 1.00f, r)
    }
