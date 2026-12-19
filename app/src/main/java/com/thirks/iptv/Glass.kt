package com.thirks.iptv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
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
    .background(if (Theme.midnight && tint == Color.Transparent) Theme.panel.copy(alpha=0.84f) else tint, shape)
    .background(Brush.verticalGradient(if(Theme.midnight) listOf(Color(0x1484C5FF),Color(0x03265080)) else if(Theme.mode=="dark") listOf(Color(0x1CFFFFFF), Color(0x0AFFFFFF), Color(0x05FFFFFF)) else listOf(Color(0x23FFFFFF), Color(0x0DFFFFFF), Color(0x06FFFFFF))), shape)
    .background(if (focused) Theme.accent.copy(alpha=if(Theme.mode=="dark") 0.12f else 0.18f) else Color.Transparent, shape)
    .border(
        if (focused) 2.dp else 1.dp,
        if (focused) Brush.linearGradient(listOf(Color.White, Theme.accent.copy(alpha=0.9f)))
        else Brush.linearGradient(if(Theme.midnight) listOf(Color(0x3879B2DE),Color(0x1279B2DE)) else if(Theme.mode=="dark") listOf(Color(0x45FFFFFF), Color(0x18FFFFFF), Color(0x26FFFFFF)) else listOf(Color(0x58FFFFFF), Color(0x12FFFFFF))),
        shape)

/** Small layer-only animation: no remeasure, no bitmap blur, and no animated shadows. */
@Composable fun Modifier.focusLift(focused:Boolean, amount:Float=1.025f):Modifier {
    val scale by animateFloatAsState(if(focused) amount else 1f,animationSpec=tween(140),label="focusLift")
    return this.graphicsLayer { scaleX=scale;scaleY=scale }
}

/** Native, size-aware gradients; no raster texture, blur or enlarged background bitmap. */
fun Modifier.glassBackdrop(): Modifier = if(Theme.mode!="dark" && !Theme.midnight) legacyGlassBackdrop() else this.drawWithCache {
    val dark=Theme.mode=="dark"
    val background=if(dark) Brush.linearGradient(
        colors=listOf(Color(0xFF090B0F),Color(0xFF1B2028),Color(0xFF101319),Color(0xFF080A0E)),
        start=Offset.Zero,end=Offset(size.width,size.height)
    ) else Brush.linearGradient(listOf(Color(0xFF0C1E38),Color(0xFF102B4D),Theme.base),end=Offset(size.width,size.height))
    val radius=(size.maxDimension*0.85f).coerceAtLeast(1f)
    val center=Offset(size.width*0.82f,0f)
    val light=Brush.radialGradient(listOf(if(dark) Color(0x243E495A) else Theme.glow.copy(alpha=0.26f),Color.Transparent),center=center,radius=radius)
    val edge=Brush.verticalGradient(listOf(Color(0x08FFFFFF),Color.Transparent,Color(0x22000000)),endY=size.height.coerceAtLeast(1f))
    onDrawBehind {
        drawRect(background)
        drawRect(light)
        if(dark) drawRect(edge)
    }
}

/** Original backdrop for other themes. */
private fun Modifier.legacyGlassBackdrop(): Modifier = this
    .background(Brush.linearGradient(listOf(Theme.base, Theme.panel.copy(alpha=1f), Theme.base)))
    .drawBehind {
        fun glow(c: Color, x: Float, y: Float, r: Float) {
            val center = Offset(size.width * x, size.height * y)
            drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center = center, radius = r), radius = r, center = center)
        }
        val r = size.maxDimension * 0.55f
        if(Theme.mode=="dark") {
            glow(Theme.glow.copy(alpha=0.10f),0.95f,0.10f,r)
        } else {
            glow(Theme.accent.copy(alpha=0.24f), 0.10f, 0.05f, r)
            glow(Theme.glow.copy(alpha=0.32f), 0.95f, 0.50f, r)
            glow(Theme.accent.copy(alpha=0.14f), 0.25f, 1.00f, r)
        }
    }
