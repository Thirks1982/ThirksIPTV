package com.thirks.iptv

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** "blue" (electric blue on navy) or "grey" (neutral transparent glass). Persisted and read reactively by Glass.kt. */
object Theme {
    private var p: android.content.SharedPreferences? = null
    var mode by mutableStateOf("aurora"); private set
    var posterSize by mutableStateOf("Medium"); private set
    val posterWidth: Int get() = when(posterSize) { "Small" -> 100; "Large" -> 160; else -> 128 }
    fun changePosterSize(size: String) { posterSize = size; p?.edit()?.putString("posterSize", size)?.apply() }
    fun init(ctx: Context) { p = ctx.getSharedPreferences("theme", 0); mode = when(val saved=p?.getString("mode", "aurora")) { "cinema", "adaptive", "grey" -> saved; else -> "aurora" }; posterSize = p?.getString("posterSize", "Medium") ?: "Medium" }
    private var artworkAccent by mutableStateOf<Color?>(null)
    fun updateArtworkAccent(c: Color?) { artworkAccent = c }
    val accent: Color get() = when(mode) { "cinema" -> Color(0xFFF2A66C); "grey" -> Color(0xFFCCD5DF); "adaptive" -> artworkAccent ?: Color(0xFF58DFFF); else -> Color(0xFF58DFFF) }
    val base: Color get() = when(mode) { "cinema" -> Color(0xFF1B1014); "grey" -> Color(0xFF17191C); else -> Color(0xFF080F20) }
    val panel: Color get() = when(mode) { "cinema" -> Color(0xE529191D); "grey" -> Color(0xE5212429); else -> Color(0xE5102036) }
    val glow: Color get() = when(mode) { "cinema" -> Color(0xFFB95030); "grey" -> Color(0xFF68717B); "adaptive" -> accent; else -> Color(0xFF7951C9) }
    fun set(m: String) { mode = m; p?.edit()?.putString("mode", m)?.apply() }
}
