package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URL
import java.net.URLEncoder

object Addons {
    private lateinit var ctx: Context
    fun init(context: Context) { ctx = context.applicationContext }
    fun saved(): List<String> = ctx.getSharedPreferences("addons", 0).getStringSet("urls", emptySet()).orEmpty().sorted()
    fun save(urls: List<String>) { ctx.getSharedPreferences("addons", 0).edit().putStringSet("urls", urls.toSet()).apply() }
    fun get(url: String): JsonObject {
        require(URL(url).protocol == "https") { "HTTPS required" }
        val c = URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000; c.instanceFollowRedirects = false
        return try { require(c.responseCode == 200) { "Add-on request failed" }; c.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject } } finally { c.disconnect() }
    }
    fun manifest(url: String): JsonObject { require(url.endsWith("/manifest.json")) { "Enter a manifest.json URL" }; return get(url) }
    fun resource(url: String, resource: String, type: String, id: String): JsonObject = get(url.removeSuffix("manifest.json") + "$resource/${enc(type)}/${enc(id)}.json")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun str(o: JsonObject, key: String): String = o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    fun rows(o: JsonObject, key: String): List<JsonObject> = o.get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.filter { it.isJsonObject }?.map { it.asJsonObject }.orEmpty()
}
