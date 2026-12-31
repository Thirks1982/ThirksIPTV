package com.thirks.iptv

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

internal data class LauncherCard(val row: String, val id: String, val title: String)
internal data class LauncherSelection(val service: String, val id: String)

internal fun launcherCards(visible: List<HubRow>, rows: Map<HubRow, List<HubEntry>>): List<LauncherCard> {
    val newRows = setOf(HubRow.Added, HubRow.Movies, HubRow.Series)
    val chartRows = setOf(HubRow.Films, HubRow.Shows)
    return listOf("new" to newRows, "trending" to chartRows).flatMap { (kind, allowed) ->
        visible.asSequence().filter { it in allowed }.flatMap { rows[it].orEmpty().asSequence() }
            .filterNot { it.title.unknown }
            .map { it.title }.distinctBy { it.key }.take(6)
            .map { LauncherCard(kind, it.key, it.name) }.toList()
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
                cards.forEach { put(JSONObject().put("row", it.row).put("id", it.id).put("title", it.title)) }
            })
        prefs(context).edit().putString(snapshotKey, snapshot.toString()).apply()
        context.contentResolver.notifyChange(uri(context), null)
    }

    private fun snapshot(context: Context): JSONObject? {
        if (!enabled(context)) return null
        val theme = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
        val data = prefs(context).getString(snapshotKey, null) ?: return null
        val value = runCatching { JSONObject(data) }.getOrNull() ?: return null
        val service = servicesByName[value.optString("service")] ?: return null
        val expectedRegion = if (theme.getBoolean("hubUkOnly", false)) "GB" else "WW"
        if (value.optString("region") != expectedRegion || value.optLong("expires") <= System.currentTimeMillis()) return null
        val settings = HubPrefs.decode(theme.getBoolean(service.pref + "Visible", service == netflix),
            theme.getString(service.pref + "Rows", "").orEmpty(), service.rows())
        if (!settings.enabled || settings.encode() != value.optString("rows")) return null
        return value
    }

    fun selection(context: Context, intent: Intent): LauncherSelection? {
        if (intent.action != OPEN_LAUNCHER_DISCOVERY) return null
        val data = snapshot(context) ?: return null
        val id = intent.getStringExtra("title_id") ?: return null
        val service = data.optString("service")
        if (service != intent.getStringExtra("service")) return null
        val cards = data.optJSONArray("cards") ?: return null
        return if ((0 until cards.length()).any { cards.optJSONObject(it)?.optString("id") == id }) {
            LauncherSelection(service, id)
        } else null
    }

    fun rows(context: Context): Cursor {
        val result = MatrixCursor(arrayOf("row", "title_id", "title", "service", "expires"))
        val data = snapshot(context) ?: return result
        val cards = data.optJSONArray("cards") ?: return result
        for (index in 0 until cards.length()) {
            val item = cards.optJSONObject(index) ?: continue
            result.addRow(arrayOf(item.optString("row"), item.optString("id"), item.optString("title"),
                data.optString("service"), data.optLong("expires")))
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
        return LauncherDiscovery.rows(context)
    }
    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.thirks.discovery"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
