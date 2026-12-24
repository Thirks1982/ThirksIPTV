package com.thirks.iptv

import android.content.Context
import android.util.Base64

internal class LocalApiKey(context:Context, store:String, private val alias:String) {
    // Deliberately outside the Dropbox schema. A separate alias isolates key loss.
    private val prefs=context.getSharedPreferences(store,0)
    val saved get()=prefs.contains("sealed")
    val enabled get()=saved && prefs.getBoolean("enabled",false)

    fun save(input:String) {
        val key=input.trim()
        require(key.length in 1..256 && key.all { it.code in 33..126 })
        val device=deviceKey(alias,true)
        val bytes=PassphraseCipher.seal(device,key)
        check(PassphraseCipher.open(device,bytes)==key)
        check(prefs.edit().putString("sealed",Base64.encodeToString(bytes,Base64.NO_WRAP))
            .putBoolean("enabled",false).commit())
    }
    fun read():String {
        check(enabled)
        val bytes=Base64.decode(requireNotNull(prefs.getString("sealed",null)),Base64.NO_WRAP)
        return PassphraseCipher.open(deviceKey(alias,false),bytes)
    }
    fun enable(value:Boolean) { check(prefs.edit().putBoolean("enabled",value && saved).commit()) }
    fun remove() { check(prefs.edit().clear().commit()) }
}
