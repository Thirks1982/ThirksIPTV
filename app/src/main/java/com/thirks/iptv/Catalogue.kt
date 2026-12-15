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
private val providerTag = Regex("""(?i)^(?:D\+|NF|MAX|TOP|AMZN|DSNP|HMAX|ATVP|MULTI|EN|ENG|UK|US|GB|FR|FRE|DE|GER|IT|ITA|ES|SPA|PT|POR|NL|AR|HI|VIP|VOD|4K|UHD|FHD|HD|SD|1080P|720P|2160P)\s*[-:|]\s*""")
private val qualityEnd = Regex("""(?i)\s+(?:[-|]\s*)?(?:\[(?:4K|UHD|FHD|HD|SD|1080P|720P|2160P|HDR10\+?|DV)\]|\((?:4K|UHD|FHD|HD|SD|1080P|720P|2160P|HDR10\+?|DV)\)|(?:4K|UHD|FHD|1080P|720P|2160P|HDR10\+?|DV))$""")
private val suffixFlags=Regex("""(?i)\s+(?:[-|]\s*)?(?:HDR10\+?|HDR|DOLBY VISION|HEVC|H[.]?26[45]|X26[45]|WEB[- ]DL|BLURAY|ATMOS|HD|SD)$""")
private val rankTag=Regex("""(?i)^TOP\s*[-:|]\s*\d{1,4}[.)]\s*""")
private val numberedRank=Regex("""^\s*#?\d{1,3}[.)]\s+""")
private val bracketTag=Regex("""(?i)^\[(?:EN|D\+|NF|MAX|AMZN|4K|UK|US)]\s*""")
private val countryTag=Regex("""(?i)\s+\((US|UK|GB|AU|CA|FR|DE|ES|IT|IN|KR|JP|BR|MX|NZ|NL|ZA)\)$""")
private val spaces = Regex("""\s+""")
private val imdbPattern = Regex("""tt[0-9]{7,}""")

internal class Identity(c:Channel) {
    val type = if(c.type=="stremio") c.group else c.type
    val imdb = (c.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: c.streamId.takeIf { c.type=="stremio" })?.takeIf { imdbPattern.matches(it) && it.drop(2).any { d -> d!='0' } }
    val tmdb = c.tmdbId?.toLongOrNull()?.takeIf { it>0 }
    val year:String?
    val fallback:String?
    val title:String
    val region:String?
    val nameKey:String
    init {
        var name = c.name.trim()
        var country:String?=null
        var parsed:String?=null
        for(step in 0..7) {
            val before=name
            name=name.replace(rankTag,"").replace(bracketTag,"").replace(providerTag,"").replace(numberedRank,"").replace(qualityEnd,"").replace(suffixFlags,"").trim()
            countryTag.find(name)?.let {
                country=it.groupValues[1].uppercase(Locale.ROOT).let { code -> if(code=="GB") "UK" else code }
                name=name.removeRange(it.range).trim()
            }
            if(parsed==null) dated.find(name)?.let {
                parsed=it.groupValues[1]
                name=name.removeRange(it.range).trim()
            }
            if(before==name) break
        }
        region=country
        val supplied = c.releaseYear?.trim()?.take(4)?.takeIf(yearPattern::matches)
        year = supplied ?: parsed
        title = name.replace(spaces," ")
        nameKey="$type/${title.lowercase(Locale.ROOT)}"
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
    class Bucket(val group:TitleGroup, var imdb:String?, var tmdb:Long?, var year:String?,var region:String?) {
        fun compatible(k:Identity) = (region==null || k.region==null || region==k.region) && (imdb==null || k.imdb==null || imdb==k.imdb) &&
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
        val bucket=found?.takeIf { it.compatible(k) } ?: Bucket(TitleGroup(),k.imdb,k.tmdb,k.year,k.region)
        if(bucket===found) {
            if(bucket.imdb==null) bucket.imdb=k.imdb
            if(bucket.tmdb==null) bucket.tmdb=k.tmdb
            if(bucket.year==null) bucket.year=k.year
            if(bucket.region==null) bucket.region=k.region
        }
        if(opaque!=null) local[opaque]=bucket
        assigned[i]=bucket
        if(a!=null && x==null) ids[a]=bucket
        if(b!=null && y==null) ids[b]=bucket
        k.fallback?.let { names[it]=if(names.containsKey(it) && names[it]!==bucket) null else bucket }
    }
    // Consider every dated candidate before attaching an undated variant. Never
    // resolve an ambiguous remake by arrival order or by title alone.
    val datedRows=HashMap<String,MutableList<Int>>()
    for(i in rows.indices) {
        val k=rows[i].identity
        if(k.fallback!=null) datedRows.getOrPut(k.nameKey) { arrayListOf() }.add(i)
    }
    for(i in rows.indices) {
        val row=rows[i]
        val k=row.identity
        if(k.year!=null || assigned[i]!!.year!=null || k.title.isBlank()) continue
        val candidates=datedRows[k.nameKey]?.filter { assigned[it]!!.compatible(k) } ?: continue
        val match=candidates.map { assigned[it]!! }.distinct().singleOrNull() ?: continue
        val evidence=candidates.any { index ->
            val other=rows[index]
            val cover=row.channel.logo.substringBefore('?')
            val rating=row.channel.rating.toDoubleOrNull()
            val sameRating=rating!=null && rating>0 && rating==other.channel.rating.toDoubleOrNull()
            val samePoster=cover.startsWith("http") && cover==other.channel.logo.substringBefore('?') &&
                !cover.contains("placeholder",true) && !cover.contains("default",true)
            val sameRegion=k.region!=null && k.region==other.identity.region
            val samePlot=row.channel.plot.length>60 && row.channel.plot==other.channel.plot
            samePoster || samePlot || sameRegion && sameRating ||
                sameRating && (row.catalog==null || other.catalog==null) && k.title.length>=8
        }
        if(evidence) {
            assigned[i]=match
            if(match.imdb==null) match.imdb=k.imdb
            if(match.tmdb==null) match.tmdb=k.tmdb
            if(match.region==null) match.region=k.region
        }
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
