package com.thirks.iptv

import java.io.File
import java.io.IOException

internal fun posterModelId(file:File,revision:Long)=file.toURI().toString()+"#"+revision

internal class PosterStore(private val privateDir:File,private val cacheDir:File) {
    private fun stableOwned(key:String)=File(privateDir,"combat-selected/"+aiDigest(key.substringBeforeLast('|')))
    fun legacyOwned(key:String)=File(privateDir,"combat-selected/"+aiDigest(key))
    fun owned(key:String)=stableOwned(key).takeIf { it.isFile } ?: legacyOwned(key)
    fun shared(key:String)=File(privateDir,"combat-shared/"+aiDigest(key))
    fun cached(key:String)=File(cacheDir,"ai-selected/"+aiDigest(key))

    fun resolve(key:String,now:Long,aiEnabled:Boolean):File? {
        if(key.startsWith("event|")) {
            owned(key).takeIf { it.isFile }?.let { return it }
            shared(key).takeIf { it.isFile }?.let { return it }
        }
        return cached(key).takeIf { aiEnabled && it.isFile && now-it.lastModified() in 0..7*DAY_MS }
    }

    fun save(key:String,bytes:ByteArray,manual:Boolean,shared:Boolean):File = synchronized(writeLock) {
        require(bytes.isNotEmpty() && bytes.size<=4000000)
        val file=when {
            shared -> shared(key)
            manual && key.startsWith("event|") -> stableOwned(key)
            else -> cached(key)
        }
        val directory=requireNotNull(file.parentFile)
        if(!directory.isDirectory && !directory.mkdirs()) throw IOException("Poster storage unavailable")
        val temporary=File.createTempFile("choice",".part",directory)
        try {
            temporary.writeBytes(bytes)
            if(!temporary.renameTo(file)) throw IOException("Could not replace saved poster")
            directory.listFiles()?.filter { it!=file && it.name.length==64 }
                ?.sortedByDescending { it.lastModified() }?.drop(23)?.forEach { it.delete() }
            file
        } finally { temporary.delete() }
    }

    private companion object { val writeLock=Any() }
}
