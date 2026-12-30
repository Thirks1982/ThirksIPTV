package com.thirks.iptv

import java.io.*
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

internal data class LiveProgress(val phase:String,val done:Int,val total:Int) {
    private val counting get()=total>0 && done>0
    val label get()=if(counting) "$phase · $done / $total" else phase
    val percent get()=when(phase) {
        "Applying channel preferences" -> 69
        "Indexing channels" -> 57+12*done/total.coerceAtLeast(1)
        else -> 45+12*done/total.coerceAtLeast(1)
    }
}
internal data class LiveDerived(
    val sources:Map<Channel,String>, val keys:Map<Channel,String>,
    val aliases:Map<String,String>, val services:Map<Channel,String>, val hit:Boolean
)

/** Ordered, whole-catalogue match. A new sibling can change an existing channel's identity.
 * Only derived fields are persisted. Visibility and user overrides are applied after restore. */
internal object LiveIndexCache {
    private const val limit=16L*1024*1024
    private fun fingerprint(rows:List<Channel>):ByteArray {
        val hash=MessageDigest.getInstance("SHA-256")
        fun field(s:String) {
            val bytes=s.toByteArray()
            for(i in 3 downTo 0) hash.update((bytes.size ushr (8*i)).toByte())
            hash.update(bytes)
        }
        field("live-1") // bump when identity or broadcaster rules change
        for(c in rows) {
            field(c.url); field(c.streamId); field(c.sourceVariant.orEmpty())
            field(c.name); field(c.group); field(c.country); field(c.tvgId)
        }
        return hash.digest()
    }

    private fun read(file:File,id:ByteArray,rows:List<Channel>):LiveDerived? {
        if(file.length() !in 1..limit) return null
        val crc=CRC32()
        DataInputStream(CheckedInputStream(file.inputStream().buffered(),crc)).use { input ->
            if(!ByteArray(id.size).also(input::readFully).contentEquals(id) || input.readInt()!=rows.size) return null
            val sources=HashMap<Channel,String>()
            val keys=LinkedHashMap<Channel,String>()
            val services=HashMap<Channel,String>()
            for(c in rows) {
                sources[c]=input.readUTF()
                keys[c]=input.readUTF()
                services[c]=input.readUTF()
            }
            val count=input.readInt()
            if(count !in 0..rows.size) return null
            val aliases=HashMap<String,String>()
            repeat(count) { aliases[input.readUTF()]=input.readUTF() }
            if(crc.value!=input.readLong() || input.read()!=-1) return null
            return LiveDerived(sources,keys,aliases,services,true)
        }
    }

    private fun save(file:File,id:ByteArray,rows:List<Channel>,data:LiveDerived) {
        val tmp=File(file.parentFile,file.name+".tmp")
        val crc=CRC32()
        try {
            DataOutputStream(CheckedOutputStream(tmp.outputStream().buffered(),crc)).use { out ->
                out.write(id)
                out.writeInt(rows.size)
                for(c in rows) {
                    out.writeUTF(data.sources.getValue(c))
                    out.writeUTF(data.keys.getValue(c))
                    out.writeUTF(data.services.getValue(c))
                    if(out.size()>limit) return
                }
                out.writeInt(data.aliases.size)
                for((old,key) in data.aliases) {
                    out.writeUTF(old); out.writeUTF(key)
                    if(out.size()>limit) return
                }
                out.writeLong(crc.value)
            }
            if(tmp.length()<=limit) tmp.renameTo(file)
        } finally { tmp.delete() }
    }

    // Only called by the background index worker. A superseding job can reuse the completed file.
    fun prepare(rows:List<Channel>,file:File?,report:(LiveProgress)->Unit):LiveDerived =
        if(file==null) derive(rows,null,report) else synchronized(this) { derive(rows,file,report) }

    private fun derive(rows:List<Channel>,file:File?,report:(LiveProgress)->Unit):LiveDerived {
        val id=if(file!=null) fingerprint(rows) else null
        if(file!=null && id!=null) try {
            read(file,id,rows)?.let { return it }
        } catch(_:IOException) { /* Truncated or obsolete. Rebuild from the catalogue. */ }
        val sources=HashMap<Channel,String>()
        val services=HashMap<Channel,String>()
        val keys=LiveIdentity.automaticKeys(rows) { report(LiveProgress("Matching channels",it,rows.size)) }
        val aliases=HashMap<String,String>()
        val ambiguous=HashSet<String>()
        rows.forEachIndexed { i,c ->
            sources[c]=LiveIdentity.source(c)
            if(file!=null) services[c]=SportsChannelMatching.normaliseChannel(c)
            val old=LiveIdentity.legacyKey(c)
            val key=keys.getValue(c)
            if(old !in ambiguous && aliases.getOrPut(old) { key }!=key) {
                aliases.remove(old)
                ambiguous.add(old)
            }
            if(i%256==255 || i==rows.lastIndex) report(LiveProgress("Indexing channels",i+1,rows.size))
        }
        val result=LiveDerived(sources,keys,aliases,services,false)
        if(file!=null && id!=null) try { save(file,id,rows,result) } catch(_:IOException) { /* optional cache */ }
        return result
    }
}
