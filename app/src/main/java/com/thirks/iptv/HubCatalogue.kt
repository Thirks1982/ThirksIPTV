package com.thirks.iptv

import com.google.gson.JsonObject
import java.io.BufferedReader
import java.time.LocalDate

internal data class HubService(val name:String,val region:String,val providers:Set<Int>) {
    val key get()="$name/$region"
    val worldwide get()=region=="WW"
    val isNetflix get()=name=="Netflix"
    val marketLabel get()=if(worldwide) "Worldwide" else "UK"
    val offerRegion get()=if(worldwide) java.util.Locale.getDefault().country.ifBlank { "GB" } else region
    fun discover(page:Int):String {
        val selection=if(worldwide) "" else "watch_region=$region&with_watch_providers=${providers.sorted().joinToString("%7C")}&"
        val offers=if(worldwide) "" else "with_watch_monetization_types=flatrate&"
        return selection+offers+"include_adult=false&sort_by=popularity.desc&page=$page"
    }

    // Missing regional data does not establish withdrawal.
    fun subscription(response:JsonObject):Boolean? {
        val offers=response.obj("results")?.obj(region) ?: return null
        val list=offers.get("flatrate")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if(list.size()==0 || list.any { !it.isJsonObject || it.asJsonObject.number("provider_id")<=0 }) return null
        return list.any { it.asJsonObject.number("provider_id") in providers }
    }
}
internal val netflix=HubService("Netflix","GB",setOf(8,1796))

internal enum class HubRow(val label:String,vararg val genres:Int) {
    Featured("Featured"), Continue("Continue Watching"), Films("Top 10 Movies in the UK"), Shows("Top 10 TV Shows in the UK"),
    Added("Recently Added"), Movies("New Movies"), Series("New TV Shows"), Episodes("New Episodes"),
    Originals("Netflix Originals"), PopularMovies("Popular Movies"), PopularShows("Popular TV Shows"),
    Soon("Coming Soon"), Watch("My Watchlist"), Recommended("Recommended for You"),
    Action("Action & Adventure",28,12,10759), Comedy("Comedy",35), Crime("Crime & Thrillers",80,53),
    Drama("Drama",18), Docs("Documentaries",99), Fantasy("Sci-Fi & Fantasy",878,14,10765), Horror("Horror",27),
    Hbo("HBO Originals"), Max("Max Originals"), Warner("Warner Bros."), DC("DC"),
    Disney("Disney"), Pixar("Pixar"), Marvel("Marvel"), StarWars("Star Wars"), NatGeo("National Geographic"),
    Family("Family favourites"), Apple("Apple Originals"), OriginalFilms("Original movies"), OriginalShows("Original TV shows"),
    OriginalDocs("Original documentaries"), Paramount("Paramount Originals"), Showtime("Showtime"), Trek("Star Trek"), Nick("Nickelodeon")
}
internal data class HubPrefs(val enabled:Boolean=true,val order:List<HubRow> = standardRows,val hidden:Set<HubRow> = emptySet()) {
    fun encode()=order.joinToString("|") { (if(it in hidden) "-" else "")+it.name }
    fun move(row:HubRow,delta:Int):HubPrefs {
        val i=order.indexOf(row)
        return copy(order=order.toMutableList().apply { add((i+delta).coerceIn(0,lastIndex),removeAt(i)) })
    }
    companion object {
        fun decode(enabled:Boolean,raw:String,available:List<HubRow> = standardRows):HubPrefs {
            val ids=raw.split('|')
            val rows=available.associateBy { it.name }
            return HubPrefs(enabled,(ids.mapNotNull { rows[it.removePrefix("-")] }+available).distinct(),
                available.filterTo(mutableSetOf()) { "-"+it.name in ids })
        }
    }
}

