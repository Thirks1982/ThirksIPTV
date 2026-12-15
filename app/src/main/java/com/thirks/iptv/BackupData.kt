package com.thirks.iptv

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import java.io.File
import java.util.UUID

internal class BackupData(private val ctx:Context) {
    private val gson=Gson()
    private val groupKey=Regex("[0-9a-f]{64}:(live|movie|series)(:order)?")
    private enum class Kind { STRING, SET, FLAG }
    private val schema=buildMap<Pair<String,String>,Pair<Part,Kind>> {
        fun fields(part:Part,store:String,kind:Kind,vararg keys:String) {
            keys.forEach { put(store to it,part to kind) }
        }
        fields(Part.FAV,"favourites",Kind.SET,"names")
        fields(Part.WATCH,"library",Kind.STRING,"watch")
        fields(Part.HISTORY,"library",Kind.STRING,"recent")
        fields(Part.HISTORY,"library",Kind.SET,"watchedMovies")
        fields(Part.PROGRESS,"library",Kind.STRING,"progress")
        fields(Part.ADDONS,"addons",Kind.SET,"urls")
        fields(Part.ADDONS,"stremio_hidden_cats",Kind.SET,"hidden")
        fields(Part.ADDONS,"stremio_hidden_cats",Kind.STRING,"order")
        fields(Part.ADDONS,"stremio_hidden_cats",Kind.FLAG,"hashed_keys_v1")
        fields(Part.KEYS,"ratings",Kind.STRING,"tmdb","omdb","watchmode")
        fields(Part.KEYS,"football_data",Kind.STRING,"key","mmaKey")
        fields(Part.UI,"theme",Kind.STRING,"mode","clockSize","menuOrder","posterSize")
        fields(Part.UI,"theme",Kind.FLAG,"hideRecordings","autoHideMenu","fadeHeader")
        fields(Part.UI,"home_football",Kind.STRING,"position","league")
        fields(Part.UI,"home_football",Kind.SET,"competitions")
        fields(Part.GROUPS,"groups",Kind.FLAG,"hide_channel_placeholders")
    }
    private fun field(store:String,key:String)=
        if(store=="groups" && groupKey.matches(key))
            Part.GROUPS to (if(key.endsWith(":order")) Kind.STRING else Kind.SET)
        else schema[store to key]

    private fun prefs(name:String)=ctx.getSharedPreferences(name,0)
    private val teams get()=File(ctx.filesDir,"my_teams.json")
    private fun teamNames()=if(teams.exists()) gson.fromJson(teams.readText(),Array<String>::class.java).toList() else Sports.myTeams
    private fun values(v:Any)=if(v is Set<*>) v.map { it as String } else listOf(v.toString())

    fun capture(parts:Set<Part>):Archive = synchronized(Store) {
        val rows=mutableListOf<Entry>()
        val state=Store.state
        if(Part.ACCOUNT in parts && !sessionBearing(state.playlistUrl) && !sessionBearing(state.xtream?.host.orEmpty()) && (state.xtream!=null || state.playlistUrl.isNotBlank())) {
            val x=state.xtream ?: Xtream()
            rows.add(Entry(Part.ACCOUNT,"provider","login",listOf(x.host,x.user,x.pass,state.playlistUrl)))
        }
        if(Part.TEAMS in parts) rows.add(Entry(Part.TEAMS,"sports","teams",teamNames()))
        if(Part.VPN in parts) rows.addAll(Profiles.export(ctx))
        val keys=schema.keys + prefs("groups").all.keys.map { "groups" to it }
        for((store,key) in keys) {
            val part=field(store,key)?.first ?: continue
            if(part !in parts) continue
            val v=prefs(store).all[key] ?: continue
            val raw=values(v)
            val safe=when {
                store=="library" && key in setOf("watch","recent","progress") -> {
                    val items=com.google.gson.JsonParser.parseString(raw.single()).asJsonArray
                    val kept=items.filterNot { sessionBearing(it.toString()) }
                    if(kept.isEmpty() && items.size()>0) continue
                    listOf(gson.toJson(kept))
                }
                store=="addons" -> raw.filterNot(::sessionBearing)
                else -> raw
            }
            if(safe.isEmpty() && raw.isNotEmpty()) continue
            rows.add(Entry(part,store,key,safe))
        }
        validate(Archive(rows))
    }

