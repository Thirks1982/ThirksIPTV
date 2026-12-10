package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
    .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x12FFFFFF))), shape)
    .background(tint, shape)
    .background(if (focused) Color(0x6638BDF8) else Color.Transparent, shape)
    .border(
        if (focused) 4.dp else 1.dp,
        if (focused) Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFF00C8FF)))
        else Brush.linearGradient(listOf(Color(0x77FFFFFF), Color(0x0EFFFFFF))),
        shape)

/** App backdrop: deep indigo-to-teal gradient with three soft colour glows for the glass to sit on. */
fun Modifier.glassBackdrop(): Modifier = this
    .background(if (Theme.mode == "grey") Brush.linearGradient(listOf(Color(0xFF17191C), Color(0xFF212429), Color(0xFF1B1D21)))
                else Brush.linearGradient(listOf(Color(0xFF060A1C), Color(0xFF0E1A3F), Color(0xFF07263F))))
    .drawBehind {
        fun glow(c: Color, x: Float, y: Float, r: Float) {
            val center = Offset(size.width * x, size.height * y)
            drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center = center, radius = r), radius = r, center = center)
        }
        val r = size.maxDimension * 0.55f
        if (Theme.mode == "grey") { glow(Color(0x33FFFFFF), 0.10f, 0.05f, r); glow(Color(0x22FFFFFF), 0.95f, 0.50f, r); glow(Color(0x18FFFFFF), 0.25f, 1.00f, r) }
        else { glow(Color(0x6638BDF8), 0.10f, 0.05f, r); glow(Color(0x559B5CFF), 0.95f, 0.50f, r); glow(Color(0x4422D3EE), 0.25f, 1.00f, r) }
    }
