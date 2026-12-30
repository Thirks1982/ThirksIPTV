package com.thirks.iptv

import com.google.gson.JsonObject

internal data class CollectionRule(val row:HubRow,val media:String,val filter:String,val ids:List<Int>) {
    val query get()="$filter=${ids.joinToString("%7C")}"
}

// TMDB public company, network and keyword directories. For Originals use an
// originating network; production-company credits alone cannot establish origin.
internal fun HubService.collectionRules():List<CollectionRule> {
    fun rule(row:HubRow,media:String,filter:String,vararg ids:Int)=CollectionRule(row,media,filter,ids.toList())
    fun companies(row:HubRow,media:String,vararg ids:Int)=rule(row,media,"with_companies",*ids)
    fun network(row:HubRow,vararg ids:Int)=rule(row,"tv","with_networks",*ids)
    fun keywords(row:HubRow,media:String,vararg ids:Int)=rule(row,media,"with_keywords",*ids)
    return when(name) {
        "Disney+" -> listOf(
            companies(HubRow.Marvel,"movie",420,13252), keywords(HubRow.Marvel,"movie",180547),
            companies(HubRow.Marvel,"tv",420,13252), companies(HubRow.Pixar,"movie",3),
            companies(HubRow.Pixar,"tv",3), keywords(HubRow.StarWars,"movie",391469),
            keywords(HubRow.StarWars,"tv",391469,375109),companies(HubRow.Disney,"movie",2),
            companies(HubRow.Disney,"tv",2),network(HubRow.NatGeo,43),companies(HubRow.NatGeo,"movie",189457)
        )
        "HBO Max" -> listOf(network(HubRow.Hbo,49),network(HubRow.Max,3186),
            companies(HubRow.Warner,"movie",174), companies(HubRow.Warner,"tv",174),
            companies(HubRow.DC,"movie",9993,128064,184898),companies(HubRow.DC,"tv",9993,128064,184898))
        "Apple TV" -> listOf(network(HubRow.Apple,2552))
        "Paramount+" -> listOf(network(HubRow.Paramount,4330),network(HubRow.Showtime,67),
            keywords(HubRow.Trek,"movie",327763,366179),keywords(HubRow.Trek,"tv",327763,316146),
            network(HubRow.Nick,13),companies(HubRow.Nick,"movie",2348))
        else -> emptyList()
    }
}

internal data class CollectionScan(val members:Map<HubRow,Set<String>>,val partial:Map<HubRow,Set<String>>,val requests:Int,val deferred:Int) {
    val count get()=(members.values+partial.values).flatten().toSet().size
}

/** A malformed or over-budget row cannot displace previously published evidence. */
internal suspend fun scanCollections(
    service:HubService,providers:Map<String,HubService>,confirmed:Set<String>,budget:Int=42,
    fetch:suspend (String,String)->JsonObject
):CollectionScan {
    var requests=0
    var deferred=0
    val complete=mutableMapOf<HubRow,Set<String>>()
    val partial=mutableMapOf<HubRow,Set<String>>()
    val franchises=when(service.name) {
        "Disney+" -> mapOf(HubRow.StarWars to listOf(10))
        "Paramount+" -> mapOf(HubRow.Trek to listOf(151,115575))
        else -> emptyMap()
    }
    for((row,rules) in service.collectionRules().groupBy(CollectionRule::row)) {
        val matched=linkedSetOf<String>()
        var covered=true
        for(rule in rules) {
            val provider=providers[rule.media]
            if(provider==null || requests>=budget) { covered=false;continue }
            var page=1
            var pages=1
            var total=-1
            var valid=true
            val ids=hashSetOf<String>()
            while(page<=pages && page<=6 && requests<budget) {
                requests++
                val data=fetch("discover/${rule.media}",provider.discover(page)+"&"+rule.query)
                val reportedPages=data.number("total_pages")
                val reportedTotal=data.number("total_results")
                val results=data.get("results")?.takeIf { it.isJsonArray }?.asJsonArray
                if(data.number("page")!=page || reportedTotal<0 || reportedPages !in 0..500 ||
                    results==null || results.size()>20 || !data.has("total_results") || !data.has("total_pages")) {
                    valid=false;break
                }
                if(page==1) { total=reportedTotal;pages=reportedPages.coerceAtLeast(1) }
                if(total!=reportedTotal || pages!=reportedPages.coerceAtLeast(1)) { valid=false;break }
                for(result in results) {
                    val id=result.takeIf { it.isJsonObject }?.asJsonObject?.number("id") ?: 0
                    if(id<=0 || !ids.add("${rule.media}/$id")) { valid=false;break }
                }
                if(!valid || (page<pages && results.size()!=20)) { valid=false;break }
                page++
            }
            if(valid) ids.filterTo(matched) { service.worldwide || it in confirmed }
            if(!valid || page<=pages || ids.size!=total) covered=false
        }
        for(id in franchises[row].orEmpty()) {
            if(requests>=budget) { covered=false;continue }
            requests++
            val data=fetch("collection/$id","")
            val parts=data.get("parts")?.takeIf { it.isJsonArray }?.asJsonArray
            if(data.number("id")!=id || parts==null || parts.size()==0 ||
                parts.any { !it.isJsonObject || it.asJsonObject.number("id")<=0 }) {
                covered=false;continue
            }
            parts.map { "movie/"+it.asJsonObject.number("id") }.filterTo(matched) { service.worldwide || it in confirmed }
        }
        if(covered) complete[row]=matched else {
            deferred++
            if(matched.isNotEmpty()) partial[row]=matched
        }
    }
    return CollectionScan(complete,partial,requests,deferred)
}
