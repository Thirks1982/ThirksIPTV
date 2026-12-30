package com.thirks.iptv

internal fun libraryKind(item:Channel):String = when(item.type) {
    "episode" -> "series"
    "addon" -> item.streamId.substringBefore(':')
    "stremio" -> item.group
    else -> item.type
}

internal fun libraryEpisode(item:Channel):EpisodeNumber? = when(item.type) {
    "episode" -> item.catalogueEpisode?.let(::episodeNumber) ?: episodeNumber(item.name)
    "addon" -> savedEpisode(item).takeIf { libraryKind(item)=="series" }
    else -> null
}

private val episodeSuffix=Regex("""(?i)[ ._\-]*(?:S\d{1,3}E\d{1,4}|\d{1,3}x\d{1,4}).*$""")

private fun librarySeed(item:Channel):Channel {
    if(item.type !in setOf("episode","addon")) return item
    val kind=libraryKind(item)
    val title=item.catalogueTitle ?: if(kind=="series") item.name.replace(episodeSuffix,"").trim().ifBlank { item.name } else item.name
    val raw=item.streamId.substringAfter(':')
    val id=if(kind=="series" && item.type=="addon") raw.replace(Regex(""":\d+:\d+$"""),"") else raw
    return if(item.type=="episode" && !item.seriesId.isBlank()) item.copy(name=title,type="series",url="",streamId="")
    else item.copy(name=title,type="stremio",group=kind,streamId=id,url="")
}

internal fun libraryIdentity(item:Channel):String {
    val seed=librarySeed(item)
    val id=Identity(seed)
    return id.tmdb?.let { "${id.type}/tmdb/$it" }
        ?: id.imdb?.let { "${id.type}/imdb/$it" }
        ?: id.fallback
        ?: if(seed.type=="stremio" && seed.streamId.isNotBlank()) "${id.type}/${seed.streamId}"
            else Library.id(seed)
}

internal fun sameLibraryItem(a:Channel,b:Channel,exactEpisode:Boolean):Boolean {
    if(libraryKind(a)!=libraryKind(b)) return false
    if(exactEpisode && libraryKind(a)=="series") {
        val x=libraryEpisode(a)
        val y=libraryEpisode(b)
        if(x==null || y==null) return Library.id(a)==Library.id(b) && x==y
        if(x!=y) return false
    }
    if(Library.id(a)==Library.id(b)) return true
    val first=Identity(librarySeed(a))
    val second=Identity(librarySeed(b))
    if(first.tmdb!=null && second.tmdb!=null) return first.tmdb==second.tmdb
    if(first.imdb!=null && second.imdb!=null) return first.imdb==second.imdb
    if(first.region!=null && second.region!=null && first.region!=second.region) return false
    if(a.catalogueAliases.orEmpty().any { it in b.catalogueAliases.orEmpty() }) return true
    if(libraryKind(a)=="series" && a.seriesId.isNotBlank() && a.seriesId==b.seriesId) return true
    return first.fallback!=null && first.fallback==second.fallback
}

internal fun librarySafeCopy(item:Channel):Channel = item.copy(
    url="",logo=item.logo.takeUnless(::sessionBearing).orEmpty(),plot=item.plot.take(300),
    releaseInfo=null,sourceVariant=null,addonProvider=null,fileSize=null,playedAt=null
)

internal fun libraryDetailsSeed(item:Channel)=homeListing(librarySeed(item))

internal fun nextLibraryEpisode(progress:WatchProgress,available:List<EpisodeNumber>):EpisodeNumber? {
    val regular=progress.sequential() ?: return null
    val watched=libraryEpisode(regular.item) ?: return null
    if(regular.dur<=0 || regular.pos<regular.dur*.95) return null
    val known=regular.next?.let(::episodeNumber)?.takeIf { it>watched }
    return nextEpisodeNumber(watched,available+listOfNotNull(known))
}
