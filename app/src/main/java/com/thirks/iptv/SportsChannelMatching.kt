package com.thirks.iptv

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

data class EventBroadcast(
    val territory: String,
    val service: String,
    val source: String,
    val linear: Boolean,
    val logo: String = "",
    val language: String = "",
    val segment: String = "",
    val streaming: Boolean? = null
)

internal data class CompetitionBroadcastRight(
    val listing: EventBroadcast,
    val firstYear: Int,
    val lastYear: Int
)

internal enum class ChannelEvidence(val label: String) {
    Linked("Manually linked"),
    Guide("Confirmed · programme guide"),
    Broadcaster("Confirmed · event broadcaster"),
    Rights("Competition rights · fixture unconfirmed"),
    Suggestion("Suggestion · coverage unconfirmed")
}

internal data class SportsChannelMatch(
    val channel: Channel,
    val evidence: ChannelEvidence,
    val reason: String,
    val territory: String,
    val logo: String? = null
)

internal object SportsChannelMatching {
    private val excluded = Regex("""(?i)\b(replays?|highlights|classics?|archive|review|recap|repeat|postponed|cancelled|canceled|encore)\b""")
    private val matchup = Regex("""(?i)\s(vs?\.?|at|versus)\s""")
    private val timeShift = Regex("""\+\s*\d""")
    private val linear = Regex("""(?:bbc (?:one|two|three|four|scotland|alba)|itv ?[1-4]?|stv|channel [45]|tnt sports (?:[1-4]|ultimate)|sky sports (?:main event|premier league|football|arena|mix|news|f1|golf|cricket)|sky sport(?: [1-9])?|hub premier(?: [1-9])?|espn(?: 2| deportes| u| news)?|usa network|nbc|universo|fox(?: sports [12])?|bein sports(?: [a-z0-9]+){0,3}|supersport [a-z ]+|sport tv [1-9])""")
    private val suggestions = Regex("""\b(?:sky sport[s]?|tnt sports|espn|bein sports|supersport|football|soccer)\b""")
    private val combatSuggestions = Regex("""\b(?:ufc|boxing|fight|combat|ppv|tnt sports|espn)\b""")
    private val rightsLine = Regex("""^(.+?)\s+-\s+(.+?)\s+\[(\d{4})-(\d{4})\]$""")
    private val eventNumber = Regex("""(?i)\bUFC\s+(\d+)\b""")
    private val regionalSuffix = Regex("""\s+(?:uk|gb|us|usa|ca|au|nz|ie|de|fr|es|it|br|in|en|english|spanish|french)$""")
    private val blockedService = Regex("""(?i)\+|\b(?:streaming|app|online|peacock|amazon|prime video|paramount|fight pass|dazn|discovery|fubo|stan|coupang|now tv)\b""")

    fun territory(value: String): String = when (val name = SportIdentity.canonical(value)) {
        "gb", "gbr", "uk", "united kingdom", "great britain" -> "UK"
        "us", "usa", "united states", "united states of america" -> "US"
        "ie", "irl", "ireland" -> "IE"
        "nz", "nzl", "new zealand" -> "NZ"
        "au", "aus", "australia" -> "AU"
        "ca", "can", "canada" -> "CA"
        "sg", "sgp", "singapore" -> "SG"
        "fr", "fra", "france" -> "FR"
        "de", "deu", "germany" -> "DE"
        "it", "ita", "italy" -> "IT"
        "es", "esp", "spain" -> "ES"
        "za", "zaf", "south africa" -> "ZA"
        else -> name.uppercase(Locale.ROOT)
    }

    fun serviceName(name: String): String = when (val clean = SportIdentity.canonical(name)) {
        "usa net", "usa network" -> "usa network"
        "espn2" -> "espn 2"
        "nz sky sport" -> "sky sport"
        "itv", "itv 1", "itv1" -> "itv1"
        else -> clean.replace(Regex("""^bt sport ([1-4])$"""), "tnt sports $1")
    }

    fun isStreamingService(name: String) = Regex("""(?i)\+|\b(?:dazn|netflix|prime video|paramount|peacock|tiktok|youtube|u-next|fight pass)\b""").containsMatchIn(name)

    fun isLinearService(name: String): Boolean =
        !blockedService.containsMatchIn(name) && linear.matches(serviceName(name))

    fun datedRights(e: SportEvent, raw: String): List<CompetitionBroadcastRight> {
        if (!SportIdentity.validTime(e.start)) return emptyList()
        val date = Instant.ofEpochMilli(e.start).atZone(ZoneOffset.UTC).toLocalDate()
        val rows = raw.lineSequence().mapNotNull { line ->
            val hit = rightsLine.matchEntire(line.trim()) ?: return@mapNotNull null
            val (region, service, first, last) = hit.destructured
            val from = first.toInt()
            val until = last.toInt()
            if (from !in 1900..2100 || until !in 1900..2100 || from >= until ||
                !isLinearService(service) || territory(region).isBlank()) return@mapNotNull null
            CompetitionBroadcastRight(EventBroadcast(region,service,DB,true),from,until)
        }.distinct().groupBy { territory(it.listing.territory) to serviceName(it.listing.service) }
        // The source gives years only. The first and last years can contain season boundaries.
        return rows.values.mapNotNull { entries ->
            entries.singleOrNull()?.takeIf {
                date >= LocalDate.of(it.firstYear+1,1,1) && date < LocalDate.of(it.lastYear,1,1)
            }
        }
    }