internal data class HubTitle(val key:String,val name:String,val day:String,val poster:String,val backdrop:String,
    val genres:String,val popularity:Double,val added:Long=0,val unknown:Boolean=false,val overview:String="",val score:String="") {
    val movie get()=key.startsWith("movie/")
    val id get()=key.substringAfter('/')
    val type get()=if(movie) "movie" else "series"
    val year get()=day.take(4)
    fun channel()=Channel(name,"",type,poster,type="stremio",streamId="tmdb:$id",tmdbId=id,plot=overview,rating=score,releaseYear=year.ifBlank { null })
}
internal fun hubTitle(media:String,o:JsonObject):HubTitle {
    val movie=media=="movie"
    val id=o.number("id")
    val title=o.field(if(movie) "title" else "name")
    require(id>0 && title.isNotBlank())
    val art=o.field("backdrop_path").takeIf { it.matches(Regex("/[a-zA-Z0-9._-]+")) }
    return HubTitle("$media/$id",title.take(200),o.field(if(movie) "release_date" else "first_air_date"),
        o.posterUrl(),art?.let { "https://image.tmdb.org/t/p/w780$it" }.orEmpty(),
        o.getAsJsonArray("genre_ids").joinToString(",") { it.asInt.toString() },o.field("popularity").toDoubleOrNull() ?: 0.0,overview=o.field("overview").take(280),
        score=o.field("vote_average").toDoubleOrNull()?.takeIf { it>0 }?.let { String.format(java.util.Locale.UK,"%.1f",it) }.orEmpty())
}

internal data class HubRank(val week:String,val movie:Boolean,val rank:Int,val name:String,val edition:String)
internal fun ukChart(reader:BufferedReader,today:LocalDate):List<HubRank> {
    val header=reader.readLine().removePrefix("\uFEFF").split('\t')
    require(header.take(7)==listOf("country_name","country_iso2","week","category","weekly_rank","show_title","season_title"))
    var latest=""
    val rows=mutableListOf<HubRank>()
    var bytes=0
    reader.forEachLine { line ->
        bytes+=line.length+1
        require(bytes<=64*1024*1024 && line.length<=4096)
        if(line.startsWith("United Kingdom\tGB\t")) {
            val v=line.split('\t')
            val week=v[2]
            if(week>=latest) {
                val date=LocalDate.parse(week)
                require(date<=today && date.dayOfWeek.value==7 && v[3] in listOf("Films","TV"))
                if(week>latest) { latest=week;rows.clear() }
                val movie=v[3]=="Films"
                require(rows.size<20 && v[5].isNotBlank() && (movie || v[6].isNotBlank()))
                rows+=HubRank(week,movie,v[4].toInt(),v[5],if(movie) "" else v[6].removePrefix(v[5]+": "))
            }
        }
    }
    for(movie in listOf(true,false)) require(rows.filter { it.movie==movie }.map { it.rank }.sorted()==(1..10).toList())
    return rows.sortedBy { it.rank }
}

internal data class HubEntry(val title:HubTitle,val rank:HubRank?=null) {
    val key get()=rank?.let { "${title.key}/${it.rank}" } ?: title.key
}
internal class HubIndex(val titles:List<HubTitle>) {
    val byKey=titles.associateBy { it.key }
    private val byName=titles.groupBy { it.type+"/"+discoveryName(it.name) }
    fun ranked(chart:List<HubRank>)=chart.mapNotNull { r ->
        val type=if(r.movie) "movie" else "series"
        byName[type+"/"+discoveryName(r.name)]?.singleOrNull()?.let { HubEntry(it,r) }
    }
    fun match(identity:Identity):HubTitle? {
        val media=if(identity.type=="movie") "movie" else if(identity.type=="series") "tv" else return null
        identity.tmdb?.let { return byKey["$media/$it"] }
        if(identity.region!=null || identity.fallback==null) return null
        return byName[identity.type+"/"+discoveryName(identity.title)]?.singleOrNull {
            it.year==identity.year && it.name.equals(identity.title,true)
        }
    }
    fun matches(groups:List<TitleGroup>,imdb:Map<String,HubTitle> = emptyMap()):Map<String,TitleGroup> {
        val best=mutableMapOf<String,TitleGroup>()
        val score=mutableMapOf<String,Int>()
        for(group in groups) {
            val title=group.listings.firstNotNullOfOrNull { row ->
                row.identity.imdb?.let { imdb[row.identity.type+"/"+it] }
            } ?: group.listings.firstNotNullOfOrNull { match(it.identity) } ?: continue
            if(group.listings.any { it.identity.tmdb?.toString()?.let { id -> id!=title.id }==true }) continue
            val weight=if(group.listings.any { it.identity.tmdb!=null }) 2 else 1
            val old=score[title.key] ?: 0
            if(weight>old) { best[title.key]=group;score[title.key]=weight }
            else if(weight==old) best.remove(title.key)
        }
        return best
    }
}

