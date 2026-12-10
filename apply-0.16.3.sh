#!/usr/bin/env bash
# ThirksIPTV v0.16.3: "Where to watch" probe in Settings. Self-contained.
# Run from anywhere inside the repo AFTER `git pull`. Applies to main, commits and pushes (the push starts the build and release).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git diff --quiet && git diff --cached --quiet || { echo "STOP: uncommitted changes to tracked files"; exit 1; }
git switch main && git pull --ff-only
cat > /tmp/new_WhereToWatch.kt <<'KOTLIN_EOF'
package com.thirks.iptv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * v0.16.3 experimental "where to watch" probe. Uses the person's own TMDB key (availability data is JustWatch's, via TMDB)
 * and, optionally, their own Watchmode key for service links. Keys are never logged, stored or put in reports.
 */
object WhereToWatch {
    class ApiResult<T>(val data: T?, val error: String?)
    data class TitleHit(val id: Int, val media: String, val label: String)
    data class Availability(val region: String, val subscription: List<String>, val free: List<String>, val rent: List<String>, val buy: List<String>, val tmdbLink: String?)
    data class WmSource(val name: String, val type: String, val webUrl: String?, val androidUrl: String?, val tvUrl: String?)
    class MyService(val label: String, val matches: (String) -> Boolean)

    val services = listOf(
        MyService("Netflix") { it.contains("netflix", ignoreCase = true) },
        MyService("Prime Video") { it.contains("prime video", ignoreCase = true) || it.contains("amazon prime", ignoreCase = true) },
        MyService("NOW") { it.equals("Now TV", ignoreCase = true) || it.equals("NOW", ignoreCase = true) }
    )

    fun isMine(providerName: String, selected: List<String>): Boolean = services.any { it.label in selected && it.matches(providerName) }

    private fun <T> fail(message: String): ApiResult<T> = ApiResult(null, message)

    private fun httpGet(url: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/json")
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to body
        } finally { c.disconnect() }
    }

    /** Never put the URL in an error message: it contains the key. */
    private fun networkError(e: Exception): String = "Network or data error (${e.javaClass.simpleName})"

    suspend fun search(key: String, query: String): ApiResult<List<TitleHit>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("https://api.themoviedb.org/3/search/multi?api_key=${Uri.encode(key.trim())}&language=en-GB&include_adult=false&query=${Uri.encode(query.trim())}")
            if (code == 401) fail<List<TitleHit>>("TMDB rejected the key (HTTP 401). Check it above.")
            else if (code !in 200..299) fail<List<TitleHit>>("TMDB error (HTTP $code)")
            else {
                val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
                val hits = ArrayList<TitleHit>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val media = o.optString("media_type")
                    if (media != "movie" && media != "tv") continue
                    val name = o.optString(if (media == "movie") "title" else "name")
                    val date = o.optString(if (media == "movie") "release_date" else "first_air_date")
                    val year = if (date.length >= 4) date.substring(0, 4) else "?"
                    hits.add(TitleHit(o.getInt("id"), media, "$name ($year) · ${if (media == "movie") "movie" else "series"}"))
                    if (hits.size == 6) break
                }
                ApiResult<List<TitleHit>>(hits, null)
            }
        } catch (e: Exception) { fail<List<TitleHit>>(networkError(e)) }
    }

    suspend fun availability(key: String, hit: TitleHit, region: String): ApiResult<Availability> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("https://api.themoviedb.org/3/${hit.media}/${hit.id}/watch/providers?api_key=${Uri.encode(key.trim())}")
            if (code == 401) fail<Availability>("TMDB rejected the key (HTTP 401). Check it above.")
            else if (code !in 200..299) fail<Availability>("TMDB error (HTTP $code)")
            else {
                val res = JSONObject(body).optJSONObject("results")?.optJSONObject(region)
                fun names(k: String): List<String> {
                    val a = res?.optJSONArray(k) ?: return emptyList()
                    return (0 until a.length()).map { a.getJSONObject(it).optString("provider_name") }
                }
                val link = res?.optString("link").orEmpty()
                ApiResult<Availability>(Availability(region, names("flatrate"), names("ads") + names("free"), names("rent"), names("buy"), link.takeIf { it.startsWith("http") }), null)
            }
        } catch (e: Exception) { fail<Availability>(networkError(e)) }
    }

    private fun linkOrNull(o: JSONObject, field: String): String? = o.optString(field).takeIf { it.contains("://") }

    suspend fun watchmode(key: String, hit: TitleHit, region: String): ApiResult<List<WmSource>> = withContext(Dispatchers.IO) {
        try {
            val k = Uri.encode(key.trim())
            val field = if (hit.media == "movie") "tmdb_movie_id" else "tmdb_tv_id"
            val (c1, b1) = httpGet("https://api.watchmode.com/v1/search/?apiKey=$k&search_field=$field&search_value=${hit.id}")
            if (c1 == 401 || c1 == 403) fail<List<WmSource>>("Watchmode rejected the key (HTTP $c1)")
            else if (c1 == 429) fail<List<WmSource>>("Watchmode limit reached (HTTP 429)")
            else if (c1 !in 200..299) fail<List<WmSource>>("Watchmode error (HTTP $c1)")
            else {
                val first = JSONObject(b1).optJSONArray("title_results")?.optJSONObject(0)
                if (first == null) ApiResult<List<WmSource>>(emptyList(), null)
                else {
                    val (c2, b2) = httpGet("https://api.watchmode.com/v1/title/${first.getLong("id")}/sources/?apiKey=$k&regions=${Uri.encode(region)}")
                    if (c2 == 429) fail<List<WmSource>>("Watchmode limit reached (HTTP 429)")
                    else if (c2 !in 200..299) fail<List<WmSource>>("Watchmode error (HTTP $c2)")
                    else {
                        val arr = JSONArray(b2)
                        val out = ArrayList<WmSource>()
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            out.add(WmSource(o.optString("name"), o.optString("type"), linkOrNull(o, "web_url"), linkOrNull(o, "android_url"), linkOrNull(o, "android_tv_url")))
                        }
                        ApiResult<List<WmSource>>(out.distinctBy { Triple(it.name, it.type, it.webUrl) }, null)
                    }
                }
            }
        } catch (e: Exception) { fail<List<WmSource>>(networkError(e)) }
    }
}

