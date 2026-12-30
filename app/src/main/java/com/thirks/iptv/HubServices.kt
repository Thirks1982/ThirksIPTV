package com.thirks.iptv

import com.google.gson.JsonObject

internal val servicesByName=listOf(netflix,HubService("HBO Max","GB",setOf(1899,384)),
    HubService("Disney+","GB",setOf(337)),HubService("Apple TV","GB",setOf(350)),
    HubService("Paramount+","GB",setOf(531,2303,2304))).associateBy { it.name }
internal val HubService.nativeLabel get()=if(name=="Apple TV") "Apple TV+" else name
internal val HubService.pref get()=if(isNetflix) "netflix" else "hub"+name.filter { it.isLetter() }
internal val HubService.mark get()=when(name) {
    "Netflix" -> "N"
    "Disney+" -> "D+"
    "Apple TV" -> "tv"
    "Paramount+" -> "P+"
    else -> "HBO"
}
internal val HubService.tint get()=when(name) {
    "Netflix" -> 0xFFFF2536
    "Disney+" -> 0xFF55EEDC
    "Apple TV" -> 0xFFF5F5F7
    "Paramount+" -> 0xFF72B5FF
    else -> 0xFFCBACFF
}

// Check both the ID and an exact direct-service label in the market directory.
// A store or channel bundle is never selected by substring.
internal fun HubService.directoryIds(data:JsonObject):Set<Int> {
    val labels=when(name) {
        "Netflix" -> setOf("Netflix","Netflix Standard with Ads","Netflix basic with Ads")
        "HBO Max" -> setOf("HBO Max","Max")
        "Disney+" -> setOf("Disney Plus","Disney+")
        "Apple TV" -> setOf("Apple TV","Apple TV+","Apple TV Plus")
        else -> setOf("Paramount Plus","Paramount+","Paramount Plus Premium","Paramount Plus Basic with Ads","Paramount+ Premium","Paramount+ Basic with Ads")
    }
    return data.getAsJsonArray("results").mapNotNull { item ->
        val o=item.asJsonObject
        val id=o.number("provider_id")
        id.takeIf { it>0 && labels.any { label -> label.equals(o.field("provider_name"),true) } &&
            it in providers }
    }.toSet()
}

internal val standardRows=HubRow.entries.takeWhile { it!=HubRow.Hbo }
internal fun HubService.rows():List<HubRow> {
    if(isNetflix) return standardRows
    val extra=when(name) {
        "HBO Max" -> listOf(HubRow.Hbo,HubRow.Max,HubRow.Warner,HubRow.DC)
        "Disney+" -> listOf(HubRow.Disney,HubRow.Pixar,HubRow.Marvel,HubRow.StarWars,HubRow.NatGeo,HubRow.Family)
        "Apple TV" -> listOf(HubRow.Apple,HubRow.OriginalFilms,HubRow.OriginalShows,HubRow.OriginalDocs)
        else -> listOf(HubRow.Paramount,HubRow.Showtime,HubRow.Trek,HubRow.Nick)
    }
    return standardRows.filterNot { it in listOf(HubRow.Films,HubRow.Shows,HubRow.Originals,HubRow.Episodes,HubRow.Soon) }+extra
}

// Conservative editorial selections keyed by TMDB media type and ID. These
// are classification evidence only and are never inserted as catalogue titles.
internal val reviewedCollections=mapOf(
    HubRow.Hbo to "tv/1399 tv/94997 tv/87108 tv/76331 tv/85552 tv/100088",
    HubRow.Max to "tv/124800",
    HubRow.Warner to "movie/27205 movie/603 movie/671 movie/672 movie/673 movie/346698 movie/438631",
    HubRow.DC to "movie/155 movie/272 movie/414906 movie/49521 movie/297762 movie/297802 tv/194764",
    HubRow.Disney to "movie/109445 movie/330457 movie/277834 movie/269149 movie/568124 movie/10144 movie/8587",
    HubRow.Pixar to "movie/862 movie/863 movie/10193 movie/301528 movie/12 movie/10681 movie/354912 movie/150540 movie/1022789 movie/585 movie/2062",
    HubRow.Marvel to listOf(
        // MCU films by phase, in release order.
        "1726 1724 10138 10195 1771 24428",
        "68721 76338 100402 118340 99861 102899",
        "271110 284052 283995 315635 284053 284054 299536 363088 299537 299534 429617",
        "497698 566525 524434 634649 453395 616037 505642",
        "640146 447365 609681 533535 822119 986056",
        "617126",
        // X-Men, Wolverine, Deadpool and The New Mutants.
        "36657 36658 36668 2080 49538 76170 127585 293660 246655 263115 383498 320288 340102",
        // Spider-Man, Spider-Verse, Venom, Morbius, Madame Web and Kraven.
        "557 558 559 1930 102382 324857 569094 335983 580489 912649 526896 634492 539972",
        // Fantastic Four, Blade, Daredevil, Elektra, Hulk, Ghost Rider and Punisher.
        "9738 1979 166424 36647 36586 36648 9480 9947 1927 1250 71676 7220 13056"
    ).joinToString(" ") { "movie/" + it.replace(" ", " movie/") } + " tv/84958 tv/85271 tv/92749",
    HubRow.StarWars to "movie/11 movie/1891 movie/1892 movie/1893 movie/1894 movie/1895 movie/140607 movie/181808 movie/181812 movie/330459 tv/82856 tv/83867 tv/114461",
    HubRow.NatGeo to "movie/515042",
    HubRow.Apple to "tv/97546 tv/95396 tv/87917 tv/93740 tv/125988 movie/776503 movie/522402 movie/541572 movie/653723 movie/664416 movie/811703 movie/441130 movie/727333 movie/591538",
    HubRow.Paramount to "tv/157744 tv/118357",
    HubRow.Showtime to "tv/1405 tv/34307 tv/117488",
    HubRow.Trek to "movie/13475 movie/54138 movie/188927 tv/253 tv/655 tv/580 tv/1855 tv/67198 tv/85949 tv/103516 tv/85948",
    HubRow.Nick to "tv/387 tv/246 tv/384 tv/2808 tv/2394 movie/11836"
).mapValues { it.value.split(' ').toSet() }

internal fun serviceBuckets(service:HubService,base:Map<HubRow,List<HubEntry>>,evidence:Map<HubRow,Set<String>> = emptyMap()):Map<HubRow,List<HubEntry>> {
    if(service.isNetflix) return base
    val members=(base[HubRow.PopularMovies].orEmpty()+base[HubRow.PopularShows].orEmpty()).filter { service.worldwide || !it.title.unknown }
    fun belongs(row:HubRow,key:String)=key in evidence[row].orEmpty() || key in reviewedCollections[row].orEmpty()
    return base+service.rows().filterNot { it in standardRows }.associateWith { row ->
        members.filter { e ->
            val title=e.title
            when(row) {
                HubRow.Family -> "10751" in title.genres.split(',')
                HubRow.OriginalFilms,HubRow.OriginalShows -> belongs(HubRow.Apple,title.key) && title.movie==(row==HubRow.OriginalFilms)
                HubRow.OriginalDocs -> belongs(HubRow.Apple,title.key) && "99" in title.genres.split(',')
                else -> belongs(row,title.key)
            }
        }
    }
}
