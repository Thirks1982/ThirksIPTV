package com.thirks.iptv

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v0.16.1 experimental link tester. Opens other apps from a title or a link so we can learn what each app really accepts.
 * "Sent" only means Android accepted the link; the person records what they actually saw.
 */
object LinkTester {
    data class Preset(val label: String, val template: String, val tvFlags: Boolean = false, val appOnly: Boolean = false)

    val presets = listOf(
        Preset("Netflix: search (web link)", "https://www.netflix.com/search?q={title}"),
        Preset("Netflix: search (nflx link)", "nflx://www.netflix.com/search?q={title}"),
        Preset("Netflix: title page by ID", "https://www.netflix.com/title/{id}"),
        Preset("Netflix: title page by ID (TV launch flags)", "https://www.netflix.com/title/{id}", tvFlags = true),
        Preset("Netflix: open the app only", "", appOnly = true)
    )

    fun stamp(): String = SimpleDateFormat("HH:mm:ss", Locale.UK).format(Date())

    fun run(ctx: Context, p: Preset, title: String, id: String): String {
        if (p.appOnly) return openNetflix(ctx)
        if ("{id}" in p.template && id.isBlank()) return "Enter a title ID first"
        if ("{title}" in p.template && title.isBlank()) return "Enter a title first"
        return open(ctx, p.template, title, id, p.tvFlags)
    }

    /** Fills {title} and {id} (URL-encoded) into the template and fires it as a VIEW intent. */
    fun open(ctx: Context, template: String, title: String, id: String, tvFlags: Boolean): String {
        val link = template.trim().replace("{title}", Uri.encode(title.trim())).replace("{id}", Uri.encode(id.trim()))
        val uri = Uri.parse(link)
        if (uri.scheme.isNullOrBlank()) return "Link needs a scheme such as https://"
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tvFlags) { intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK); intent.putExtra("source", "30") }
        return send(ctx, intent)
    }

    private fun openNetflix(ctx: Context): String {
        val targets = listOf("com.netflix.ninja" to Intent.CATEGORY_LEANBACK_LAUNCHER, "com.netflix.mediaclient" to Intent.CATEGORY_LAUNCHER)
        for ((pkg, category) in targets) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val result = send(ctx, intent)
            if (result == "Sent") return "Sent (package $pkg)"
        }
        return "Netflix app not found"
    }

    private fun send(ctx: Context, intent: Intent): String = try {
        ctx.startActivity(intent); "Sent"
    } catch (e: ActivityNotFoundException) {
        "No app handles this link"
    } catch (e: Exception) {
        CrashDiagnostics.record("Link tester", e); "Failed (${e.javaClass.simpleName})"
    }

    fun report(title: String, id: String, log: List<String>): String =
        "ThirksIPTV link tester\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nTitle: $title   ID: $id\n" + log.joinToString("\n")
}

private val testerAccent = Color(0xFF38BDF8)
private val testerMuted = Color(0xFF9FB4CA)

@Composable
fun LinkTesterSection() {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf("Breaking Bad") }
    var netflixId by remember { mutableStateOf("70143836") }
    var custom by remember { mutableStateOf("") }
    var awaiting by remember { mutableStateOf(false) }
    val log = remember { mutableStateListOf<String>() }
    fun record(label: String, result: String) { log.add("${LinkTester.stamp()}  $label: $result"); awaiting = result.startsWith("Sent") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Link tester (experimental)", color = testerAccent)
        Text("Tries opening another app from a title. \"Sent\" only means Android accepted the link. When you come back, tap what you saw. The Breaking Bad ID is from memory and may need correcting.", color = testerMuted)
        ProviderField(title, { title = it }, "Title to search")
        ProviderField(netflixId, { netflixId = it }, "Netflix title ID (optional)")
        LinkTester.presets.forEach { p -> Button(onClick = { record(p.label, LinkTester.run(ctx, p, title, netflixId)) }) { Text(p.label) } }
        ProviderField(custom, { custom = it }, "Custom link ({title} and {id} are filled in)", uri = true)
        Button(enabled = custom.isNotBlank(), onClick = { record("Custom link", LinkTester.open(ctx, custom, title, netflixId, false)) }) { Text("Open custom link") }
        if (awaiting && log.isNotEmpty()) {
            Text("What did you see?", color = testerAccent)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Title page", "Search results", "App home only", "Nothing happened").forEach { seen ->
                    TextButton(onClick = { log[log.lastIndex] = log.last() + "  -> saw: $seen"; awaiting = false }) { Text(seen) }
                }
            }
        }
        if (log.isNotEmpty()) {
            Text(log.joinToString("\n"), color = testerMuted)
            TextButton(onClick = {
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Link tester results", LinkTester.report(title, netflixId, log)))
            }) { Text("Copy results") }
        }
    }
}
