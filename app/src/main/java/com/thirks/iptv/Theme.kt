package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** "blue" (electric blue on navy) or "grey" (neutral transparent glass). Persisted and read reactively by Glass.kt. */
object Theme {
    private var p: android.content.SharedPreferences? = null
    var mode by mutableStateOf("blue"); private set
    var posterSize by mutableStateOf("Medium"); private set
    val posterWidth: Int get() = when(posterSize) { "Small" -> 100; "Large" -> 160; else -> 128 }
    fun changePosterSize(size: String) { posterSize = size; p?.edit()?.putString("posterSize", size)?.apply() }
    fun init(ctx: Context) { p = ctx.getSharedPreferences("theme", 0); mode = p?.getString("mode", "blue") ?: "blue"; posterSize = p?.getString("posterSize", "Medium") ?: "Medium" }
    fun set(m: String) { mode = m; p?.edit()?.putString("mode", m)?.apply() }
}
