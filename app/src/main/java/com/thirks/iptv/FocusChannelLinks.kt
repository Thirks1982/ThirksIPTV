package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf

/** Persist logical channel identity and an opaque source fingerprint, not URLs or credentials. */
internal class FocusChannelLinks(context:Context) {
    private val prefs=context.getSharedPreferences("football_channel_links",Context.MODE_PRIVATE)
    companion object { val revision=mutableIntStateOf(0) }
    private fun key(event:SportEvent,team:String?)=if(team==null)"match:"+footballFocusMatchId(event) else "team:"+SportIdentity.canonical(team)
    private fun keys(event:SportEvent,team:String?):List<String> {
        if(team==null)return listOf(key(event,null))
        return (listOf(key(event,team))+prefs.all.keys.filter{it.startsWith("team:") &&
            Sports.exactTeamName(it.removePrefix("team:"),team)}).distinct()
    }
    fun save(event:SportEvent,team:String?,channel:Channel,quality:LiveQuality,exact:Boolean=false) {
        val field=key(event,team)
        val editor=prefs.edit()
        keys(event,team).forEach{editor.remove(it)}
        editor.putString(field,quality.key(channel)+"\n"+LiveIdentity.source(channel)+if(exact) "\nexact" else "")
        // Bound old per-fixture links without evicting permanent team preferences.
        val old=prefs.all.keys.filter{it.startsWith("match:") && it!=field}
        if(team==null && old.size>=100) old.take(old.size-99).forEach{editor.remove(it)}
        editor.apply()
        revision.intValue++
    }
    fun remove(event:SportEvent,team:String?) {
        prefs.edit().apply{keys(event,team).forEach{remove(it)}}.apply()
        revision.intValue++
    }
    fun has(event:SportEvent,team:String?)=keys(event,team).any{prefs.contains(it)}
    fun linked(event:SportEvent,team:String?,live:List<Channel>,quality:LiveQuality):Channel? {
        val saved=keys(event,team).firstNotNullOfOrNull{prefs.getString(it,null)} ?: return null
        val fields=saved.split('\n',limit=3)
        val index = quality.index.takeIf { it.visible === live }
        val candidates = if (index != null) index.variants[fields[0]].orEmpty().filter { it.url.isNotBlank() }
            else live.filter { it.type=="live" && it.url.isNotBlank() && quality.key(it)==fields[0] }
        val original = fields.getOrNull(1)?.let { id ->
            if (index != null) index.bySource[id]
            else live.firstOrNull { it.type=="live" && it.url.isNotBlank() && LiveIdentity.source(it)==id }
        }
        if (fields.getOrNull(2)=="exact" && original!=null) return original
        val variants=if(candidates.isNotEmpty())candidates else original?.let{quality.variants(it,live)}.orEmpty()
        return variants.firstOrNull()?.let{quality.preferred(it,variants)}
    }
    fun candidates(event:SportEvent,live:List<Channel>,quality:LiveQuality):List<SportsChannelMatch> {
        if(event.kind!="football" || event.phase=="post")return emptyList()
        return listOf<String?>(null,event.home,event.away).filter{it==null || it.isNotBlank()}.mapNotNull{team->
            linked(event,team,live,quality)?.let{
                SportsChannelMatch(it,ChannelEvidence.Linked,if(team==null)"Linked for this match" else "Permanent team link · $team",SportsChannelMatching.channelTerritory(it))
            }
        }.distinctBy{quality.key(it.channel)}
    }
    /** Match-specific link wins; competing team links are ambiguous and need a manual choice. */
    fun autoLinked(event:SportEvent,live:List<Channel>,quality:LiveQuality):Channel? =
        linked(event,null,live,quality) ?: listOf(event.home,event.away).mapNotNull{linked(event,it,live,quality)}
            .distinctBy(quality::key).singleOrNull()
}
