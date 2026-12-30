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
        fields(Part.CHANNELS,"live_quality",Kind.FLAG,"merge")
        fields(Part.SPORTS,"sports_ui",Kind.FLAG,"hideScores")
        fields(Part.SPORTS,"football_data",Kind.STRING,"provider",*SportField.values().map { it.key }.toTypedArray())
        fields(Part.SPORTS,"football_data",Kind.FLAG,"fallback")
        fields(Part.SERVICES,"video_cache",Kind.STRING,"vod_filters")
        fields(Part.SERVICES,"video_cache",Kind.FLAG,"vod_autoplay")
        fields(Part.SERVICES,"youtube_choices",Kind.STRING,"options")
        fields(Part.SERVICES,RELEASE_STORE,Kind.STRING,"options","movies","tv")
        fields(Part.SERVICES,"where_to_watch",Kind.FLAG,"auto")
        fields(Part.SERVICES,"where_to_watch",Kind.STRING,"services2")
        fields(Part.FAV,"favourites",Kind.SET,"names","titles")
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
        for(service in servicesByName.values) {
            fields(Part.UI,"theme",Kind.STRING,service.pref+"Rows")
            fields(Part.UI,"theme",Kind.FLAG,service.pref+"Visible")
        }
        fields(Part.UI,"library_ui",Kind.STRING,*LibraryShelf.entries.filter { it!=LibraryShelf.Overview }.map { it.name }.toTypedArray())
        fields(Part.UI,"theme",Kind.STRING,"mode","clockSize","menuOrder","posterSize")
        fields(Part.UI,"theme",Kind.FLAG,"hideRecordings","autoHideMenu","fadeHeader","cinematic","startupQuotes","hubUkOnly")
        fields(Part.UI,"home_football",Kind.STRING,"position","league","rows","default_size","pinned_rows","slot_order","carousel_source","carousel_catalogue")
        fields(Part.UI,"home_football",Kind.SET,"competitions","hidden_rows","row_sizes","hidden_pins")
        fields(Part.UI,"home_football",Kind.FLAG,"competition_selection_custom",HomeLayout.FEATURED_FIGHTS_ENABLED)
        fields(Part.GROUPS,"groups",Kind.FLAG,"hide_channel_placeholders")
    }
    private fun field(store:String,key:String)=
        if(store=="groups" && groupKey.matches(key))
            Part.GROUPS to (if(key.endsWith(":order")) Kind.STRING else Kind.SET)
        else if(store=="live_quality" && key.startsWith("favourite:")) Part.FAV to Kind.FLAG
        else if(store=="live_quality" && (key.startsWith("merge:") || key.startsWith("preferred:"))) Part.CHANNELS to Kind.STRING
        else schema[store to key]

    val stores get()=schema.keys.map { it.first }.distinct()
    fun category(store:String,key:String)=field(store,key)?.first
    fun isSet(row:Entry)=field(row.store,row.key)?.second==Kind.SET

    private fun prefs(name:String)=ctx.getSharedPreferences(name,0)
    private val teams get()=File(ctx.filesDir,"my_teams.json")
    private fun teamNames()=if(teams.exists()) gson.fromJson(teams.readText(),Array<String>::class.java).toList() else Sports.myTeams
    private fun values(v:Any)=if(v is Set<*>) v.map { it as String } else listOf(v.toString())

    fun capture(parts:Set<Part>,blocked:MutableSet<Part>?=null):Pair<Archive,String> = synchronized(Store) {
        val rows=mutableListOf<Entry>()
        val skipped=mutableMapOf<Part,Int>()
        fun skip(part:Part,n:Int) { if(n>0) skipped[part]=(skipped[part] ?: 0)+n }
        if(Part.ACCOUNT in parts && Store.accountUnavailable) throw CloudFailure("Provider account unavailable. Reconnect or restore before backup.")
        val state=Store.state
        if(Part.ACCOUNT in parts && (sessionBearing(state.playlistUrl) || sessionBearing(state.xtream?.host.orEmpty()))) skip(Part.ACCOUNT,1)
        if(Part.ACCOUNT in parts && !sessionBearing(state.playlistUrl) && !sessionBearing(state.xtream?.host.orEmpty()) && (state.xtream!=null || state.playlistUrl.isNotBlank())) {
            val x=state.xtream ?: Xtream()
            rows.add(Entry(Part.ACCOUNT,"provider","login",listOf(x.host,x.user,x.pass,state.playlistUrl)))
        }
        if(Part.TEAMS in parts) rows.add(Entry(Part.TEAMS,"sports","teams",teamNames()))
        if(Part.VPN in parts) {
            val profiles=try { Profiles.export(ctx) }
            catch(e:Exception) { throw CloudFailure("WireGuard: 0 exported, at least 1 failed. No backup uploaded.") }
            rows.addAll(profiles)
        }
        val storesToScan=listOf("groups","live_quality")
        val snapshots=mutableMapOf<String,Map<String,*>>()
        fun snapshot(store:String)=snapshots.getOrPut(store) { prefs(store).all }
        val keys=schema.keys + storesToScan.flatMap { store -> snapshot(store).keys.map { store to it } }
        for((store,key) in keys) {
            val part=field(store,key)?.first ?: continue
            if(part !in parts) continue
            val v=snapshot(store)[key] ?: continue
            val raw=values(v)
            val safe=when {
                store=="library" && key in setOf("watch","recent","progress") -> {
                    val items=com.google.gson.JsonParser.parseString(raw.single()).asJsonArray
                    val kept=items.filterNot { sessionBearing(it.toString()) }
                    skip(part,items.size()-kept.size)
                    if(kept.isEmpty() && items.size()>0) continue
                    listOf(gson.toJson(kept))
                }
                store=="addons" || store=="favourites" && key=="titles" -> raw.filterNot(::sessionBearing)
                else -> raw
            }
            if(store=="addons" || store=="favourites" && key=="titles") skip(part,raw.size-safe.size)
            if(safe.isEmpty() && raw.isNotEmpty()) continue
            rows.add(Entry(part,store,key,safe))
        }
        if(blocked!=null) {
            blocked.addAll(skipped.keys)
            rows.removeAll { it.part in blocked }
            val archive=Archive(rows)
            if(rows.isNotEmpty()) validate(archive)
            return@synchronized archive to ""
        }
        if(rows.isEmpty()) throw CloudFailure("No selected data to back up.\n"+categorySummary(parts,emptyMap(),skipped,"session credentials"))
        validate(Archive(rows)) to (categorySummary(parts-Part.VPN,counts(rows),skipped,"session credentials") +
            (if(Part.VPN in parts) "\nWireGuard: "+rows.count { it.part==Part.VPN }+" exported, 0 skipped, 0 failed" else ""))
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

    fun counts(rows:List<Entry>):Map<Part,Int> = rows.groupBy { it.part }.mapValues { (_, entries) ->
        entries.sumOf { row ->
            when {
                row.part==Part.TEAMS || field(row.store,row.key)?.second==Kind.SET -> row.values.size
                row.store=="library" -> com.google.gson.JsonParser.parseString(row.values.single()).asJsonArray.size()
                else -> 1
            }
        }
    }

    fun restore(archive:Archive,parts:Set<Part>,removed:List<Entry> = emptyList())=synchronized(Store) {
        val rows=if(archive.entries.isEmpty() && removed.isNotEmpty()) emptyList() else validate(archive).select(parts)
        val existing=try { if(Part.VPN in parts) Profiles.export(ctx) else emptyList() }
        catch(e:Exception) { throw CloudFailure("Restore failed while checking existing WireGuard profiles. No settings changed.") }
        val labels=existing.map { it.values.first() }.toMutableSet()
        val configs=existing.map { it.values.last() }.toMutableSet()
        val skipped=mutableMapOf<Part,Int>()
        var processing:Part?=if(Part.VPN in parts) Part.VPN else null
        try {
            rollbackOnFailure {
                if(Part.HISTORY in parts) add { Library.init(ctx) }
                for(row in removed) {
                    processing=row.part
                    when(row.part) {
                        Part.ACCOUNT -> Unit
                        Part.VPN -> {
                            check(Profiles.canRemove(row.key))
                            add {
                                val raw=Base64.decode(row.values.last(),2)
                                try { Profiles.install(ctx,row.key,row.values.first(),raw) } finally { raw.fill(0) }
                            }
                            Profiles.delete(ctx,row.key)
                            check(Profiles.list(ctx).none { it.id==row.key })
                        }
                        else -> {
                            val old=prefs(row.store).all[row.key]?.let(::values)
                            add { write(row,old) }
                            write(row,null)
                        }
                    }
                }
                for(row in rows) {
                    processing=row.part
                    when(row.part) {
                        Part.ACCOUNT -> Unit // last fallible operation, with Store's own rollback
                        Part.VPN -> {
                            if(!configs.add(row.values.last())) {
                                skipped[Part.VPN]=(skipped[Part.VPN] ?: 0)+1
                                continue
                            }
                            val id=UUID.randomUUID().toString()
                            var label=row.values.first()
                            var n=1
                            while(!labels.add(label)) label=row.values.first()+" (import "+(n++)+")"
                            add { Profiles.delete(ctx,id) }
                            val data=Base64.decode(row.values.last(),2)
                            try { Profiles.install(ctx,id,label,data); Profiles.verify(ctx,id,label.trim(),data) } finally { data.fill(0) }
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
                }
                if(Part.HISTORY in parts) { processing=Part.HISTORY; Library.init(ctx) }
                if(removed.any { it.part==Part.ACCOUNT }) Store.restoreAccount(null,"")
                rows.singleOrNull { it.part==Part.ACCOUNT }?.values?.let {
                    processing=Part.ACCOUNT
                    Store.restoreAccount(if(it[0].isBlank()) null else Xtream(it[0],it[1],it[2]),it[3])
                }
            }
        } catch(e:RollbackFailure) {
            throw CloudFailure("Restore failed in "+(processing?.title ?: "selected data")+". Rollback incomplete. Check local settings.")
        } catch(e:Exception) {
            throw CloudFailure("Restore failed in "+(processing?.title ?: "selected data")+". Changes were rolled back."+(if(processing==Part.VPN) " WireGuard: 0 restored, 1 failed." else ""))
        }
        if(removed.any { it.part==Part.VPN } || Part.VPN in parts && rows.count { it.part==Part.VPN }>(skipped[Part.VPN] ?: 0)) Profiles.refresh()
        val restored=counts(rows).mapValues { (part,count) -> count-(skipped[part] ?: 0) }
        categorySummary(parts-Part.VPN,restored,skipped,"already present") +
            (if(Part.VPN in parts) "\nWireGuard: "+(restored[Part.VPN] ?: 0)+" restored, "+
                (skipped[Part.VPN] ?: 0)+" skipped (already present), 0 failed" else "")
    }
}
