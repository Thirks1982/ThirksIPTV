package com.thirks.iptv

import android.content.Context

/** Shared football visibility and fetch selection. An old empty set retains its legacy defaults. */
internal object SportsCompetitionPrefs {
    private const val STORE = "home_football"
    private const val CUSTOM = "competition_selection_custom"
    fun selected(ctx: Context): Set<String> {
        val prefs = ctx.getSharedPreferences(STORE, 0)
        val saved = prefs.getStringSet("competitions", emptySet()).orEmpty().toSet()
        return if (prefs.getBoolean(CUSTOM, false)) saved else saved.ifEmpty { Sports.homeLeagues.keys }
    }
    fun includes(ctx: Context, slug: String): Boolean = slug in selected(ctx)
    fun save(ctx: Context, selections: Set<String>) {
        ctx.getSharedPreferences(STORE, 0).edit()
            .putBoolean(CUSTOM, true).putStringSet("competitions", selections.toSet()).apply()
    }
    fun country(slug: String): String = when (slug.substringBefore('.')) {
        "eng" -> "England"
        "sco" -> "Scotland"
        "esp" -> "Spain"
        "ger" -> "Germany"
        "ita" -> "Italy"
        "fra" -> "France"
        "uefa" -> "Continental"
        "fifa", "intl", "conmebol", "concacaf", "afc", "caf" -> "International"
        else -> slug.substringBefore('.').uppercase()
    }
}
