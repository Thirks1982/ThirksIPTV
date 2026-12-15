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

internal fun streamKey(value:String):String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun listingKeys(group:TitleGroup):List<String> = group.listings.flatMap { listing ->
    val c=listing.channel
    val i=listing.identity
    listOfNotNull(i.imdb?.let { "${i.type}/imdb/$it" },i.tmdb?.let { "${i.type}/tmdb/$it" },
        "${listing.catalog?.addonUrl.orEmpty()}/${Library.id(c)}")
}.distinct().map(::streamKey)

internal fun playbackKey(channel:Channel):String = streamKey(when {
    channel.type=="addon" -> channel.url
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

internal data class StreamChoice(val item:Channel,val label:String,val advertised:String="")
internal data class StreamResults(val choices:List<StreamChoice>,val failures:Int)

internal object TitleStreams {
    private val cache=object:LinkedHashMap<String,Pair<Long,StreamResults>>(24,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<Long,StreamResults>>?)=size>24
    }

    private fun resolveSearchTarget(addon:StAddon,title:Channel,type:String,episode:EpisodeNumber?):List<String> {
        val identity=Identity(title)
        val expected=identity.fallback ?: return emptyList()
        val cat=Stremio.searchCatalogues(Stremio.cats(addon)).firstOrNull { it.type==type && !Stremio.isHidden(it) }
            ?: return emptyList()
        val hit=Stremio.catalog(cat,identity.title).filter {
            it.type==type && Identity(stremioChannel(it)).fallback==expected
        }.distinctBy { it.id }.singleOrNull() ?: return emptyList()
        if(episode==null) return listOf(hit.id)
        val full=Stremio.fullMeta(hit,listOf(addon),addon.url)
        return (hit.videos+full.videos).filter { it.season==episode.season && it.episode==episode.episode }.map { it.id }
            .distinct().ifEmpty { Identity(stremioChannel(hit)).imdb?.let { listOf("$it:${episode.season}:${episode.episode}") }.orEmpty() }
    }

    suspend fun find(title:Channel,type:String,targets:List<String>,episode:EpisodeNumber?,refresh:Boolean):StreamResults =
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
            val all=manifests.map { url -> async {
                slots.withPermit {
                    val addon=try { runInterruptible(Dispatchers.IO) { Stremio.load(url) } }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { return@withPermit StreamResults(emptyList(),1) }
                    var failures=0
                    val resolved=if(ids.isEmpty()) try {
                        runInterruptible(Dispatchers.IO) { resolveSearchTarget(addon,title,type,episode) }
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { failures++; emptyList() } else emptyList()
                    val choices=(ids+resolved).distinct().filter { Stremio.supports(addon,"stream",type,it) }.flatMap { id ->
                        try {
                            runInterruptible(Dispatchers.IO) { Stremio.streamsFrom(addon,type,id) }.filter { it.playable }.map { stream ->
                                val size=stream.advertisedSize?.let { "%.2f GiB".format(java.util.Locale.ROOT,it/1073741824.0) }
                                StreamChoice(Channel(title.name,stream.url,"Stremio",title.logo,type="addon",streamId="$type:$id"),
                                    "${stream.addon} · ${stream.name}",listOfNotNull(stream.detail.takeIf { it.isNotBlank() },size).joinToString(" · "))
                            }
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { failures++; emptyList() }
                    }
                    StreamResults(choices,failures)
                }
            } }.awaitAll()
            val result=StreamResults(all.flatMap { it.choices }.distinctBy { it.item.url },all.sumOf { it.failures })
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
        description=full.description.ifBlank { summary.description },poster=full.poster.ifBlank { summary.poster })
}

internal fun initialEpisode(numbers:List<EpisodeNumber>,last:EpisodeNumber?,finished:Boolean):EpisodeNumber? {
    val regular=numbers.filter { it.season>0 && it.episode>0 }.sorted()
    if(last!=null && last in numbers) {
        if(finished) return regular.firstOrNull { it>last } ?: last
        return last
    }
    return regular.firstOrNull() ?: numbers.minOrNull()
}