/** One attempt to open a link. `seen` is filled in by the person when they come back to the app. */
class WtwAttempt(val text: String, val sent: Boolean) {
    var seen by mutableStateOf("")
    fun line(): String = if (seen.isEmpty()) text else "$text  → saw: $seen"
}

private val wtwAccent = Color(0xFF38BDF8)
private val wtwMuted = Color(0xFF9FB4CA)

private fun names(list: List<String>, mine: List<String>): String =
    if (list.isEmpty()) "none" else list.joinToString(", ") { if (WhereToWatch.isMine(it, mine)) "★ $it" else it }

@Composable
fun WhereToWatchSection(tmdbKey: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var region by remember { mutableStateOf(Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)) }
    val mine = remember { mutableStateListOf("Netflix", "Prime Video", "NOW") }
    var status by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<WhereToWatch.TitleHit>>(emptyList()) }
    var chosen by remember { mutableStateOf<WhereToWatch.TitleHit?>(null) }
    var avail by remember { mutableStateOf<WhereToWatch.Availability?>(null) }
    var wmKey by remember { mutableStateOf("") }
    var sources by remember { mutableStateOf<List<WhereToWatch.WmSource>>(emptyList()) }
    var wmDone by remember { mutableStateOf(false) }
    val attempts = remember { mutableStateListOf<WtwAttempt>() }
    fun open(label: String, url: String) {
        val result = LinkTester.open(ctx, url, "", "", false)
        attempts.add(WtwAttempt("${LinkTester.stamp()}  $label: $result", result.startsWith("Sent")))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Where to watch (experimental)", color = wtwAccent)
        Text("Finds where a title streams using your TMDB key above. Availability data is from JustWatch, via TMDB. ★ marks the services you tick.", color = wtwMuted)
        ProviderField(query, { query = it }, "Movie or series title")
        ProviderField(region, { region = it.uppercase(Locale.ROOT).take(2) }, "Country code (for example GB)")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WhereToWatch.services.forEach { s ->
                val on = s.label in mine
                TextButton(onClick = { if (on) mine.remove(s.label) else mine.add(s.label) }) { Text(if (on) "✓ ${s.label}" else s.label) }
            }
        }
        Button(enabled = query.isNotBlank(), onClick = {
            if (tmdbKey.isBlank()) { status = "Enter your TMDB key above first." }
            else scope.launch {
                status = "Searching…"; hits = emptyList(); chosen = null; avail = null; sources = emptyList(); wmDone = false
                val r = WhereToWatch.search(tmdbKey, query)
                hits = r.data ?: emptyList()
                status = r.error ?: if (hits.isEmpty()) "No results." else "Pick a title:"
            }
        }) { Text("Search") }
        if (status.isNotEmpty()) Text(status, color = wtwMuted)
        hits.forEach { h ->
            Button(onClick = {
                chosen = h; avail = null; sources = emptyList(); wmDone = false
                scope.launch {
                    status = "Checking $region…"
                    val r = WhereToWatch.availability(tmdbKey, h, region)
                    avail = r.data
                    status = r.error ?: ""
                }
            }) { Text(h.label) }
        }
        avail?.let { a ->
            val none = a.subscription.isEmpty() && a.free.isEmpty() && a.rent.isEmpty() && a.buy.isEmpty()
            if (none) Text("No availability data for ${a.region}.", color = wtwMuted)
            else Text("Subscription: ${names(a.subscription, mine)}\nFree or with ads: ${names(a.free, mine)}\nRent: ${names(a.rent, mine)}\nBuy: ${names(a.buy, mine)}", color = wtwMuted)
            a.tmdbLink?.let { link -> Button(onClick = { open("TMDB / JustWatch page", link) }) { Text("Open TMDB / JustWatch page") } }
        }
        if (chosen != null) {
            ProviderField(wmKey, { wmKey = it }, "Watchmode API key (optional, not saved)", password = true)
            Button(enabled = wmKey.isNotBlank(), onClick = {
                val h = chosen
                if (h != null) scope.launch {
                    status = "Asking Watchmode…"
                    val r = WhereToWatch.watchmode(wmKey, h, region)
                    sources = r.data ?: emptyList(); wmDone = r.error == null
                    status = r.error ?: ""
                }
            }) { Text("Look up links on Watchmode") }
        }
        if (wmDone && sources.isEmpty()) Text("Watchmode has no sources for this title in $region.", color = wtwMuted)
        sources.sortedByDescending { WhereToWatch.isMine(it.name, mine) }.take(12).forEach { s ->
            val star = if (WhereToWatch.isMine(s.name, mine)) "★ " else ""
            Text("$star${s.name} · ${s.type} · web ${if (s.webUrl != null) "✓" else "✗"} · app ${if (s.androidUrl != null) "✓" else "✗"} · TV ${if (s.tvUrl != null) "✓" else "✗"}", color = wtwMuted)
            s.webUrl?.let { u -> Button(onClick = { open("${s.name} web link", u) }) { Text("Open ${s.name} (web link)") } }
            s.androidUrl?.let { u -> Button(onClick = { open("${s.name} app link", u) }) { Text("Open ${s.name} (app link)") } }
        }
        attempts.forEach { a ->
            Column(Modifier.fillMaxWidth()) {
                Text(a.line(), color = wtwMuted)
                if (a.sent && a.seen.isEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Title page", "Search results", "App home only", "Nothing happened").forEach { seen ->
                            TextButton(onClick = { a.seen = seen }) { Text(seen) }
                        }
                    }
                }
            }
        }
        if (chosen != null) {
            TextButton(onClick = {
                val a = avail
                val report = StringBuilder("ThirksIPTV where-to-watch probe\n")
                report.append("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
                report.append("Title: ${chosen?.label}   Region: $region   My services: ${mine.joinToString(", ")}\n")
                if (a != null) report.append("TMDB: subscription ${names(a.subscription, mine)}; free ${names(a.free, mine)}; rent ${names(a.rent, mine)}; buy ${names(a.buy, mine)}\n")
                if (wmDone) {
                    report.append("Watchmode: ${sources.size} sources\n")
                    sources.forEach { report.append("  ${it.name} · ${it.type} · web ${it.webUrl ?: "none"} · app ${if (it.androidUrl != null) "yes" else "no"} · TV ${if (it.tvUrl != null) "yes" else "no"}\n") }
                }
                attempts.forEach { report.append(it.line()).append("\n") }
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Where to watch results", report.toString()))
            }) { Text("Copy results") }
        }
    }
}
KOTLIN_EOF
cat > /tmp/apply_v0163.py <<'PY_EOF'
"""Run from the repository root. v0.16.3: 'Where to watch' probe in Settings. All-or-nothing."""
import pathlib, re, sys
base = pathlib.Path('app/src/main/java/com/thirks/iptv')
main = base / 'MainActivity.kt'; wtw = base / 'WhereToWatch.kt'; gradle = pathlib.Path('app/build.gradle.kts')
new_wtw = pathlib.Path('/tmp/new_WhereToWatch.kt').read_text()
for f in (main, gradle):
    if not f.exists(): sys.exit(f'STOP: {f} not found. Nothing changed.')