    fun validate(archive:Archive):Archive {
        val seen=mutableSetOf<Pair<String,String>>()
        require(archive.entries.isNotEmpty())
        for(row in archive.entries) {
            val v=row.values
            require(seen.add(row.store to row.key))
            require(v.all { it.length<=4_000_000 })
            when(row.part) {
                Part.ACCOUNT -> {
                    require(row.store=="provider" && row.key=="login" && v.size==4)
                    require(v[0].isNotBlank() || v[3].isNotBlank())
                }
                Part.TEAMS -> require(row.store=="sports" && row.key=="teams" && v.all { it.isNotBlank() })
                Part.VPN -> {
                    require(row.store=="wg" && UUID.fromString(row.key).toString()==row.key)
                    require(v.size==2 && v[0].isNotBlank() && '\u0000' !in v[0])
                    val data=Base64.decode(v[1],2)
                    try { require(data.size in 1..65536); Profiles.validate(data) } finally { data.fill(0) }
                }
                else -> {
                    val (part,kind)=requireNotNull(field(row.store,row.key))
                    require(part==row.part)
                    when(kind) {
                        Kind.STRING -> v.single()
                        Kind.FLAG -> v.single().toBooleanStrict()
                        Kind.SET -> require(v.distinct().size==v.size)
                    }
                    if(row.store=="library") when(row.key) {
                        "watch","recent" -> gson.fromJson(v.single(),Array<Channel>::class.java).forEach { require(it.name.isNotBlank()) }
                        "progress" -> gson.fromJson(v.single(),Array<WatchProgress>::class.java).forEach { require(it.pos>=0 && it.item.name.isNotBlank()) }
                    }
                }
            }
        }
        return archive
    }

    private fun write(row:Entry,v:List<String>?) {
        val edit=prefs(row.store).edit()
        val key=row.key
        if(v==null) edit.remove(key) else when(requireNotNull(field(row.store,key)).second) {
            Kind.SET -> edit.putStringSet(key,v.toSet())
            Kind.FLAG -> edit.putBoolean(key,v.single().toBooleanStrict())
            Kind.STRING -> edit.putString(key,v.single())
        }
        check(edit.commit())
    }

    fun restore(archive:Archive,parts:Set<Part>)=synchronized(Store) {
        val rows=validate(archive).select(parts)
        val existing=if(Part.VPN in parts) Profiles.export(ctx) else emptyList()
        val labels=existing.map { it.values.first() }.toMutableSet()
        val configs=existing.map { it.values.last() }.toMutableSet()
        rollbackOnFailure {
            if(Part.HISTORY in parts) add { Library.init(ctx) }
            for(row in rows) when(row.part) {
                Part.ACCOUNT -> Unit // last fallible operation, with Store's own rollback
                Part.VPN -> {
                    if(!configs.add(row.values.last())) continue
                    val id=UUID.randomUUID().toString()
                    var label=row.values.first()
                    var n=1
                    while(!labels.add(label)) label=row.values.first()+" (import "+(n++)+")"
                    add { Profiles.delete(ctx,id) }
                    val data=Base64.decode(row.values.last(),2)
                    try { Profiles.install(ctx,id,label,data); Profiles.load(ctx,id) } finally { data.fill(0) }
                }
                Part.TEAMS -> {
                    val old=teamNames()
                    add { Sports.setMyTeams(ctx,old); check(teamNames()==old) }
                    Sports.setMyTeams(ctx,row.values)
                    check(teams.exists() && teamNames()==row.values)
                }
                else -> {
                    val old=prefs(row.store).all[row.key]?.let(::values)
                    add { write(row,old) }
                    write(row,row.values)
                }
            }
            if(Part.HISTORY in parts) Library.init(ctx)
            rows.singleOrNull { it.part==Part.ACCOUNT }?.values?.let {
                Store.restoreAccount(if(it[0].isBlank()) null else Xtream(it[0],it[1],it[2]),it[3])
            }
        }
    }
}
