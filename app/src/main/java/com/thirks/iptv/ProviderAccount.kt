package com.thirks.iptv

import com.google.gson.Gson
import javax.crypto.SecretKey
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Accessed only under Store's monitor. The portable backup format uses State.xtream. */
@OptIn(ExperimentalEncodingApi::class)
internal class ProviderAccount(
    private var record:String?,
    private val key:(Boolean)->SecretKey,
    private val commit:(String?)->Boolean
) {
    private val gson=Gson()
    private var verified:Xtream?=null
    private val prefix="v1:"
    // Distinguish deliberate removal from a pre-migration installation.
    private val removed="v1:removed"

    private fun decrypt(value:String):Xtream {
        val json=PassphraseCipher.open(key(false),Base64.decode(value.removePrefix(prefix)))
        return requireNotNull(gson.fromJson(json,Xtream::class.java))
    }

    fun load(legacy:Xtream?):Xtream? {
        val value=record ?: return legacy
        return try {
            when {
                value==removed -> null
                value.startsWith(prefix) -> decrypt(value).also { verified=it }
                else -> requireNotNull(gson.fromJson(value,Xtream::class.java))
            }
        } catch(e:Exception) {
            if(!value.startsWith(prefix) && legacy!=null) return legacy
            throw IllegalStateException("Provider record unavailable")
        }
    }

    fun save(login:Xtream?,writeState:()->Unit={}) {
        if(login==null && (record==null || record==removed) || login!=null && login==verified) {
            writeState()
            return
        }
        val next=try {
            if(login==null) removed else {
                val bytes=PassphraseCipher.seal(key(true),gson.toJson(login))
                val encoded=prefix+Base64.encode(bytes)
                check(decrypt(encoded)==login)
                encoded
            }
        } catch(e:Exception) {
            throw IllegalStateException("Could not secure provider account")
        }
        try {
            // SharedPreferences may update its memory even on a failed disk write.
            check(commit(next))
            writeState()
            record=next
            verified=login
        } catch(e:Exception) {
            check(commit(record)) { "Could not restore provider record" }
            throw IllegalStateException("Could not persist provider settings")
        }
    }
}
