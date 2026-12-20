package com.thirks.iptv

import android.content.Context
import android.util.AtomicFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.net.URL

/** Device-local credentials, bounded response cache and persistent request budget. */
internal class PersonalSportsApi(
    private val provider:String, private val namespace:String, private val base:String,
    private val payload:String, private val allowance:Int=100, private val monthly:Boolean=false, private val perMinute:Int=60
) {
    private val alias = "thirks.sports.$namespace.v1"
    private fun keyFile(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir,alias))
    private fun key(ctx: Context) = runCatching {
        PassphraseCipher.open(deviceKey(alias,false),keyFile(ctx).readFully())
    }.getOrNull()
    fun configured(ctx: Context) = keyFile(ctx).baseFile.exists()

    fun saveKey(ctx: Context, value: String) {
        val file = keyFile(ctx)
        if (value.isBlank()) { file.delete(); return }
        require(value.length<=512 && value.none { it.isWhitespace() || it.isISOControl() })
        val encrypted = PassphraseCipher.seal(deviceKey(alias,true),value)
        val output = file.startWrite()
        try { output.write(encrypted); file.finishWrite(output) }
        catch (e: Exception) { file.failWrite(output); throw e }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("${namespace}_usage",Context.MODE_PRIVATE)
    private fun period(now: Long): Long {
        if (!monthly) return now/SPORTS_DAY
        val date = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC)
        return date.year*12L+date.monthValue
    }

    private fun used(ctx: Context, day: Long): Int =
        prefs(ctx).let { if (it.getLong("period",-1)==day) it.getInt("used",0) else 0 }

    fun allowanceText(ctx: Context): String {
        val count = used(ctx,period(System.currentTimeMillis()))
        return "$provider · $count of $allowance local ${if (monthly) "monthly" else "daily"} requests" + when {
            count>=95 -> " · 95% stop"
            count>=80 -> " · 80% warning"
            else -> ""
        }
    }

    @Synchronized fun fetch(ctx: Context, path: String, ttl: Long, cacheOnly: Boolean = false): JsonObject? {
        val token = key(ctx) ?: return null
        val account = java.security.MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
        val identity = java.util.UUID.nameUUIDFromBytes(account + path.toByteArray())
        val file = File(ctx.cacheDir,"${namespace}_$identity.json")
        val saved = runCatching { file.reader().use { JsonParser.parseReader(it).asJsonObject } }.getOrNull()
        if (cacheOnly) return saved
        val now = System.currentTimeMillis()
        if (saved!=null && freshSports(now,file.lastModified(),ttl)) return saved
        val day = period(now)
        val count = used(ctx,day)
        if (count>=95 || !SportsRequests.ready(provider) || !SportsRequests.withinQuota(provider) ||
            prefs(ctx).getLong("paused_until",0)>now) return saved
        val ledger = prefs(ctx)
        val minute = now/60_000L
        val minuteCount = if (ledger.getLong("minute",-1)==minute) ledger.getInt("minute_used",0) else 0
        if (minuteCount>=perMinute) return saved
        if (!ledger.edit().putLong("period",day).putInt("used",count+1)
                .putLong("minute",minute).putInt("minute_used",minuteCount+1).commit()) return saved
        return runCatching {
            val c = MetadataRoutes.open(URL("$base/$path"))
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 6000
                c.readTimeout = 8000
                c.setRequestProperty("Authorization","Bearer $token")
                val status = SportsRequests.code(provider,c)
                if (status==429) {
                    val seconds = c.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1,86400) ?: 900L
                    prefs(ctx).edit().putLong("paused_until",now+seconds*1000).apply()
                }
                val remaining = c.getHeaderField("X-RateLimit-Remaining")?.toIntOrNull()
                val total = c.getHeaderField("X-RateLimit-Limit")?.toIntOrNull()
                if (monthly && remaining!=null && total!=null && total>0 && remaining in 0..total) {
                    val equivalentUsed = ((total-remaining)*allowance.toLong()/total).toInt()
                    ledger.edit().putInt("used",maxOf(count+1,equivalentUsed)).apply()
                }
                if (status !in 200..299) return@runCatching null
                val bytes = c.inputStream.use { stream ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    while (true) {
                        val size = stream.read(chunk)
                        if (size<0) break
                        check(buffer.size()+size <= 2*1024*1024)
                        buffer.write(chunk,0,size)
                    }
                    buffer.toByteArray()
                }
                val root = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
                if (provider==SOCCER) {
                    root.child("meta").field("requests_left").toIntOrNull()?.takeIf { it in 0..allowance }?.let {
                        ledger.edit().putInt("used",maxOf(count+1,allowance-it)).apply()
                    }
                }
                if (!root.has(payload) || root.get(payload).isJsonNull || root.has("error") || root.has("errors")) return@runCatching null
                runCatching {
                    writeSportsCache(file,root.toString(),2*1024*1024)
                    trimSportsCache(ctx.cacheDir,"${namespace}_",48)
                }
                root
            } finally { c.disconnect() }
        }.getOrNull() ?: saved
    }

}
