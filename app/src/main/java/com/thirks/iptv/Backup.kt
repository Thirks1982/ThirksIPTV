package com.thirks.iptv

import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal enum class Part(val title:String) {
    ACCOUNT("IPTV account and playlist"), GROUPS("Group order and visibility"),
    FAV("Live favourites"), WATCH("Watchlist"), HISTORY("Viewing history"),
    PROGRESS("Progress"), ADDONS("Add ons"), KEYS("API keys"),
    TEAMS("Favourite teams"), UI("Appearance and Home"), VPN("Share WireGuard profiles"),
    CHANNELS("Channel merging and preferred sources"), SPORTS("Sports preferences"), SERVICES("Streaming services");
    companion object {
        val manual=values().toSet()-setOf(CHANNELS,SPORTS,SERVICES)
    }
}

internal class Entry(val part:Part, val store:String, val key:String, val values:List<String>)
internal class Archive(val entries:List<Entry>) {
    fun defaultSelection()=entries.map { it.part }.toSet().intersect(setOf(Part.VPN))
    fun select(parts:Set<Part>):List<Entry> {
        require(parts.isNotEmpty() && entries.map { it.part }.containsAll(parts))
        return entries.filter { it.part in parts }
    }
}

internal fun InputStream.limited(max:Int):ByteArray = use {
    val out=ByteArrayOutputStream()
    val buf=ByteArray(8192)
    while(true) {
        val n=read(buf)
        if(n<0) break
        require(out.size()+n<=max)
        out.write(buf,0,n)
    }
    out.toByteArray()
}

internal object Backup {
    private val magic="THIRKS01".toByteArray()
    private val random=SecureRandom()
    private const val MAX=8_000_000
    private val gson=Gson()

    // PBKDF2-HMAC-SHA256, one 256-bit block. SecretKeyFactory for this
    // algorithm is unavailable before Android 26. Always use UTF-8.
    fun derive(password:String,salt:ByteArray,iterations:Int=600_000,
               sdk:Int=android.os.Build.VERSION.SDK_INT):ByteArray {
        require(password.isNotBlank() && iterations>0)
        if(sdk>=26) {
            val chars=password.toCharArray()
            val spec=try { javax.crypto.spec.PBEKeySpec(chars,salt,iterations,256) }
                     finally { chars.fill('\u0000') }
            return try {
                javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally { spec.clearPassword() }
        }
        val mac=Mac.getInstance("HmacSHA256")
        val bytes=password.toByteArray()
        mac.init(SecretKeySpec(bytes,"HmacSHA256"))
        bytes.fill(0)
        val block=mac.doFinal(salt+byteArrayOf(0,0,0,1))
        val result=block.clone()
        repeat(iterations-1) {
            mac.update(block)
            mac.doFinal(block,0)
            for(i in result.indices) result[i]=(result[i].toInt() xor block[i].toInt()).toByte()
        }
        block.fill(0)
        return result
    }
    private fun crypt(mode:Int,password:String,header:ByteArray,data:ByteArray):ByteArray {
        val key=derive(password,header.copyOfRange(8,24))
        try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,header,24,12))
            cipher.updateAAD(header)
            return cipher.doFinal(data)
        } finally { key.fill(0) }
    }
    fun seal(archive:Archive,password:String):ByteArray {
        require(password.length>=12)
        val header=magic+ByteArray(28).also(random::nextBytes)
        val out=ByteArrayOutputStream()
        val data=gson.toJson(archive).toByteArray()
        require(data.size<=MAX)
        try { GZIPOutputStream(out).use { it.write(data) } } finally { data.fill(0) }
        return header+crypt(Cipher.ENCRYPT_MODE,password,header,out.toByteArray())
    }
    fun open(data:ByteArray,password:String):Archive {
        require(data.size in 53..9_000_000 && magic.contentEquals(data.copyOf(8)))
        val plain=crypt(Cipher.DECRYPT_MODE,password,data.copyOf(36),data.copyOfRange(36,data.size))
        try {
            val json=GZIPInputStream(plain.inputStream()).limited(MAX)
            try {
                val archive=gson.fromJson(String(json,Charsets.UTF_8),Archive::class.java)
                require(archive.entries.size in 1..10000)
                return archive
            } finally { json.fill(0) }
        } finally { plain.fill(0) }
    }
}

