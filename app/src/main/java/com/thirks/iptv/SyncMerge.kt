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
                        val confirmedState:String? = null, val saveId:String? = null) {
    fun matches(local:Items,parts:Set<Part>) =
        revision.isNotBlank() && attempted.isEmpty() && confirmedState!=null &&
            confirmedState==stateFingerprint(local,parts)

    // The server may have committed a conditional write even if the response
    // never arrived. Only acknowledge item versions actually observed there.
    fun confirmed(remote:Items)=seen+attempted.filter { (id,value) -> remote[id]?.version==value.version }
}
private val codec=Gson()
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

internal fun reconcile(local:Items,remote:Items,seen:Map<String,Seen>,enabled:Set<Part>):Items {
    val result=remote.toMutableMap()
    for(id in local.keys+remote.keys+seen.keys) {
        val here=local[id]
        val there=remote[id]
        val before=seen[id]
        val part=there?.part ?: here?.part ?: continue
        if(part !in enabled) continue
        val hash=here?.row?.fingerprint()
        if(hash==there?.row?.fingerprint()) continue
        if(before!=null && hash==before.hash) continue
        // A stale client cannot resurrect a deletion or replace a concurrently edited
        // setting. Viewing events compare timestamps, never the furthest position.
        if(there!=null && there.version!=before?.version) {
            if(part!=Part.PROGRESS || there.row==null || here==null || here.event<=there.event) continue
        }
        result[id]=SyncItem(part,UUID.randomUUID().toString(),here?.row,here?.event ?: 0)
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

internal class SyncRows(private val data:BackupData) {
    private fun library(row:Entry)=row.store=="library" && row.key in setOf("watch","recent","progress")
    private fun collection(row:Entry)=data.isSet(row) || row.part==Part.TEAMS
    fun split(rows:List<Entry>):Items {
        val items=linkedMapOf<String,SyncItem>()
        for(row in rows) {
            fun put(identity:String,values:List<String>,event:Long=0) {
                val key=if(row.part==Part.VPN) "" else row.key
                val id=digest(codec.toJson(listOf(row.store,key,identity)))
                if(id !in items) items[id]=SyncItem(row.part,"",Entry(row.part,row.store,row.key,values),event)
            }
            when {
                row.part==Part.VPN -> put(row.values.last(),row.values)
                collection(row) -> row.values.forEach { put(it,listOf(it)) }
                library(row) -> for(element in JsonParser.parseString(row.values.single()).asJsonArray) {
                    val progress=row.part==Part.PROGRESS
                    val channel=codec.fromJson(if(progress) element.asJsonObject["item"] else element,Channel::class.java)
                    put(Library.id(channel),listOf(element.toString()),if(progress) element.asJsonObject["ts"].asLong else 0)
                }
                else -> put("",row.values)
            }
        }
        return items
    }

    fun join(items:Items):List<Entry> {
        val rows=items.values.mapNotNull { it.row }
        return rows.groupBy { it.store to it.key }.map { (_,group) ->
            val row=group.first()
            val values=when {
                collection(row) -> group.flatMap { it.values }
                library(row) -> {
                    val list=if(row.part==Part.PROGRESS) group.sortedByDescending {
                        JsonParser.parseString(it.values.single()).asJsonObject["ts"].asLong
                    } else group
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
