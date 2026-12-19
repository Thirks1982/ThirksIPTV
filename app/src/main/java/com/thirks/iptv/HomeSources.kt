package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson

internal data class HomePin(val id:String,val kind:String,val label:String)
internal fun homeGroupPin(kind:String,group:String) =
    HomePin("pin:"+streamKey("group:$kind:$group"),kind,
        (when(kind){"movie"->"Movies";"series"->"TV shows";else->"Live TV"})+" · "+group.ifBlank{"Uncategorised"})
internal fun homeCataloguePin(cat:StCat)=
    HomePin("pin:"+streamKey("addon:${cat.addonUrl}:${cat.type}:${cat.id}"),"addon","${cat.addon} · ${cat.name}")

internal fun pinHome(context:Context,pin:HomePin) {
    val layout=HomeLayout.load(context)
    if(layout.pins.none { it.id==pin.id }) layout.copy(pins=layout.pins+pin,slotOrder=layout.slots+pin.id).save(context)
}

internal class HomeSources(
    val movies:List<Channel>,val shows:List<Channel>,val live:List<Channel>,
    val catalogues:Map<StCat,CataloguePage>
) {
    private fun groups(kind:String,rows:List<Channel>)=rows.asSequence().map{it.group}.distinct()
        .map{homeGroupPin(kind,it)}.toList()
    fun choices()=(groups("movie",movies)+groups("series",shows)+groups("live",live)+
        catalogues.keys.map(::homeCataloguePin)).distinctBy{it.id}.sortedBy{it.label.lowercase()}
    fun catalogue(pin:HomePin)=catalogues.keys.firstOrNull { homeCataloguePin(it).id==pin.id }
    fun group(pin:HomePin):String?=when(pin.kind){"movie"->movies;"series"->shows;"live"->live;else->emptyList()}.asSequence().map{it.group}.distinct().firstOrNull{homeGroupPin(pin.kind,it).id==pin.id}
    fun cards(pin:HomePin):List<Channel> {
        if(pin.kind=="addon") return catalogues.entries.firstOrNull { homeCataloguePin(it.key).id==pin.id }
            ?.value?.titles.orEmpty().asSequence().map(::stremioChannel).distinctBy(Library::id).take(60).toList()
        val source=when(pin.kind){"movie"->movies;"series"->shows;"live"->live;else->emptyList()}
        val group=group(pin) ?: return emptyList()
        return source.asSequence().filter{it.group==group}.distinctBy(Library::id).take(60).toList()
    }
}

// Keep only a bounded list of stable title keys and a public artwork URL.
// No playback URLs, provider credentials or obsolete stream objects are persisted.
internal object FeaturedLineup {
    private data class Entry(val key:String,val label:String,val art:String)
    private val gson=Gson()
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("home_featured_lineup",Context.MODE_PRIVATE)
    private fun key(c:Channel)=Library.id(c).let { id -> "${id.hashCode()}:${streamKey(id)}" }
    private fun scope()=streamKey("${Store.state.xtream}:${Store.state.playlistUrl}:${Store.state.active}:${Ratings.tmdbKey}")
    fun save(ctx:Context,items:List<Triple<Channel,String,String>>) {
        if(items.isEmpty())return
        val entries=items.take(8).map{(c,label,art)->Entry(key(c),label,art.takeIf{it.startsWith("https://image.tmdb.org/t/p/")}.orEmpty())}
        prefs(ctx).edit().putString("scope",scope()).putString("entries",gson.toJson(entries)).apply()
    }
    fun restore(ctx:Context,movies:List<Channel>,watched:Set<String>):List<Triple<Channel,String,String>> {
        if(prefs(ctx).getString("scope",null)!=scope() || movies.isEmpty())return emptyList()
        val entries=runCatching{gson.fromJson(prefs(ctx).getString("entries","[]"),Array<Entry>::class.java).orEmpty().take(8)}.getOrDefault(emptyList())
        // Resolve saved identities against the current library before enabling any actions.
        val wanted=entries.mapTo(HashSet()){it.key}
        val hashes=wanted.mapNotNullTo(HashSet()){it.substringBefore(':').toIntOrNull()}
        val found=HashMap<String,Channel>()
        for(c in movies) {
            if(Library.id(c).hashCode() !in hashes) continue
            val k=key(c)
            if(k in wanted && Library.movieKey(c) !in watched) found.putIfAbsent(k,c)
            if(found.size==wanted.size)break
        }
        return entries.mapNotNull{entry->found[entry.key]?.let{Triple(it,entry.label,entry.art)}}
    }
}