internal fun hubAdded(previous:Long?,baseline:Boolean,now:Long)=previous ?: if(baseline) 0L else now
internal fun hubBuckets(titles:List<HubTitle>,today:LocalDate,now:Long):Map<HubRow,List<HubEntry>> {
    val rows=HubRow.entries.associateWith { mutableListOf<HubEntry>() }
    val from=today.minusDays(29).toString()
    val end=today.toString()
    for(t in titles) {
        val entry=HubEntry(t)
        if(t.backdrop.isNotEmpty() && !t.unknown && rows.getValue(HubRow.Featured).size<8) rows.getValue(HubRow.Featured)+=entry
        rows.getValue(if(t.movie) HubRow.PopularMovies else HubRow.PopularShows)+=entry
        if(t.added>0 && now-t.added in 0 until 30*DAY_MS) rows.getValue(HubRow.Added)+=entry
        if(t.day in from..end) rows.getValue(if(t.movie) HubRow.Movies else HubRow.Series)+=entry
        val genres=t.genres.split(',').mapNotNull { it.toIntOrNull() }
        for(row in standardRows) if(row.genres.any { it in genres }) rows.getValue(row)+=entry
    }
    rows.getValue(HubRow.Added).sortByDescending { it.title.added }
    for(row in listOf(HubRow.Movies,HubRow.Series)) rows.getValue(row).sortByDescending { it.title.day }
    return rows
}

// A cached release can bootstrap browsing, but never seeds the observation baseline.
internal fun hubSeed(cards:List<Release>,now:Long,service:HubService):List<HubTitle> =
    cards.filter { r ->
        r.tmdb>0 && !stale(r.checked,now,DAY_MS) && r.uk?.region==service.region &&
            r.uk.subscription.any { it==service.nativeLabel || it=="Netflix Standard with Ads" && service==netflix }
    }.map { r ->
        HubTitle((if(r.movie) "movie/" else "tv/")+r.tmdb,r.name,
            if(r.kind==ReleaseKind.New) r.day else r.year,r.poster,"","",0.0)
    }.distinctBy { it.key }

internal fun completeHubPart(expected:Int,distinct:Int,pages:Int)=
    expected in 1..10000 && distinct==expected && pages in 1..500 && pages==(expected+19)/20

internal const val HUB_INTERVAL=7*DAY_MS

// Discover is a live list. A title moving across a page boundary may appear twice.
// Allow a small overlap only after every requested page has returned valid rows.
internal fun usableHubScan(total:Int,distinct:Int,pages:Int):Boolean =
    completeHubPart(total,total,pages) && distinct>0 && distinct<=pages*20 &&
        (distinct==total || pages>1 && kotlin.math.abs(total-distinct)<=maxOf(1,total/100))

internal fun hubFailure(step:String,error:Exception,hasSnapshot:Boolean):String {
    val reason=when {
        error is IllegalArgumentException -> "catalogue changed or invalid page"
        error is java.io.IOException -> "connection interrupted"
        error.message?.matches(Regex("HTTP [0-9]{3}"))==true -> error.message
        else -> "refresh incomplete"
    }
    return "$step · $reason · "+if(hasSnapshot) "last complete catalogue retained" else "no complete catalogue yet"
}
