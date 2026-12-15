package com.thirks.iptv

import java.util.Locale

internal enum class CatalogueSource(val label:String) { ALL("All"), IPTV("IPTV"), ADDONS("Add ons") }

// The manifest and episode list stay in memory only. Never put a manifest URL into Library.
internal class Listing(val channel:Channel, val catalog:StCat?=null, val meta:StMeta?=null) {
    val identity=Identity(channel)
    fun accepts(source:CatalogueSource) = when(source) {
        CatalogueSource.ALL -> true
        CatalogueSource.IPTV -> meta == null
        CatalogueSource.ADDONS -> meta != null
    }
}

private val yearPattern = Regex("""(?:18[89]|19\d|20\d)\d""")
private val dated = Regex("""\s+[(\[]((?:18[89]|19\d|20\d)\d)[)\]]$""")
private val providerTag = Regex("""(?i)^(?:D\+|NF|AMZN|DSNP|HMAX|ATVP|MULTI|EN|ENG|UK|US|GB|FR|FRE|DE|GER|IT|ITA|ES|SPA|PT|POR|NL|AR|HI|VIP|VOD|4K|UHD|FHD|HD|SD|1080P|720P|2160P)\s*[-:|]\s*""")
private val qualityEnd = Regex("""(?i)\s+(?:[-|]\s*)?(?:\[(?:4K|UHD|FHD|HD|SD|1080P|720P|2160P|HDR10\+?|DV)\]|\((?:4K|UHD|FHD|HD|SD|1080P|720P|2160P|HDR10\+?|DV)\)|(?:4K|UHD|FHD|1080P|720P|2160P|HDR10\+?|DV))$""")
private val spaces = Regex("""\s+""")
private val imdbPattern = Regex("""tt[0-9]{7,}""")

internal class Identity(c:Channel) {
    val type = if(c.type=="stremio") c.group else c.type
    val imdb = (c.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: c.streamId.takeIf { c.type=="stremio" })?.takeIf { imdbPattern.matches(it) && it.drop(2).any { d -> d!='0' } }
    val tmdb = c.tmdbId?.toLongOrNull()?.takeIf { it>0 }
    val year:String?
    val fallback:String?
    val title:String
    init {
        var name = c.name.trim()
        repeat(6) { name=name.replace(providerTag,"").replace(qualityEnd,"").trim() }
        val suffix = dated.find(name)
        val supplied = c.releaseYear?.takeIf(yearPattern::matches)
        val parsed = suffix?.groupValues?.get(1)
        year = supplied ?: parsed
        title = name.substring(0,suffix?.range?.first ?: name.length).trim().replace(spaces," ")
        fallback = if(year==null || title.isBlank() || (parsed!=null && parsed!=year)) null else "$type/$year/${title.lowercase(Locale.ROOT)}"
    }
}

internal class TitleGroup {
    val listings = ArrayList<Listing>(1)
    fun card(selected:Listing):Channel {
        val c=selected.channel
        val identity=selected.identity
        return c.copy(
            name=identity.title.ifBlank { c.name },
            imdbId=listings.firstNotNullOfOrNull { it.identity.imdb },
            tmdbId=listings.firstNotNullOfOrNull { it.identity.tmdb }?.toString(),
            logo=c.logo.ifBlank { listings.firstOrNull { it.channel.logo.isNotBlank() }?.channel?.logo.orEmpty() },
            plot=c.plot.ifBlank { listings.firstOrNull { it.channel.plot.isNotBlank() }?.channel?.plot.orEmpty() },
            rating=c.rating.ifBlank { listings.firstOrNull { it.channel.rating.isNotBlank() }?.channel?.rating.orEmpty() },
            releaseYear=identity.year ?: listings.firstNotNullOfOrNull { it.identity.year }
        )
    }
}

// Index strong evidence first so a row lacking IDs cannot bridge two known adaptations.
internal fun groupTitles(rows:List<Listing>):List<TitleGroup> {
    class Bucket(val group:TitleGroup, var imdb:String?, var tmdb:Long?, var year:String?) {
        fun compatible(k:Identity) = (imdb==null || k.imdb==null || imdb==k.imdb) &&
            (tmdb==null || k.tmdb==null || tmdb==k.tmdb) && (year==null || k.year==null || year==k.year)
    }
    val ids=HashMap<String,Bucket>()
    val names=HashMap<String,Bucket?>()
    // Opaque IDs are local to the originating manifest. Do not equate them across add-ons.
    val local=HashMap<Triple<String,String,String>,Bucket>()
    val assigned=arrayOfNulls<Bucket>(rows.size)
    for(strength in 2 downTo 0) for(i in rows.indices) {
        val k=rows[i].identity
        if((if(k.imdb!=null) 1 else 0)+(if(k.tmdb!=null) 1 else 0)!=strength) continue
        val a=k.imdb?.let { "${k.type}/$it" }
        val b=k.tmdb?.let { "${k.type}/$it" }
        val x=ids[a]
        val y=ids[b]
        val row=rows[i]
        val opaque=row.catalog?.let { Triple(it.addonUrl,k.type,row.channel.streamId) }
        val found=if(x!=null && y!=null && x!==y) null else x ?: y ?: local[opaque] ?: names[k.fallback]
        val bucket=found?.takeIf { it.compatible(k) } ?: Bucket(TitleGroup(),k.imdb,k.tmdb,k.year)
        if(bucket===found) {
            if(bucket.imdb==null) bucket.imdb=k.imdb
            if(bucket.tmdb==null) bucket.tmdb=k.tmdb
            if(bucket.year==null) bucket.year=k.year
        }
        if(opaque!=null) local[opaque]=bucket
        assigned[i]=bucket
        if(a!=null && x==null) ids[a]=bucket
        if(b!=null && y==null) ids[b]=bucket
        k.fallback?.let { names[it]=if(names.containsKey(it) && names[it]!==bucket) null else bucket }
    }
    // Restore provider order even when the strongest metadata was supplied by an add-on.
    val result=LinkedHashSet<TitleGroup>()
    rows.forEachIndexed { i,row ->
        val g=assigned[i]!!.group
        result.add(g)
        g.listings.add(row)
    }
    return result.toList()
}

internal data class CataloguePage(val titles:List<StMeta> = emptyList(), val skip:Int=0,
                                  val ended:Boolean=false, val failed:Boolean=false) {
    fun next(cat:StCat, fetch:(Int)->List<StMeta>):CataloguePage {
        val raw=try { fetch(skip) } catch(e:Exception) {
            if(e is java.util.concurrent.CancellationException) throw e
            return copy(failed=true)
        }
        val seen=titles.mapTo(HashSet()) { it.id }
        val fresh=raw.filter { it.type==cat.type && seen.add(it.id) }
        return CataloguePage(titles+fresh,skip+raw.size,!cat.pagination || fresh.isEmpty())
    }
}
