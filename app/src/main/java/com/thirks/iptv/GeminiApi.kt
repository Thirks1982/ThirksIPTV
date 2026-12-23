package com.thirks.iptv

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground credential check only. No prompt, model invocation or search tools. */
internal object GeminiApi {
    private val testing=AtomicBoolean()
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15,TimeUnit.SECONDS).build()
    }
    private val modelName=Regex("models/gemini-[A-Za-z0-9._-]{1,80}")
    private const val invalid="Unexpected response from Google. Check the connection."
    fun request(enabled:Boolean,key:String):Request? {
        if(!enabled || key.length !in 1..256 || key.any { it.code !in 33..126 }) return null
        return Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100")
            .header("x-goog-api-key",key).header("Accept","application/json").get().build()
    }

    fun summary(status:Int,body:String):String = when(status) {
        200 -> runCatching {
            val root=JsonParser.parseString(body).asJsonObject
            val names=root.getAsJsonArray("models").mapNotNull { model ->
                val name=model.asJsonObject.get("name")?.asString
                name?.takeIf(modelName::matches)?.removePrefix("models/")
            }.distinct()
            val page=if(root.has("nextPageToken")) " on first page" else ""
            if(names.isEmpty()) "Google responded. No Gemini models listed$page."
            else "Connected · ${names.size} Gemini models$page · "+names.take(4).joinToString()
        }.getOrDefault(invalid)
        400,401,403 -> "Access denied. Check the key, its restrictions and Gemini API access."
        429 -> "Google quota or rate limit reached. Try again later."
        in 500..599 -> "Google service unavailable. Try again later."
        else -> invalid
    }

    suspend fun check(enabled:Boolean,key:String):String=withContext(Dispatchers.IO) {
        val request=request(enabled,key) ?: return@withContext "Enable Gemini and save a valid key first."
        if(!testing.compareAndSet(false,true)) return@withContext "Connection test already running."
        try {
            ensureActive()
            client.newCall(request).execute().use { response ->
                val body=if(response.code==200) response.body?.byteStream()?.limited(512*1024)
                    ?.toString(Charsets.UTF_8).orEmpty() else ""
                summary(response.code,body)
            }
        } catch(e:Exception) {
            ensureActive()
            "Connection test failed. Check your network and try again."
        } finally { testing.set(false) }
    }
}