internal data class Snapshot(val path:String,val rev:String,val size:Long,val date:String)
internal class Inventory(val files:List<Snapshot>,val used:Long,val allocated:Long,val appBytes:Long,val sync:Snapshot?=null) {
    val percent get()=if(allocated>0) (used*100.0/allocated).toInt() else 0
    val warning get()=when {
        allocated<=0 -> "Allowance unavailable · uploads paused"
        used>=allocated -> "Full · uploads paused"
        percent>=95 -> "Automatic uploads paused · manual only"
        percent>=90 -> "Cleanup recommended"
        percent>=80 -> "Storage warning"
        else -> ""
    }
    // Newest first. Reserve the newest copy even before attempting upload.
    fun cleanup(size:Long):List<Snapshot> {
        val remaining=files.toMutableList()
        var bytes=appBytes+size
        val remove=mutableListOf<Snapshot>()
        while(remaining.size>=10 || bytes>50_000_000) {
            check(remaining.size>1)
            val old=remaining.removeAt(remaining.lastIndex)
            bytes-=old.size
            remove.add(old)
        }
        check(allocated-used>=size)
        return remove
    }
}

internal interface BackupStorage {
    fun inventory():Inventory
    fun download(file:Snapshot):ByteArray
    fun upload(bytes:ByteArray):Snapshot
    fun delete(file:Snapshot)
}

internal fun BackupStorage.publish(bytes:ByteArray,password:String) {
    val listing=inventory()
    val old=listing.cleanup(bytes.size.toLong())
    if(old.isNotEmpty()) {
        // Never remove anything unless a retained snapshot and every
        // candidate authenticate with this passphrase.
        Backup.open(download(listing.files.first()),password)
        old.forEach { Backup.open(download(it),password) }
        old.forEach { delete(it) }
    }
    val uploaded=upload(bytes)
    check(download(uploaded).contentEquals(bytes))
}

internal class RollbackFailure:Exception()
internal fun rollbackOnFailure(apply:MutableList<()->Unit>.()->Unit) {
    val undo=mutableListOf<()->Unit>()
    try { undo.apply() } catch(e:Exception) {
        val results=undo.asReversed().map { runCatching(it).isSuccess }
        if(false in results) throw RollbackFailure()
        throw e
    }
}

// Library records and add-on settings may embed temporary credentials in URLs.
// Skip affected values rather than exporting a usable session.
private val sessionParameter=Regex("""(?i)(?:[?&#;"\s]|^)(?:(?:access|refresh|id|auth)[_-]?)?token["\s]*[:=]|(?:[?&#;]|^)(?:authorization|sessionid|pairing_secret|x-amz-signature)=|bearer\s+""")
internal fun sessionBearing(value:String):Boolean {
    var text=value.replace("\\u003d","=",true).replace("\\u0026","&",true)
    repeat(3) {
        if(sessionParameter.containsMatchIn(text)) return true
        if('%' !in text) return false
        text=runCatching { java.net.URLDecoder.decode(text,"UTF-8") }.getOrDefault(text)
    }
    return sessionParameter.containsMatchIn(text)
}


internal fun categorySummary(parts:Set<Part>, counts:Map<Part,Int>, skipped:Map<Part,Int>, reason:String):String =
    parts.sorted().joinToString("\n") { part ->
        val count=counts[part] ?: 0
        val omitted=skipped[part] ?: 0
        part.title+": "+count+" item(s)"+(if(omitted>0) ", "+omitted+" skipped ("+reason+")" else "")
    }

internal object PassphraseCipher {
    fun seal(key:javax.crypto.SecretKey,value:String):ByteArray {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        val plain=value.toByteArray()
        return try { cipher.iv+cipher.doFinal(plain) } finally { plain.fill(0) }
    }

    fun open(key:javax.crypto.SecretKey,bytes:ByteArray):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,0,12))
        val plain=cipher.doFinal(bytes,12,bytes.size-12)
        return try { String(plain,Charsets.UTF_8) } finally { plain.fill(0) }
    }
}
