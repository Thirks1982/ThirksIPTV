package com.thirks.iptv

/** type: live | movie | series | episode */
data class Channel(val name: String, val url: String, val group: String = "", val logo: String = "",
                   val tvgId: String = "", val country: String = "", val type: String = "live",
                   val streamId: String = "", val archiveDays: Int = 0, val plot: String = "",
                   val rating: String = "", val seriesId: String = "", val addedAt: Long = 0L,
                   val imdbId:String? = null, val tmdbId:String? = null, val releaseYear:String? = null,
                   val catalogueAliases:List<String>?=null, val catalogueEpisode:String?=null, val sourceVariant:String?=null, val fileSize:Long?=null,val episodeRuntime:String?=null, val addonProvider:String?=null, val releaseInfo:ReleaseInfo?=null, val playedAt:Long?=null,val catalogueTitle:String?=null)
data class Rule(val mode: String, val field: String, val pattern: String)
data class Profile(val name: String, val rules: List<Rule>)
data class Xtream(val host: String = "", val user: String = "", val pass: String = "")
data class Prog(val start: Long, val stop: Long, val title: String, val desc: String)
data class State(
    var playlistUrl: String = "",
    var xtream: Xtream? = null,
    var channels: List<Channel> = emptyList(),
    var profiles: List<Profile> = listOf(Profile("UK only", listOf(Rule("include", "group", "(?i)^(UK|GB)")))),
    var active: String = "All channels"
)
