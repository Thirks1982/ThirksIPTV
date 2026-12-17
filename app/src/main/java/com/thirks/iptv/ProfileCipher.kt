package com.thirks.iptv

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object ProfileCipher {
    fun seal(key:SecretKey,id:String,label:String,bytes:ByteArray):ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray())
        return cipher.iv + cipher.doFinal(label.toByteArray() + byteArrayOf(0) + bytes)
    }

    fun <T> open(key:SecretKey,id:String,encrypted:ByteArray,block:(String,ByteArray)->T):T {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128,encrypted,0,12))
        cipher.updateAAD(id.toByteArray())
        val plain = cipher.doFinal(encrypted,12,encrypted.size-12)
        try {
            val split = plain.indexOf(0.toByte())
            require(split > 0)
            val data = plain.copyOfRange(split+1,plain.size)
            try { return block(String(plain,0,split,Charsets.UTF_8),data) }
            finally { data.fill(0) }
        } finally { plain.fill(0) }
    }
}

internal data class Location(val id: String, val label: String)

// AtomicFile may leave only its legacy backup after an interrupted write.
internal fun listProfiles(directory:java.io.File,readLabel:(String)->String):List<Location> {
    val pattern=Regex("wg-[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    return directory.list().orEmpty().map { it.removeSuffix(".bak") }
        .filter(pattern::matches).distinct().map { name ->
            val id=name.removePrefix("wg-")
            Location(id,runCatching { readLabel(id) }.getOrDefault("Unreadable profile"))
        }.sortedBy { it.label }
}
