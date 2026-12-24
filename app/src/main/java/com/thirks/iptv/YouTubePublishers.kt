package com.thirks.iptv

import com.google.gson.JsonObject

/** Pinned channel links from the sources in docs/YOUTUBE.md. A name alone never enables a channel. */
internal data class VideoPublisher(
    val name: String, val site: String, val id: String, val handle: String,
    val aliases: List<String> = emptyList()
) {
    val link get() = youtubeChannelLink(id.ifEmpty { handle })

    fun matches(row: JsonObject): Boolean {
        val returned = row.field("id")
        if (!channelIdPattern.matches(returned) || (id.isNotEmpty() && returned != id) ||
            row.child("contentDetails").child("relatedPlaylists").field("uploads").isBlank()) return false
        val snippet = row.child("snippet")
        if ((aliases + name).none { it.equals(snippet.field("title").trim(),ignoreCase=true) }) return false
        // Match the official channel URL or an HTTPS publisher link on the pinned channel.
        val url = snippet.field("customUrl").trim().trimEnd('/')
        if (url.equals(handle,true)) return true
        if (id.isEmpty()) return false
        val domain = Regex.escape(site.removePrefix("www."))
        return Regex("""(?i)https://(?:www\.)?$domain(?:[/?#\s]|$)""").containsMatchIn(snippet.field("description"))
    }
}

internal fun youtubeChannelLink(value: String): String = when {
    channelIdPattern.matches(value) -> "https://www.youtube.com/channel/$value"
    handlePattern.matches(value) -> "https://www.youtube.com/$value"
    else -> error("Invalid YouTube channel link")
}

internal const val TNT_FIGHT_SPORTS = "UC-hWvVvE-crFl5vg5G8QbqA"

internal val videoPublishers = mapOf(
    VideoGroup.Football to listOf(
        VideoPublisher("Sky Sports Premier League","www.skysports.com","UCNAf1k0yIjyGu3k9BwAg3lg","@SkySportsPremierLeague"),
        VideoPublisher("Sky Sports Football","www.skysports.com","UCZ7wY7MRDSygp63HIEfdQZA","@SkySportsFootball"),
        VideoPublisher("TNT Sports","www.tntsports.co.uk","UC4i_9WvfPRTuRWEaWyfKuFw","@TNTSportsFootball",listOf("TNT Sports Football")),
        VideoPublisher("Premier League","www.premierleague.com","UCG5qGWdu8nIRZqJ_GgDwQ-w","@premierleague"),
        VideoPublisher("EFL","www.efl.com","UCCmo_NIuQR5eU4AvBa6sEQQ","@theEFL",listOf("EFL - English Football League")),
        VideoPublisher("Oxford United","www.oufc.co.uk","UCuLAsHtoOl-GF33JKmo8kzA","@OxfordUnitedOfficial",listOf("Oxford United Official","Oxford United FC")),
        VideoPublisher("Manchester United","www.manutd.com","UC6yW44UGJJBvYTlfC7CRg2Q","@manutd")
    ),
    VideoGroup.Combat to listOf(
        VideoPublisher("TNT Fight Sports","www.tntsports.co.uk",TNT_FIGHT_SPORTS,"@TNTFightSports"),
        VideoPublisher("UFC","www.ufc.com","UCvgfXK4nTYKudb0rFR6noLA","@ufc",listOf("UFC - Ultimate Fighting Championship")),
        // No independent ID evidence for this regional channel. Do not substitute UFC Eurasia.
        VideoPublisher("UFC Europe","www.ufc.com","","@UFCEurope"),
        VideoPublisher("Queensberry","queensberry.co.uk","UCP3MOjimNiqqkhBcuXzO0RA","@QueensberryPromotions",
            listOf("Queensberry Promotions","Frank Warren's Queensberry Promotions","Queensberry Boxing")),
        VideoPublisher("Matchroom Boxing","www.matchroomboxing.com","UC7LReVje9aPB4B6XAsXX8WQ","@MatchroomBoxing"),
        VideoPublisher("DAZN Boxing","www.dazn.com","UCurvRE5fGcdUgCYWgh-BDsg","@DAZNBoxing"),
        VideoPublisher("Top Rank","toprank.com","UCbzRzJNHx7ZLlJML9BjZQVQ","@toprank",listOf("Top Rank Boxing")),
        VideoPublisher("PFL","pflmma.com","UCPrONRG9hO1f-OrxW-WH-xg","@PFLMMA",listOf("PFL MMA","Professional Fighters League"))
    ),
    VideoGroup.Entertainment to listOf(
        VideoPublisher("Netflix","www.netflix.com","UCWOA1ZGywLbqmigxE4Qlvuw","@Netflix"),
        // The old UK ID now belongs to Still Watching Netflix. Do not silently substitute it.
        VideoPublisher("Netflix UK & Ireland","www.netflix.com","","@NetflixUK",
            listOf("Netflix UK and Ireland","Netflix UK & Ireland Official")),
        VideoPublisher("Prime Video","www.primevideo.com","UCQJWtTnAHhEG5w4uN0udnUQ","@PrimeVideo"),
        VideoPublisher("Apple TV","tv.apple.com","UC1Myj674wRVXB9I4c6Hm5zA","@AppleTV",listOf("Apple TV+")),
        VideoPublisher("Disney+","www.disneyplus.com","UCIrgJInjLS2BhlHOMDW7v0g","@DisneyPlus",listOf("Disney Plus")),
        VideoPublisher("BBC","www.bbc.co.uk","UCCj956IF62FbT7Gouszaj9w","@BBC"),
        VideoPublisher("HBO","www.hbo.com","UCVTQuK2CaWaTgSsoNkn5AiQ","@HBO"),
        VideoPublisher("Paramount+","www.paramountplus.com","UCrRttZIypNTA1Mrfwo745Sg","@ParamountPlus",listOf("Paramount Plus")),
        VideoPublisher("Focus Features","www.focusfeatures.com","UCU4SM3j_9TNWaSu8KdGV50g","@FocusFeatures"),
        VideoPublisher("Universal Pictures","www.universalpictures.com","UCq0OueAsdxH6b8nyAspwViw","@UniversalPictures"),
        VideoPublisher("Warner Bros.","www.warnerbros.com","UCjmJDM5pRKbUlVIzDYYWb6g","@WarnerBros",listOf("Warner Bros. Pictures","Warner Bros. Entertainment")),
        VideoPublisher("Sony Pictures","www.sonypictures.com","UCz97F7dMxBNOfGYu3rx8aCw","@SonyPictures",listOf("Sony Pictures Entertainment")),
        VideoPublisher("Lionsgate","www.lionsgate.com","UCJ6nMHaJPZvsJ-HmUmj1SeA","@LionsgateMovies",listOf("Lionsgate Movies"))
    )
)

internal fun VideoOptions.pendingDefaults(movies: Boolean) = videoPublishers
    .filterKeys { (it == VideoGroup.Entertainment) == movies }.values.flatten()
    .filter { p -> p.id.isNotEmpty() && p.name !in removed && p.name !in labels.values && channels.none { it.id == p.id } }
    .take(50-channels.size)

internal fun VideoOptions.addDefaults(matched: List<VideoPublisher>): VideoOptions {
    val additions = videoPublishers.flatMap { (group,publishers) ->
        publishers.filter { it in matched && it in pendingDefaults(group == VideoGroup.Entertainment) }
            .map { Subscription(it.id,group) to it.name }
    }.take(50-channels.size)
    return copy(channels=channels+additions.map { it.first },labels=labels+additions.associate { it.first.id to it.second })
}
