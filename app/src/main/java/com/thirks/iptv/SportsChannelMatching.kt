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
    EventLabel("Suggestion · coverage unconfirmed"),
    ClubChannel("Club channel · coverage unconfirmed"),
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
    private val linear = Regex("""(?:bbc (?:one|two|three|four|scotland|alba)|itv ?[1-4]?|stv|channel [45]|tnt sports (?:[1-4]|ultimate|box office)|sky sports (?:box office|main event|premier league|football|arena|mix|news|f1|golf|cricket)|sky sport(?: [1-9])?|hub premier(?: [1-9])?|espn(?: 2| deportes| u| news)?|usa network|nbc|universo|fox(?: sports [12])?|bein sports(?: [a-z0-9]+){0,3}|supersport [a-z ]+|sport tv [1-9])""")
    private val suggestions = Regex("""\b(?:sky sport[s]?|tnt sports|espn|bein sports|supersport|football|soccer)\b""")
    private val combatSuggestions = Regex("""\b(?:ufc|boxing|fight|combat|ppv|tnt sports|espn)\b""")
    private val sportsGuide = Regex("""(?i)\b(?:sports?|soccer|football|ufc|boxing|espn|dazn|ppv|bein|supersport)\b""")

    fun likelySportsGuide(channel: Channel) = sportsGuide.containsMatchIn(channel.name) ||
        sportsGuide.containsMatchIn(channel.group)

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
        "sky sports main events" -> "sky sports main event"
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

    private val territoryPrefix = Regex("""^\s*(?:\[)?([A-Za-z]{2,3})(?=[:| _\-\]])""")
    private val territorySuffix = Regex("""(?i)\((UK|GB|IE|US)\)\s*$""")
    private val nonTerritories = setOf("EPL","EFL","SPL","UCL","UEL","FHD","UHD","HD","SD")
    private val feedPrefix = Regex("""^(?:(?:uk|gb|vip|sd|hd|fhd|uhd|4k|8k)\s+)+""")
    private val feedQualitySuffix = Regex("""(?: (?:sd|hd|full hd|fhd|uhd|4k|8k|1080p|2160p|720p|hdr10|hdr|hevc))+$""")

    internal fun channelTerritory(channel: Channel): String =
        sequenceOf(channel.country,territoryPrefix.find(channel.name)?.groupValues?.get(1).orEmpty(),
            territorySuffix.find(channel.name)?.groupValues?.get(1).orEmpty(),
            territoryPrefix.find(channel.group)?.groupValues?.get(1).orEmpty())
            .filter { it.isNotBlank() }.map(::territory).firstOrNull { it !in nonTerritories }.orEmpty()

    private fun coversRegion(broadcast: EventBroadcast, region: String): Boolean {
        if (region.isBlank()) return false
        return when (val listed = territory(broadcast.territory)) {
            "WORLDWIDE" -> true
            "UK IRELAND", "UK AND IRELAND", "UNITED KINGDOM AND IRELAND" -> region in setOf("UK","IE")
            else -> listed==region
        }
    }

    private data class Record(val territory: String, val service: String)
    // Weak keys leave ownership with the visible catalogue, never a global channel list.
    private val records = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Channel,Record>())
    private fun record(c: Channel): Record = records[c] ?: Record(channelTerritory(c), computeService(c)).also { records[c] = it }
    private fun channelService(c: Channel) = record(c).service
    private fun computeService(c: Channel) =
        serviceName(regionalSuffix.replace(SportIdentity.canonical(LiveIdentity.displayName(c)),"")
            .replace(feedPrefix,"").replace(feedQualitySuffix,"")).replace(" ","")

    internal fun listingMatch(c: Channel, b: EventBroadcast, region: String): Boolean {
        if (!b.linear || blockedService.containsMatchIn(b.service) || blockedService.containsMatchIn(c.name) ||
            !coversRegion(b,region)) return false
        return channelService(c) == serviceName(b.service).replace(" ","")
    }

    private fun eligible(c: Channel) =
        c.type=="live" && c.url.isNotBlank() && c.name.any(Char::isLetterOrDigit) &&
            !c.name.trimStart().startsWith("No event streaming",ignoreCase=true) && !c.name.trimStart().startsWith("#") && !excluded.containsMatchIn(c.name+" "+c.group) &&
            !timeShift.containsMatchIn(c.name)

    private fun streamingLabel(c: Channel, b: EventBroadcast, region: String) =
        region=="UK" && b.streaming==true && coversRegion(b,region) &&
            channelService(c)==serviceName(b.service).replace(" ","")

    private fun combatLabel(event: SportEvent, label: String): Boolean {
        val scheduled = eventNumber.find(event.title)?.groupValues?.get(1)
        val listed = eventNumber.find(label)?.groupValues?.get(1)
        if (listed!=null && listed!=scheduled) return false
        if (listed!=null) return true
        val headliner = if (event.kind=="boxing") featuredBoxingMain(event) else billedBouts(event).firstOrNull()
        if (headliner==null) return Sports.listedFixture(event,label)
        val text = " ${SportIdentity.canonical(label)} "
        val fighters = listOf(headliner.first,headliner.second).map(SportIdentity::canonical)
        if (fighters.all { " $it " in text }) return true
        val surnames = fighters.map { it.substringAfterLast(' ') }
        return surnames.distinct().size==2 && surnames.all { it.length>=3 && " $it " in text }
    }

    fun featuredCoverage(event: SportEvent, channels: List<Channel>, broadcasts: List<EventBroadcast>): FeaturedCoverage {
        val uk = broadcasts.filter { coversRegion(it,"UK") }
        var availability = 0
        for (channel in channels) {
            if (!eligible(channel)) continue
            val region = record(channel).territory
            val score = when {
                region=="UK" && uk.any { listingMatch(channel,it,region) } -> 12
                Sports.listedFixture(event,channel.name) -> if (region=="UK") 10 else 8
                uk.any { streamingLabel(channel,it,region) } -> 4
                else -> 0
            }
            availability = maxOf(availability,score)
            if (availability==12) break
        }
        return FeaturedCoverage(uk.isNotEmpty(),availability)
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
        return if (event.kind in setOf("ufc","boxing")) combatLabel(event,programme.title)
            else Sports.listedFixture(event,programme.title)
    }

    /** Team-only feeds are suggestions, never proof that a fixture is broadcast. */
    internal fun teamChannel(event:SportEvent,c:Channel):Boolean {
        if(event.kind!="football" || excluded.containsMatchIn(c.name+" "+c.group) || timeShift.containsMatchIn(c.name))return false
        val name=SportIdentity.canonical(LiveIdentity.displayName(c))
            .replace(Regex("""^(?:(?:epl|efl|l1|l2|league one|league two|premier league|championship|ucl|uel|uk|gb)\s+)+"""),"")
            .replace(Regex("""(?:\s+(?:uk|gb|hd|fhd|uhd|4k|1080p|720p|tv|channel|club tv))+$"""),"")
            .trim()
        val club = when (name) {
            "mutv", "mu tv" -> "Manchester United"
            "lfctv", "lfc tv" -> "Liverpool"
            "chelsea tv" -> "Chelsea"
            else -> name
        }
        return listOf(event.home,event.away).any { it.isNotBlank() && Sports.exactTeamName(club,it) }
    }

    private fun indexedBroadcasts(broadcasters: List<EventBroadcast>, combat: Boolean) =
        broadcasters.filter { listing ->
            listing.linear && !blockedService.containsMatchIn(listing.service) &&
                (!combat || !listing.segment.equals("Prelims",true) && !listing.segment.equals("Early prelims",true))
        }.groupBy { serviceName(it.service).replace(" ","") }

    private fun broadcasterMatch(channel: Channel, listing: EventBroadcast, region: String) =
        SportsChannelMatch(channel,ChannelEvidence.Broadcaster,
            listOf(listing.service,listing.source,listing.segment).filter(String::isNotBlank).joinToString(" · "),
            region,listing.logo)

    /** Match TV listings directly against channel names without reading the programme guide. */
    fun listedBroadcasterCandidates(event: SportEvent, live: List<Channel>, broadcasters: List<EventBroadcast>): List<SportsChannelMatch> {
        if (event.phase in setOf("post","cancelled") || excluded.containsMatchIn(event.liveStatus)) return emptyList()
        val indexed = indexedBroadcasts(broadcasters,event.kind in setOf("ufc","boxing"))
        if (indexed.isEmpty()) return emptyList()
        return live.mapNotNull { channel ->
            if (!eligible(channel) || blockedService.containsMatchIn(channel.name)) return@mapNotNull null
            val listings = indexed[channelService(channel)] ?: return@mapNotNull null
            val region = record(channel).territory
            val listing = listings.firstOrNull { coversRegion(it,region) } ?: return@mapNotNull null
            broadcasterMatch(channel,listing,region)
        }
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
        val combat = event.kind in setOf("ufc","boxing")
        val listings = if (combat) broadcasters.filterNot { it.segment.equals("Prelims",true) || it.segment.equals("Early prelims",true) }
            else broadcasters
        val indexed = indexedBroadcasts(listings,combat)
        val indexedRights = rights.groupBy { serviceName(it.listing.service).replace(" ","") }
        return live.mapNotNull { c ->
            if (!eligible(c)) return@mapNotNull null
            val region = record(c).territory
            val service = if ((indexed.isNotEmpty() || indexedRights.isNotEmpty()) &&
                !blockedService.containsMatchIn(c.name)) channelService(c) else ""
            val guide = programmes(c)
            val broadcaster = indexed[service]?.firstOrNull { coversRegion(it,region) }
            val exact = guide.firstOrNull { guideMatch(event,it) }
            if (exact!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.Guide,exact.title,region,broadcaster?.logo)
            if (guide.any { it.start<=event.start && it.stop>event.start && matchup.containsMatchIn(it.title) })
                return@mapNotNull null
            if (broadcaster!=null) return@mapNotNull broadcasterMatch(c,broadcaster,region)
            val right = indexedRights[service]?.firstOrNull { it.listing.linear && coversRegion(it.listing,region) }
            if (right!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.Rights,
                "${event.league} · ${right.firstYear}–${right.lastYear} · ${right.listing.source}",region)
            val byName = if (combat) combatLabel(event,c.name) else Sports.listedFixture(event,c.name)
            if (byName) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.EventLabel,"Event name in channel label",region)
            val streaming = if (combat && region=="UK") listings.firstOrNull { streamingLabel(c,it,region) } else null
            if (streaming!=null) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.EventLabel,
                "${streaming.service} in channel label",region)
            if (combat && region=="UK" && channelService(c)=="dazn1" && listings.any {
                coversRegion(it,region) && serviceName(it.service) in setOf("dazn","dazn ppv","dazn 1")
            }) return@mapNotNull SportsChannelMatch(c,ChannelEvidence.EventLabel,"UK DAZN 1 · check live coverage",region)
            val pattern = if (combat) combatSuggestions else suggestions
            val team = teamChannel(event,c)
            if (!team && !pattern.containsMatchIn(SportIdentity.canonical(c.name))) return@mapNotNull null
            SportsChannelMatch(c,if (team) ChannelEvidence.ClubChannel else ChannelEvidence.Suggestion,
                if (team) "Team name in channel label" else "Sports channel name",region)
        }
    }

    internal fun watchPriority(match: SportsChannelMatch): Int = when (match.evidence) {
        ChannelEvidence.Guide, ChannelEvidence.Broadcaster -> if (match.territory=="UK") 0 else 1
        ChannelEvidence.Linked -> 2
        ChannelEvidence.Rights -> 3
        ChannelEvidence.EventLabel -> 4
        ChannelEvidence.ClubChannel -> 5
        ChannelEvidence.Suggestion -> 6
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
