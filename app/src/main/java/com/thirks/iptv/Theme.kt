package com.thirks.iptv

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/** "blue" (electric blue on navy) or "grey" (neutral transparent glass). Persisted and read reactively by Glass.kt. */
object Theme {
    private var p: android.content.SharedPreferences? = null
    var mode by mutableStateOf("aurora"); private set
    var posterSize by mutableStateOf("Medium"); private set
    var tvDensity by mutableStateOf("Standard"); private set
    val tvScale:Float get()=when(tvDensity) { "Compact"->0.90f; "Large"->1.13f; else->1f }
    val tvRowPadding:Int get()=when(tvDensity) { "Compact"->3; "Large"->7; else->4 }
    val tvLogoSize:Int get()=when(tvDensity) { "Compact"->24; "Large"->36; else->29 }
    fun changeTvDensity(value:String) { if(value in listOf("Compact","Standard","Large")) { tvDensity=value; p?.edit()?.putString("tvDensity",value)?.apply() } }
    fun tvTypography():Typography {
        val t=Typography()
        val scale=tvScale
        fun fit(style:TextStyle,size:Int,line:Int)=style.copy(fontSize=(size*scale).sp,lineHeight=(line*scale).sp)
        return t.copy(
            headlineLarge=fit(t.headlineLarge,30,36),headlineMedium=fit(t.headlineMedium,25,30),headlineSmall=fit(t.headlineSmall,21,26),
            titleLarge=fit(t.titleLarge,19,24),titleMedium=fit(t.titleMedium,15,20),titleSmall=fit(t.titleSmall,13,17),
            bodyLarge=fit(t.bodyLarge,14,18),bodyMedium=fit(t.bodyMedium,13,17),bodySmall=fit(t.bodySmall,11,15),
            labelLarge=fit(t.labelLarge,12,16),labelMedium=fit(t.labelMedium,11,14),labelSmall=fit(t.labelSmall,10,13))
    }
    val posterWidth: Int get() = when(posterSize) { "Small" -> 100; "Large" -> 160; else -> 128 }
    fun changePosterSize(size: String) { posterSize = size; p?.edit()?.putString("posterSize", size)?.apply() }
    fun init(ctx: Context) { p = ctx.getSharedPreferences("theme", 0); mode = when(val saved=p?.getString("mode", "aurora")) { "cinema", "adaptive", "grey", "dark" -> saved; else -> "aurora" }; posterSize = p?.getString("posterSize", "Medium") ?: "Medium"; tvDensity=p?.getString("tvDensity","Standard")?.takeIf{it in listOf("Compact","Standard","Large")} ?: "Standard" }
    private var artworkAccent by mutableStateOf<Color?>(null)
    fun updateArtworkAccent(c: Color?) { artworkAccent = c }
    val accent: Color get() = when(mode) { "dark" -> Color(0xFFB1C8E0); "cinema" -> Color(0xFFF2A66C); "grey" -> Color(0xFFCCD5DF); "adaptive" -> artworkAccent ?: Color(0xFF58DFFF); else -> Color(0xFF58DFFF) }
    val base: Color get() = when(mode) { "dark" -> Color(0xFF080A0E); "cinema" -> Color(0xFF1B1014); "grey" -> Color(0xFF17191C); else -> Color(0xFF080F20) }
    val panel: Color get() = when(mode) { "dark" -> Color(0xEB181C24); "cinema" -> Color(0xE529191D); "grey" -> Color(0xE5212429); else -> Color(0xE5102036) }
    val glow: Color get() = when(mode) { "dark" -> Color(0xFF30394A); "cinema" -> Color(0xFFB95030); "grey" -> Color(0xFF68717B); "adaptive" -> accent; else -> Color(0xFF7951C9) }
    fun set(m: String) { mode = m; p?.edit()?.putString("mode", m)?.apply() }
}
