package com.thirks.iptv

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

internal enum class AppTypeface(val id: String, val label: String) {
    Android("android", "Android default"),
    Inter("inter", "Inter"),
    Manrope("manrope_inter", "Manrope headings + Inter");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: Android
    }
}

private val inter = FontFamily(
    Font(R.font.inter_400, FontWeight.Normal),
    Font(R.font.inter_500, FontWeight.Medium),
    Font(R.font.inter_600, FontWeight.SemiBold),
    Font(R.font.inter_700, FontWeight.Bold)
)
private val manrope = FontFamily(
    Font(R.font.manrope_400, FontWeight.Normal),
    Font(R.font.manrope_500, FontWeight.Medium),
    Font(R.font.manrope_600, FontWeight.SemiBold),
    Font(R.font.manrope_700, FontWeight.Bold)
)

internal fun Typography.withTypeface(typeface: AppTypeface): Typography {
    if (typeface == AppTypeface.Android) return this
    val headings = if (typeface == AppTypeface.Manrope) manrope else inter
    return copy(
        displayLarge = displayLarge.copy(fontFamily = headings),
        displayMedium = displayMedium.copy(fontFamily = headings),
        displaySmall = displaySmall.copy(fontFamily = headings),
        headlineLarge = headlineLarge.copy(fontFamily = headings),
        headlineMedium = headlineMedium.copy(fontFamily = headings),
        headlineSmall = headlineSmall.copy(fontFamily = headings),
        titleLarge = titleLarge.copy(fontFamily = headings),
        titleMedium = titleMedium.copy(fontFamily = headings),
        titleSmall = titleSmall.copy(fontFamily = headings),
        bodyLarge = bodyLarge.copy(fontFamily = inter),
        bodyMedium = bodyMedium.copy(fontFamily = inter),
        bodySmall = bodySmall.copy(fontFamily = inter),
        labelLarge = labelLarge.copy(fontFamily = inter),
        labelMedium = labelMedium.copy(fontFamily = inter),
        labelSmall = labelSmall.copy(fontFamily = inter)
    )
}
