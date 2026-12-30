package com.thirks.iptv

import android.content.Context
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit

internal data class EpisodeNumber(val season:Int,val episode:Int):Comparable<EpisodeNumber> {
    override fun compareTo(other:EpisodeNumber)=compareValuesBy(this,other,{it.season},{it.episode})
    fun label()="S${season.toString().padStart(2,'0')}E${episode.toString().padStart(2,'0')}"
}

internal fun episodeNumber(name:String):EpisodeNumber? =
    Regex("""(?i)^S(\d+)E(\d+)\b""").find(name)?.destructured?.let { (season,episode) ->
        val s=season.toIntOrNull()
        val e=episode.toIntOrNull()
        if(s!=null && e!=null) EpisodeNumber(s,e) else null
    }

internal fun streamKey(value:String):String {
    val hex="0123456789abcdef"
    val bytes=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return buildString(64) {
        for(byte in bytes) {
            append(hex[(byte.toInt() and 255) ushr 4])
            append(hex[byte.toInt() and 15])
        }
    }
}

internal fun reusableLink(url:String,now:Long=System.currentTimeMillis()):Boolean {
    if(!url.startsWith("https://")) return false
    val params=url.substringAfter('?',"").substringBefore('#').split('&')
    return params.none {
        val key=it.substringBefore('=').lowercase()
        when(key) {
            "expires","exp" -> it.substringAfter('=').toLongOrNull()?.let { time ->
                (if(time>100000000000L) time else time*1000)<=now
            } ?: true
            "x-amz-expires","x-goog-expires" -> true
            else -> false
        }
    }
}

internal fun savedEpisode(item:Channel):EpisodeNumber? =
    item.catalogueEpisode?.let(::episodeNumber) ?: Regex(""":(\d+):(\d+)$""").find(item.streamId)?.let {
        episodeNumber("S"+it.groupValues[1]+"E"+it.groupValues[2])
    }

internal fun matchesSavedAddon(item:Channel,kind:String,number:EpisodeNumber?,aliases:List<String>,ids:Set<String>):Boolean {
    if(item.type!="addon" || !item.streamId.startsWith("$kind:") || savedEpisode(item)!=number ||
        kind=="series" && number==null) return false
    val id=item.streamId.substringAfter(':').let {
        if(number==null) it else it.substringBeforeLast(':').substringBeforeLast(':')
    }
    return id in ids || item.imdbId in ids || item.tmdbId?.let { "tmdb:$it" in ids }==true ||
        item.catalogueAliases.orEmpty().any { it in aliases }
}

internal fun listingKeys(group:TitleGroup):List<String> = group.listings.flatMap { listing ->
    val c=listing.channel
    val i=listing.identity
    listOfNotNull(i.imdb?.let { "${i.type}/imdb/$it" },i.tmdb?.let { "${i.type}/tmdb/$it" },
        "${listing.catalog?.addonUrl.orEmpty()}/${Library.id(c)}")
}.distinct().map(::streamKey)

internal fun stableStreamId(c:Channel):String {
    val host=runCatching { java.net.URI(c.url).host }.getOrNull().orEmpty()
    return streamKey(listOf(c.type,c.streamId,c.seriesId,host,c.url.substringBefore('?').substringAfterLast('/')).joinToString("|"))
}

internal fun qualityKey(c:Channel)=streamKey(listOf(c.type,c.streamId,c.seriesId,c.catalogueEpisode.orEmpty(),
    c.sourceVariant ?: stableStreamId(c)).joinToString("|"))

internal fun playbackKey(channel:Channel):String = streamKey(when {
    channel.type=="addon" -> channel.sourceVariant ?: stableStreamId(channel)
    channel.type=="episode" && channel.seriesId.isNotBlank() -> "series:${channel.seriesId}"
    else -> Library.id(channel)
})

internal fun preferredSource(ctx:Context,group:TitleGroup):String? {
    val prefs=ctx.getSharedPreferences("catalogue_source",0)
    return listingKeys(group).firstNotNullOfOrNull { prefs.getString(it,null) }
}

internal fun rememberSource(ctx:Context,group:TitleGroup,source:String) {
    val prefs=ctx.getSharedPreferences("catalogue_source",0).edit()
    listingKeys(group).forEach { prefs.putString(it,source) }
    prefs.apply()
}

internal fun streamTargets(group:TitleGroup,metas:Map<Listing,StMeta>,episode:EpisodeNumber?):List<String> =
    group.listings.flatMap { listing ->
        val meta=metas[listing] ?: listing.meta
        if(episode==null) listOfNotNull(meta?.id,listing.identity.imdb)
        else {
            val ids=meta?.videos.orEmpty().filter { it.season==episode.season && it.episode==episode.episode }.map { it.id }
            ids.ifEmpty { listOfNotNull(listing.identity.imdb?.let { "$it:${episode.season}:${episode.episode}" }) }
        }
    }.distinct()