    internal fun channelTerritory(channel: Channel): String {
        val tag = Regex("""^\s*(?:\[)?([A-Za-z]{2,3})(?=[:| _\-\]])""")
        val raw=channel.country.ifBlank {tag.find(channel.name)?.groupValues?.get(1) ?: tag.find(channel.group)?.groupValues?.get(1).orEmpty()}
        return territory(raw).takeUnless{it in setOf("EPL","EFL","SPL","UCL","UEL","FHD","UHD","HD","SD")}.orEmpty()
    }

    internal fun listingMatch(c: Channel, b: EventBroadcast, region: String): Boolean {
        if (!b.linear || blockedService.containsMatchIn(b.service) || blockedService.containsMatchIn(c.name) ||
            region.isBlank() || region != territory(b.territory)) return false
        val feed = serviceName(regionalSuffix.replace(SportIdentity.canonical(LiveIdentity.displayName(c)),""))
        return feed.replace(" ","") == serviceName(b.service).replace(" ","")
    }

    fun guideMatch(event: SportEvent, programme: Prog): Boolean {
        if (event.startTimeKnown==false || !SportIdentity.validTime(event.start) || programme.stop<=programme.start ||
            programme.start >= event.start+Sports.duration(event) || programme.stop<=event.start ||
            programme.start < event.start-90*60_000L ||
            excluded.containsMatchIn(programme.title)) return false
        if (event.kind=="guide") return programme.start==event.start &&
            SportIdentity.canonical(event.title)==SportIdentity.canonical(programme.title)
        if (event.kind=="ufc") {
            val scheduled = eventNumber.find(event.title)?.groupValues?.get(1)
            val listed = eventNumber.find(programme.title)?.groupValues?.get(1)
            if (listed!=null && listed!=scheduled) return false
        }
        return Sports.listedFixture(event,programme.title)
    }

    /** Team-only feeds are suggestions, never proof that a fixture is broadcast. */
    internal fun teamChannel(event:SportEvent,c:Channel):Boolean {
        if(event.kind!="football" || excluded.containsMatchIn(c.name+" "+c.group) || timeShift.containsMatchIn(c.name))return false
        var name=SportIdentity.canonical(LiveIdentity.displayName(c))
        name=name.replace(Regex("""^(?:epl|efl|l1|l2|league one|league two|premier league|championship|ucl|uel|uk|gb)\s+"""),"").trim()
        name=name.replace(Regex("""\s+(?:uk|gb|hd|fhd|uhd|4k|1080p|720p)$"""),"").trim()
        return listOf(event.home,event.away).any{it.isNotBlank() && Sports.exactTeamName(name,it)}
    }

    /** Pure evidence selection. Playback preferences and measurements are applied afterwards. */
    fun candidates(
        event: SportEvent,
        live: List<Channel>,
        broadcasters: List<EventBroadcast>,
        rights: List<CompetitionBroadcastRight>,
        programmes: (Channel) -> List<Prog>
    ): List<SportsChannelMatch> {
        if (event.phase=="post" || excluded.containsMatchIn(event.liveStatus)) return emptyList()
        return live.mapNotNull { c ->
            if (c.type!="live" || c.url.isBlank() || c.name.none(Char::isLetterOrDigit) ||
                c.name.trimStart().startsWith("#") || excluded.containsMatchIn(c.name+" "+c.group) ||
                timeShift.containsMatchIn(c.name)) return@mapNotNull null
            val region = channelTerritory(c)
            val guide = programmes(c)
            val broadcaster = broadcasters.firstOrNull { listingMatch(c,it,region) }
            val exact = guide.firstOrNull { guideMatch(event,it) }
            if (exact!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.Guide,exact.title,region,broadcaster?.logo)
            if (guide.any { it.start<=event.start && it.stop>event.start && matchup.containsMatchIn(it.title) })
                return@mapNotNull null
            if (broadcaster!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.Broadcaster,
                listOf(broadcaster.service,broadcaster.source,broadcaster.segment).filter(String::isNotBlank).joinToString(" · "),region,broadcaster.logo)
            val right = rights.firstOrNull { listingMatch(c,it.listing,region) }
            if (right!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.Rights,
                "${event.league} · ${right.firstYear}–${right.lastYear} · ${right.listing.source}",region)
            val pattern = if (event.kind in setOf("ufc","boxing")) combatSuggestions else suggestions
            val byName = Sports.listedFixture(event,c.name)
            val team = teamChannel(event,c)
            if (!byName && !team && !pattern.containsMatchIn(SportIdentity.canonical(c.name))) return@mapNotNull null
            SportsChannelMatch(c,ChannelEvidence.Suggestion,
                if (byName) "Event name in channel label" else if(team) "Team name in channel label" else "Sports channel name",region)
        }
    }

    fun rank(candidates: List<SportsChannelMatch>, quality: LiveQuality): List<SportsChannelMatch> {
        val groups = candidates.groupBy { quality.key(it.channel) to it.territory }
        val preferred = groups.values.flatMap { group ->
            val strongest = group.minOf { it.evidence.ordinal }
            val eligible = group.filter { it.evidence.ordinal==strongest }.map { it.channel }
            listOfNotNull(quality.manualPreference(eligible.first(),eligible))
        }.toSet()
        val order = quality.ranked(candidates.map { it.channel }.distinct()).withIndex()
            .associate { it.value to it.index }
        return candidates.sortedWith(compareBy<SportsChannelMatch> { it.evidence }
            .thenBy { it.evidence==ChannelEvidence.Linked && !it.reason.startsWith("Linked for this match") }
            .thenBy { it.territory!="UK" }
            .thenBy { it.territory.isNotBlank() && it.territory!="UK" }
            .thenBy { it.channel !in preferred }
            .thenBy { order[it.channel] ?: Int.MAX_VALUE }
            .thenBy { it.channel.name })
    }
}
