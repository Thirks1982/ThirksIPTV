package com.thirks.iptv

import java.net.URLEncoder
import kotlin.math.abs

private val eventNumber = Regex("""(?i)\bufc[\s-]*([0-9]+)\b""")
private val resultClip = Regex("""\b(highlights?|full fight|free fight|knockouts?|recap|all goals)\b""")
private val fightBuildUp = Regex("""\b(preview|press conference|weigh ins?|face off|countdown|prelims?)\b""")

private fun footballNames(term: String): Set<String> {
    val club = SportIdentity.team(term)
    val variants = Sports.variants(club).toMutableSet()
    when (club) {
        "manchester united" -> variants.addAll(listOf("manutd", "mufc"))
        "manchester city" -> variants.add("mcfc")
        "tottenham hotspur" -> variants.add("spurs")
        "brighton hove albion", "brighton and hove albion" -> variants.add("brighton")
        "nottingham forest" -> variants.addAll(listOf("nottm forest", "nott m forest"))
        "paris saint germain" -> variants.add("psg")
    }
    return variants.filterTo(mutableSetOf()) { it.length >= 3 && it !in setOf("united","utd","city","fc") }
}

/** Local detail filters only. Compare complete words so one club or partial surname cannot match a fixture. */
internal fun sportsVideoResults(
    videos: List<YouTubeVideo>, ids: Set<String>, group: VideoGroup, terms: List<String>,
    teams: Boolean = false, eventTime: Long? = null, ufcTitle: String? = null
): List<YouTubeVideo> {
    val football = group == VideoGroup.Football
    val number = ufcTitle?.let { eventNumber.find(it)?.groupValues?.get(1) }
    val aliases = terms.map { term ->
        if (football) footballNames(term) else setOf(SportIdentity.canonical(term)).filter { it.length >= 2 }
    }
    data class Hit(val video: YouTubeVideo, val pair: Boolean, val featured: Boolean,
                   val tnt: Boolean, val distance: Long)
    val hits = videos.mapNotNull { v ->
        if (v.channel !in ids) return@mapNotNull null
        val distance = if (eventTime == null) 0L else abs(v.published-eventTime)
        if (distance > 21*DAY_MS) return@mapNotNull null
        val text = " "+SportIdentity.canonical(v.title)+" "
        val named = aliases.map { names -> names.any { " $it " in text } }
        val pair = named.isNotEmpty() && if (teams) named.any { it } else named.all { it }
        val tag = if (number != null) eventNumber.find(v.title)?.groupValues?.get(1) else null
        if (tag != null && tag != number) return@mapNotNull null
        if (!pair && tag == null) return@mapNotNull null
        val featured = eventTime != null && (resultClip.containsMatchIn(text) ||
            (!football && v.published < eventTime && fightBuildUp.containsMatchIn(text)))
        Hit(v,pair,featured,ufcTitle != null && v.channel == TNT_FIGHT_SPORTS,distance)
    }
    return hits.sortedWith(compareByDescending<Hit> { it.pair }
        .thenByDescending { it.featured }
        .thenByDescending { it.tnt }
        .thenBy { it.distance }
        .thenByDescending { it.video.published }).map { it.video }
}

internal fun tntFightSearch(terms: List<String>, event: String): String {
    val query = if (terms.size == 2) terms.joinToString(" vs ") else event
    return youtubeChannelLink(TNT_FIGHT_SPORTS) + "/search?query=" +
        URLEncoder.encode("$query highlights","UTF-8")
}