internal data class StreamChoice(val item:Channel,val label:String,val advertised:String="",val info:ReleaseInfo=ReleaseInfo())
internal data class StreamResults(val choices:List<StreamChoice>,val failures:Int)

internal object TitleStreams {
    private val cache=object:LinkedHashMap<String,Pair<Long,StreamResults>>(24,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<Long,StreamResults>>?)=size>24
    }

    @Synchronized fun clear() { cache.clear() }

    fun searchSummary(addon:StAddon,title:Channel,type:String,refresh:Boolean):StMeta? {
        val identity=Identity(title)
        val expected=identity.fallback ?: return null
        val cat=Stremio.searchCatalogues(Stremio.cats(addon)).firstOrNull { it.type==type && !Stremio.isHidden(it) }
            ?: return null
        return Stremio.catalog(cat,identity.title,refresh=refresh).filter {
            val other=Identity(stremioChannel(it))
            it.type==type && other.fallback==expected &&
                (identity.tmdb==null || other.tmdb==null || identity.tmdb==other.tmdb) &&
                (identity.imdb==null || other.imdb==null || identity.imdb==other.imdb) &&
                (identity.region==null || other.region==null || identity.region==other.region)
        }.distinctBy { it.id }.singleOrNull()
    }

    private fun resolveSearchTarget(addon:StAddon,title:Channel,type:String,episode:EpisodeNumber?,refresh:Boolean):List<String> {
        val hit=searchSummary(addon,title,type,refresh) ?: return emptyList()
        if(episode==null) return listOf(hit.id)
        val full=Stremio.fullMeta(hit,listOf(addon),addon.url)
        return (hit.videos+full.videos).filter { it.season==episode.season && it.episode==episode.episode }.map { it.id }
            .distinct().ifEmpty { Identity(stremioChannel(hit)).imdb?.let { listOf("$it:${episode.season}:${episode.episode}") }.orEmpty() }
    }

    private val requests=mutableMapOf<List<Any>,CompletableDeferred<StreamResults>>()
    suspend fun find(title:Channel,type:String,targets:List<String>,episode:EpisodeNumber?,refresh:Boolean):StreamResults {
        val key=listOf<Any>(type,title.name,title.releaseYear.orEmpty(),title.imdbId.orEmpty(),title.tmdbId.orEmpty(),targets.sorted(),episode?.label().orEmpty(),Addons.saved())
        val pending=CompletableDeferred<StreamResults>()
        synchronized(requests) { requests.putIfAbsent(key,pending) }?.let { return it.await() }
        try {
            return discover(title,type,targets,episode,refresh).also { pending.complete(it) }
        } catch(e:Throwable) {
            pending.completeExceptionally(e)
            throw e
        } finally { synchronized(requests) { requests.remove(key) } }
    }

    private suspend fun discover(title:Channel,type:String,targets:List<String>,episode:EpisodeNumber?,refresh:Boolean):StreamResults =
        kotlinx.coroutines.coroutineScope {
            val manifests=Addons.saved()
            val key=streamKey((listOf(type,title.tmdbId.orEmpty(),title.name,title.releaseYear.orEmpty(),episode?.label().orEmpty())+targets.sorted()+manifests).joinToString("\u0000"))
            if(!refresh) synchronized(cache) {
                cache[key]?.takeIf { android.os.SystemClock.elapsedRealtime()-it.first<180_000 }?.second
            }?.let { return@coroutineScope it }
            val resolvedImdb=if(targets.none { it.startsWith("tt") }) title.tmdbId?.toLongOrNull()?.let { id ->
                runInterruptible(Dispatchers.IO) { Ratings.externalImdb(id,type=="series") }
            } else null
            val ids=targets+listOfNotNull(resolvedImdb?.let { imdb ->
                episode?.let { "$imdb:${it.season}:${it.episode}" } ?: imdb
            })
            val slots=kotlinx.coroutines.sync.Semaphore(4)
            val loaded=manifests.map { url -> async {
                slots.withPermit {
                    try { runInterruptible(Dispatchers.IO) { Stremio.load(url,refresh) } }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { null }
                }
            } }.awaitAll()
            val addons=loaded.filterNotNull()
            val resolved=if(ids.none { it.startsWith("tt") }) addons.map { addon -> async {
                slots.withPermit {
                    try { runInterruptible(Dispatchers.IO) { resolveSearchTarget(addon,title,type,episode,refresh) } }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { emptyList() }
                }
            } }.awaitAll() else emptyList()

            val all=addons.mapIndexed { index,addon -> async {
                val targetsForStreams=(ids+resolved.getOrNull(index).orEmpty()).distinct()
                slots.withPermit {
                    var failures=0
                    val choices=targetsForStreams.filter { Stremio.supports(addon,"stream",type,it) }.flatMap { id ->
                        try {
                            runInterruptible(Dispatchers.IO) { Stremio.streamsFrom(addon,type,id) }.filter { it.playable &&
                                matchesRelease(title,episode,it)
                            }.map { stream ->
                                val size=stream.advertisedSize?.let { "%.2f GiB".format(java.util.Locale.ROOT,it/1073741824.0) }
                                StreamChoice(Channel(title.name,stream.url,"Stremio",title.logo,type="addon",streamId="$type:$id",
                                    fileSize=stream.advertisedSize, releaseInfo=stream.info, imdbId=title.imdbId, tmdbId=title.tmdbId, releaseYear=title.releaseYear, addonProvider=stream.providerKey, sourceVariant=streamKey(listOf(addon.name,type,id,stream.name,stream.detail,stream.info.file,stream.providerKey,stream.advertisedSize).joinToString("|"))),
                                    "${stream.addon} · ${stream.name}",listOfNotNull(stream.detail.takeIf { it.isNotBlank() },size).joinToString(" · "),stream.info)
                            }
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { failures++; emptyList() }
                    }
                    StreamResults(choices,failures)
                }
            } }.awaitAll()
            val result=StreamResults(deduplicateChoices(all.flatMap { it.choices }),all.sumOf { it.failures }+loaded.count { it==null })
            synchronized(cache) { cache[key]=android.os.SystemClock.elapsedRealtime() to result }
            result
        }
}