s = main.read_text()
if 'WhereToWatchSection(' in s: sys.exit('v0.16.3 is already applied. Nothing changed.')
old = 'LinkTesterSection()'
if s.count(old) != 1:
    sys.exit(f'STOP: link tester call matched {s.count(old)} times (expected 1). Is v0.16.1 or later on main? Nothing changed.')
if 'object LinkTester' not in (base / 'LinkTester.kt').read_text():
    sys.exit('STOP: LinkTester.kt is missing. Nothing changed.')
s = s.replace(old, 'WhereToWatchSection(tmdb)\n                            ' + old, 1)
g = gradle.read_text()
c = re.search(r'versionCode = (\d+)', g); n = re.search(r'versionName = "(\d+)\.(\d+)\.(\d+)"', g)
if not (c and n): sys.exit('STOP: could not read the version in build.gradle.kts. Nothing changed.')
new_name = f'{n.group(1)}.{n.group(2)}.{int(n.group(3)) + 1}'; new_code = int(c.group(1)) + 1
g = g.replace(c.group(0), f'versionCode = {new_code}', 1).replace(n.group(0), f'versionName = "{new_name}"', 1)
main.write_text(s); wtw.write_text(new_wtw); gradle.write_text(g)
print('MainActivity.kt: Where to watch added to Settings; WhereToWatch.kt created')
print(f'build.gradle.kts: version now {new_name} (code {new_code})')
PY_EOF
if ! python3 /tmp/apply_v0163.py; then
  echo "Patch refused. Nothing was committed."; git checkout -q -- .; exit 1
fi
git add app
git diff --cached --stat
git commit -m "v0.16.3: where-to-watch probe in Settings (TMDB availability, optional Watchmode links)"
git push origin main
echo "Pushed. Watch the Actions page for the new run on main."
