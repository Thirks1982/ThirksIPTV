package com.thirks.iptv

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

internal const val OPEN_LAUNCHER_DISCOVERY = "com.thirks.iptv.OPEN_LAUNCHER_DISCOVERY"

internal data class LauncherCard(val row: String, val id: String, val title: String, val art: HubTitle)
internal data class LauncherSelection(val service: String, val id: String?)

internal fun launcherCards(visible: List<HubRow>, rows: Map<HubRow, List<HubEntry>>): List<LauncherCard> {
    val newRows = setOf(HubRow.Added, HubRow.Movies, HubRow.Series)
    val chartRows = setOf(HubRow.Films, HubRow.Shows)
    val popular = setOf(HubRow.PopularMovies, HubRow.PopularShows)
    val groups = listOf("new" to newRows, "trending" to chartRows, "popular" to popular,
        "featured" to setOf(HubRow.Featured))
    return groups.flatMap { (kind, allowed) ->
        val sources = visible.filter { it in allowed }.map { rows[it].orEmpty() }
        val result = linkedMapOf<String, LauncherCard>()
        for (index in 0 until (sources.maxOfOrNull { it.size } ?: 0)) {
            for (source in sources) {
                val title = source.getOrNull(index)?.title ?: continue
                if (!title.unknown) result.putIfAbsent(title.key, LauncherCard(kind, title.key, title.name, title))
                if (result.size == 12) break
            }
            if (result.size == 12) break
        }
        result.values
    }
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
internal object SharedArtwork {
    private var cache: coil.disk.DiskCache? = null
    @Synchronized fun disk(context: Context): coil.disk.DiskCache {
        val size = context.getSharedPreferences("storage_limits", 0).getInt("image_mb", 250).coerceIn(100, 1000)
        return cache ?: coil.disk.DiskCache.Builder().directory(java.io.File(context.cacheDir, "image_cache"))
            .maxSizeBytes(size.toLong() * 1024 * 1024).build().also { cache = it }
    }
}

internal object LauncherDiscovery {
    private const val launcher = "dev.thirks.launcher"
    private const val sharingKey = "sharing"
    private const val snapshotKey = "snapshot_v1"
    private fun prefs(context: Context) = context.getSharedPreferences("launcher_discovery", Context.MODE_PRIVATE)
    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.launcher-discovery/v1/cards")
    fun enabled(context: Context): Boolean = prefs(context).getBoolean(sharingKey, false)

    private fun grant(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(launcher, 0)
        context.grantUriPermission(launcher, uri(context), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun restoreGrant(context: Context) {
        if (enabled(context)) grant(context)
    }

    fun share(context: Context, enabled: Boolean): Boolean {
        val prefs = prefs(context)
        if (enabled) {
            if (!grant(context)) return false
            prefs.edit().putBoolean(sharingKey, true).apply()
        } else {
            prefs.edit().clear().apply()
            context.contentResolver.notifyChange(uri(context), null)
            context.revokeUriPermission(uri(context), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return true
    }

    fun publish(context: Context, service: HubService, settings: HubPrefs, cards: List<LauncherCard>) {
        if (!enabled(context)) return
        val snapshot = JSONObject().put("service", service.name).put("region", service.region)
            .put("rows", settings.encode()).put("expires", System.currentTimeMillis() + HUB_INTERVAL)
            .put("cards", JSONArray().apply {
                cards.forEach {
                    put(JSONObject().put("row", it.row).put("id", it.id).put("title", it.title)
                        .put("poster", it.art.poster).put("backdrop", it.art.backdrop)
                        .put("year", it.art.year).put("overview", it.art.overview.take(280)))
                }
            })
        prefs(context).edit().putString(snapshotKey + service.name, snapshot.toString()).apply()
        context.contentResolver.notifyChange(uri(context), null)
    }

    private fun snapshot(context: Context, name: String): JSONObject? {
        if (!enabled(context)) return null
        val theme = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
        if (name !in servicesByName) return null
        val data = prefs(context).getString(snapshotKey + name, null)
            ?: prefs(context).getString(snapshotKey, null) ?: return null
        val value = runCatching { JSONObject(data) }.getOrNull() ?: return null
        if (value.optString("service") != name) return null
        val service = servicesByName.getValue(name)
        val expectedRegion = if (theme.getBoolean("hubUkOnly", false)) "GB" else "WW"
        if (value.optString("region") != expectedRegion || value.optLong("expires") <= System.currentTimeMillis()) return null
        val settings = HubPrefs.decode(theme.getBoolean(service.pref + "Visible", service == netflix),
            theme.getString(service.pref + "Rows", "").orEmpty(), service.rows())
        if (!settings.enabled || settings.encode() != value.optString("rows")) return null
        return value
    }

    fun selection(context: Context, intent: Intent): LauncherSelection? {
        if (intent.action != OPEN_LAUNCHER_DISCOVERY) return null
        val kind = intent.getStringExtra("extra_kind")
        if (kind == "resume" || kind == "sport") {
            val token = intent.getStringExtra("extra_token") ?: return null
            return if (enabled(context) && token.length == 36) LauncherSelection(kind, token) else null
        }
        val data = snapshot(context, intent.getStringExtra("service") ?: return null) ?: return null
        val id = intent.getStringExtra("title_id")
        val service = data.optString("service")
        if (service != intent.getStringExtra("service")) return null
        if (id == null && intent.getBooleanExtra("open_hub", false)) return LauncherSelection(service, null)
        val cards = data.optJSONArray("cards") ?: return null
        return if ((0 until cards.length()).any { cards.optJSONObject(it)?.optString("id") == id }) {
            LauncherSelection(service, id)
        } else null
    }

    fun rows(context: Context): Cursor {
        val result = MatrixCursor(arrayOf("row", "title_id", "title", "service", "expires", "year", "overview", "hub_icon"))
        for (name in servicesByName.keys) {
            val data = snapshot(context, name) ?: continue
            val icon = when (name) {
                "Netflix" -> R.drawable.service_netflix
                "HBO Max" -> R.drawable.service_hbo
                "Disney+" -> R.drawable.service_disney
                "Apple TV" -> R.drawable.service_apple
                "Paramount+" -> R.drawable.service_paramount
                else -> 0
            }
            val cards = data.optJSONArray("cards") ?: continue
            for (index in 0 until cards.length()) {
                val item = cards.optJSONObject(index) ?: continue
                result.addRow(arrayOf(item.optString("row"), item.optString("id"), item.optString("title"),
                    name, data.optLong("expires"), item.optString("year"), item.optString("overview"), icon))
            }
        }
        return result
    }

    // Use the existing URI grant and only resolve artwork from a currently shared title.
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun artwork(context: Context, args: Array<out String>): Cursor {
        val result = MatrixCursor(arrayOf("jpeg"))
        if (args.size != 3 || args[2] !in listOf("poster", "backdrop")) return result
        if (args[0] == "resume" && args[2] == "backdrop") {
            val item = LauncherExtras.resume(context, args[1])?.item ?: return result
            val parent = if (item.seriesId.isBlank()) null else Store.state.channels.firstOrNull {
                it.type == "series" && it.seriesId == item.seriesId
            }
            val backdrop = cachedResumeBackdrop(context, item, parent)
            return cachedImage(context, resumeImageKeys(backdrop, item.logo, parent?.logo.orEmpty()), 480)
        }
        val cards = snapshot(context, args[0])?.optJSONArray("cards") ?: return result
        val item = (0 until cards.length()).map { cards.getJSONObject(it) }
            .firstOrNull { it.optString("id") == args[1] } ?: return result
        val url = item.optString(args[2])
        if (!url.startsWith("https://image.tmdb.org/t/p/")) return result
        val wide = args[2] == "backdrop"
        val keys = if (wide) listOf(url, url.replace("/w780/", "/w1280/")) else listOf(url)
        return cachedImage(context, keys, if (wide) 1280 else 360)
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private fun cachedImage(context: Context, keys: List<String>, maxSide: Int): Cursor {
        val result = MatrixCursor(arrayOf("jpeg"))
        val cache = SharedArtwork.disk(context)
        val entry = keys.firstNotNullOfOrNull { cache.openSnapshot(it) } ?: return result
        val bitmap = entry.use {
            val options = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                android.graphics.BitmapFactory.decodeFile(it.data.toFile().path, this)
                inJustDecodeBounds = false
                inSampleSize = launcherImageSample(outWidth, outHeight, maxSide)
            }
            android.graphics.BitmapFactory.decodeFile(it.data.toFile().path, options)
        } ?: return result
        val bytes = ByteArrayOutputStream()
        if (bitmap.compress(Bitmap.CompressFormat.JPEG, 86, bytes) && bytes.size() < 512 * 1024) {
            result.addRow(arrayOf(bytes.toByteArray()))
        }
        return result
    }
}

class LauncherDiscoveryProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val context = context ?: return null
        if (uri != LauncherDiscovery.uri(context) || callingPackage != "dev.thirks.launcher") return null
        if (selection == "extras_v1") return LauncherExtras.rows(context)
        if (selection == "artwork_v1") return LauncherDiscovery.artwork(context, selectionArgs ?: return null)
        return LauncherDiscovery.rows(context)
    }
    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.thirks.discovery"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}

// BitmapFactory accepts zero as an unset sample size, but it cannot be a divisor.
internal fun launcherImageSample(width: Int, height: Int, maxSide: Int): Int {
    require(maxSide > 0)
    var sample = 1
    val longest = maxOf(width, height)
    while (longest > maxSide.toLong() * sample) sample *= 2
    return sample
}