// A saved add-on title can open before any search results or catalogue pages are loaded.
internal fun homeListing(channel:Channel):Listing {
    if(channel.type!="stremio") return Listing(channel)
    val meta=StMeta(channel.streamId,channel.group,channel.name,poster=channel.logo,description=channel.plot,
        rating=channel.rating,year=channel.releaseYear.orEmpty())
    return Listing(channel,null,meta)
}

internal fun mergeEpisodes(summary:StMeta,full:StMeta):StMeta {
    if(full.id!=summary.id || full.type!=summary.type) return summary
    return full.copy(videos=(full.videos+summary.videos).distinctBy { it.id },
        name=full.name.ifBlank { summary.name },background=full.background.ifBlank { summary.background },
        trailer=full.trailer.ifBlank { summary.trailer },rating=full.rating.ifBlank { summary.rating },
        year=full.year.ifBlank { summary.year },genres=full.genres.ifBlank { summary.genres },
        imdbId=full.imdbId.ifBlank { summary.imdbId },tmdbId=full.tmdbId.ifBlank { summary.tmdbId },
        description=full.description.ifBlank { summary.description },poster=full.poster.ifBlank { summary.poster },
        runtime=full.runtime?.takeIf{it.isNotBlank()} ?: summary.runtime,director=full.director?.takeIf{it.isNotBlank()} ?: summary.director)
}

internal fun initialEpisode(numbers:List<EpisodeNumber>,last:EpisodeNumber?,finished:Boolean):EpisodeNumber? {
    val regular=numbers.filter { it.season>0 && it.episode>0 }.sorted()
    if(last!=null && last in numbers) {
        if(finished) return regular.firstOrNull { it>last } ?: last
        return last
    }
    return regular.firstOrNull() ?: numbers.minOrNull()
}

internal val streamFilters=listOf("All","4K","1080p","720p","HDR","Dolby Vision","Atmos","Playable")
internal fun streamMatches(filter:String,text:String,playable:Boolean=true):Boolean = when(filter) {
    "4K" -> Regex("""(?i)\b(2160p?|4k|uhd)\b""").containsMatchIn(text)
    "1080p" -> text.contains("1080")
    "720p" -> text.contains("720")
    "HDR" -> text.contains("HDR",true) || text.contains("HLG",true)
    "Dolby Vision" -> Regex("""(?i)dolby[ ._-]?vision|\b(dv|dovi)\b""").containsMatchIn(text)
    "Atmos" -> Regex("""(?i)\b(atmos|joc)\b""").containsMatchIn(text)
    "Playable" -> playable
    else -> true
}

internal fun deduplicateChoices(rows:List<StreamChoice>):List<StreamChoice> {
    val seen=hashSetOf<List<Any?>>()
    val merged=LinkedHashMap<String,StreamChoice>()
    for(row in rows) {
        val old=merged[row.item.url]
        if(old==null) merged[row.item.url]=row
        else {
            val info=old.info.copy(
                file=old.info.file.ifBlank { row.info.file },
                audio=old.info.audio.ifBlank { row.info.audio },
                subtitles=old.info.subtitles.ifBlank { row.info.subtitles },
                description=listOf(old.info.description,row.info.description,row.advertised)
                    .filter(String::isNotBlank).distinct().joinToString("\n"))
            val size=listOfNotNull(old.item.fileSize,row.item.fileSize).maxOrNull()
            merged[row.item.url]=old.copy(info=info,item=old.item.copy(releaseInfo=info,fileSize=size))
        }
    }
    return merged.values.filter { row ->
        val c=row.item
        row.info.file.isBlank() || seen.add(listOf(c.addonProvider,c.streamId,row.info.file,c.fileSize,row.label,row.advertised,row.info))
    }
}
