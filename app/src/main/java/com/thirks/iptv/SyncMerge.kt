package com.thirks.iptv

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.security.MessageDigest
import java.util.UUID

// Revisions belong to individual items. A null payload is a durable deletion.
internal class SyncItem(val part:Part,val version:String,val row:Entry?,val event:Long=0)
internal class Seen(val version:String,val hash:String?)
internal typealias Items = Map<String,SyncItem>
internal class SyncBase(val revision:String,val seen:Map<String,Seen>,
                        val attempted:Map<String,Seen> = emptyMap(),
                        val confirmedState:String? = null, val saveId:String? = null,
                        val cipherHash:String? = null) {
    fun canReuse(file:Snapshot)=revision.isNotEmpty() && revision==file.rev &&
        cipherHash!=null && attempted.isEmpty() && file.size in 53..9_000_000
    fun matches(local:Items,parts:Set<Part>) =
        revision.isNotBlank() && attempted.isEmpty() && confirmedState!=null &&
            confirmedState==stateFingerprint(local,parts)

    // The server may have committed a conditional write even if the response
    // never arrived. Only acknowledge item versions actually observed there.
    fun confirmed(remote:Items)=seen+attempted.filter { (id,value) -> remote[id]?.version==value.version }
}
private val codec=Gson()
internal fun ciphertextHash(bytes:ByteArray)=hexDigest(MessageDigest.getInstance("SHA-256").digest(bytes))
private fun digest(value:String)=hexDigest(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
private fun hexDigest(bytes:ByteArray)=buildString {
    for(b in bytes) {
        append("0123456789abcdef"[(b.toInt() shr 4) and 15])
        append("0123456789abcdef"[b.toInt() and 15])
    }
}
internal fun Entry.fingerprint()=digest(codec.toJson(if(part==Part.VPN) values.last() else values))

// Include scope and live membership so missed preference callbacks, removals and
// re-enabled categories cannot be mistaken for a clean local replica.
internal fun stateFingerprint(items:Items,parts:Set<Part>):String {
    val live=items.filterValues { it.row!=null }.mapValues { it.value.row!!.fingerprint() }
    return digest(codec.toJson(listOf(parts.map { it.name }.sorted(),live.toSortedMap())))
}

internal fun syncId(store:String,key:String,identity:String)=digest(codec.toJson(listOf(store,key,identity)))

private fun SyncItem.recent()=row?.store=="library" && row.key=="recent"
private fun validEvent(event:Long,now:Long)=if(event in 1..(now+300_000L)) event else 0L

// These two local lists are display windows. Absence alone is never a delete.
internal fun displayWindow(items:Items):Items {
    val progress=items.filterValues { it.part==Part.PROGRESS && it.row!=null }
    val recent=items.filterValues { it.recent() }
    val overflow=(progress.entries.sortedByDescending { it.value.event }.drop(30) +
        recent.entries.sortedByDescending { it.value.event }.drop(20)).map { it.key }
    return items-overflow
}

internal fun reconcile(local:Items,remote:Items,seen:Map<String,Seen>,enabled:Set<Part>,
                       resets:Map<String,Long> = emptyMap(),now:Long=System.currentTimeMillis()):Items {
    val result=remote.toMutableMap()
    for(id in local.keys+remote.keys+seen.keys+resets.keys) {
        val here=local[id]
        val there=remote[id]
        val before=seen[id]
        val part=there?.part ?: here?.part ?: if(id in resets) Part.PROGRESS else continue
        if(part !in enabled) continue
        val reset=if(part==Part.PROGRESS && here==null) resets[id] else null
        if(here==null && (there?.recent()==true || part==Part.PROGRESS && reset==null)) continue
        val hash=here?.row?.fingerprint()
        val event=validEvent(reset ?: here?.event ?: 0L,now)
        if(reset!=null) {
            if(event==0L) continue
            if(there!=null) {
                val other=validEvent(there.event,now)
                if(other>event || other==event && there.row==null) continue
            }
        } else {
            if(hash==there?.row?.fingerprint() || before!=null && hash==before.hash) continue
            if(there!=null && there.version!=before?.version) {
                // A legacy undated deletion remains authoritative. For a timed
                // completion a genuinely newer replay can win, even at 30s.
                val releaseFeed=here?.row?.let { it.store==RELEASE_STORE && it.key in setOf("tv","movies") } == true
                if(part!=Part.PROGRESS && here?.recent()!=true && !releaseFeed) continue
                if(there.row==null && there.event==0L) continue
                if(here==null || event<=validEvent(there.event,now)) continue
            }
        }
        result[id]=SyncItem(part,UUID.randomUUID().toString(),here?.row,event)
    }
    return result
}

internal fun encodeSync(items:Items):Archive =
    Archive(listOf(Entry(Part.UI,"sync","v1",items.map { (id,item) -> id+codec.toJson(item) })))

internal fun decodeSync(archive:Archive):Items {
    val entry=archive.entries.single()
    require(entry.store=="sync" && entry.key=="v1")
    val result=linkedMapOf<String,SyncItem>()
    for(line in entry.values) {
        val id=line.take(64)
        val item=codec.fromJson(line.substring(64),SyncItem::class.java)
        require(item.version.isNotBlank() && item.part in Part.values())
        require(item.row==null || item.row.part==item.part)
        require(result.put(id,item)==null)
    }
    return result
}

internal class SyncRows(private val isSet:(Entry)->Boolean) {
    private fun library(row:Entry)=row.store=="library" && row.key in setOf("watch","recent","progress")
    private fun collection(row:Entry)=isSet(row) || row.part==Part.TEAMS
    fun split(rows:List<Entry>):Items {
        val items=linkedMapOf<String,SyncItem>()
        for(row in rows) {
            fun put(identity:String,values:List<String>,event:Long=0) {
                val key=if(row.part==Part.VPN) "" else row.key
                val id=syncId(row.store,key,identity)
                if(event>(items[id]?.event ?: Long.MIN_VALUE)) items[id]=SyncItem(row.part,"",Entry(row.part,row.store,row.key,values),event)
            }
            when {
                row.store==RELEASE_STORE && row.key!="options" -> put("",row.values,parseBatch(row.values.single()).time)
                row.part==Part.VPN -> put(row.values.last(),row.values)
                collection(row) -> row.values.forEach { put(it,listOf(it)) }
                library(row) -> for(element in JsonParser.parseString(row.values.single()).asJsonArray) {
                    val progress=row.part==Part.PROGRESS
                    val channel=codec.fromJson(if(progress) element.asJsonObject["item"] else element,Channel::class.java)
                    val event=when {
                        progress -> element.asJsonObject["ts"].asLong
                        row.key=="recent" -> element.asJsonObject["recentAt"]?.asLong ?: 0L
                        else -> 0L
                    }
                    put(Library.id(channel),listOf(element.toString()),event)
                }
                else -> put("",row.values)
            }
        }
        return items
    }

    fun join(items:Items):List<Entry> {
        return items.values.filter { it.row!=null }.groupBy { it.row!!.store to it.row.key }.map { (_,members) ->
            val group=members.map { it.row!! }
            val row=group.first()
            val values=when {
                collection(row) -> group.flatMap { it.values }
                library(row) -> {
                    val list=if(row.key=="watch") group else members.sortedByDescending { it.event }.map { it.row!! }
                    listOf(list.joinToString(",","[","]") { it.values.single() })
                }
                else -> group.single().values
            }
            Entry(row.part,row.store,row.key,values)
        }
    }

    fun changes(current:List<Entry>,merged:Items):Pair<List<Entry>,List<Entry>> {
        val old=current.associateBy { it.store to it.key }
        val next=join(merged).associateBy { it.store to it.key }
        val changed=mutableListOf<Entry>()
        val removed=mutableListOf<Entry>()
        val configs=current.filter { it.part==Part.VPN }.map { it.values.last() }.toSet()
        val incoming=next.values.filter { it.part==Part.VPN }.map { it.values.last() }.toSet()
        for((key,row) in next) {
            if(row.part==Part.VPN) {
                if(row.values.last() !in configs) changed.add(row)
            } else if(old[key]?.values!=row.values) changed.add(row)
        }
        for((key,row) in old) {
            if(row.part==Part.VPN) {
                if(row.values.last() !in incoming) removed.add(row)
            } else if(key !in next) when {
                library(row) -> if(row.values.single()!="[]") changed.add(Entry(row.part,row.store,row.key,listOf("[]")))
                collection(row) -> if(row.values.isNotEmpty()) changed.add(Entry(row.part,row.store,row.key,emptyList()))
                else -> removed.add(row)
            }
        }
        return changed to removed
    }
}
