package com.thirks.iptv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.MimeTypes
import java.io.File
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal data class CaptionLink(val provider: String, val language: String, val url: String)
internal data class LocalCaption(val file: File, val mime: String, val language: String)
internal const val AUTO_TEXT = "*"
internal const val EXTERNAL_CAPTION_ID = "thirks-external-caption"

internal val audioFormatsForPreference = listOf(
    "" to "Automatic", "audio/mp4a-latm" to "AAC", "audio/ac3" to "Dolby Digital",
    "audio/eac3" to "Dolby Digital Plus", "audio/eac3-joc" to "Dolby Atmos (DD+)",
    "audio/opus" to "Opus", "audio/flac" to "FLAC", "audio/raw" to "PCM"
)

internal fun captionMime(body: String): String? {
    val text = body.removePrefix("\uFEFF").trimStart()
    if (text.startsWith("WEBVTT") && text.getOrNull(6)?.isWhitespace() == true) return MimeTypes.TEXT_VTT
    return if (Regex("""^\d+\r?\n\d{2,}:\d{2}:\d{2},\d{3}\s+-->\s+\d{2,}:\d{2}:\d{2},\d{3}""").containsMatchIn(text))
        MimeTypes.APPLICATION_SUBRIP else null
}

internal fun safeCaptionUrl(raw: String): Boolean = runCatching {
    val uri = URI(raw)
    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null
}.getOrDefault(false)

internal fun captionRequest(url: String, max: Int): String {
    require(safeCaptionUrl(url))
    return HttpExchange(URL(url)).use { request ->
        request.redirects = false
        request.connectTimeout = 5_000
        request.readTimeout = 5_000
        val bytes = ByteArray(max + 1)
        request.inputStream.use { input ->
            var size = 0
            while (size < bytes.size) {
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            require(size in 1..max)
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, 0, size)).toString()
        }
    }
}

internal suspend fun downloadCaption(cacheDir: File, link: CaptionLink): LocalCaption? =
    runInterruptible(Dispatchers.IO) {
        runCatching {
            val body = captionRequest(link.url, 512 * 1024)
            val mime = captionMime(body) ?: return@runCatching null
            val file = File.createTempFile("thirks-caption-", if (mime == MimeTypes.TEXT_VTT) ".vtt" else ".srt", cacheDir)
            try {
                file.writeText(body)
                LocalCaption(file, mime, link.language)
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }.getOrNull()
    }

@Composable internal fun ExternalCaptionPicker(
    id: String, type: String, close: () -> Unit, select: (CaptionLink) -> Unit
) {
    val links by produceState<List<CaptionLink>?>(null, id, type) {
        value = runInterruptible(Dispatchers.IO) { Stremio.captionLinks(type, id) }
    }
    AlertDialog(onDismissRequest = close, title = { Text("External subtitles") }, text = {
        LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text("Choose a subtitle for this cut. Loading it reconnects the stream at your current position.") }
            val rows = links
            if (rows == null) item { Text("Checking configured Add ons…") }
            else if (rows.isEmpty()) item { Text("No compatible subtitles from configured Add ons.") }
            else items(rows.distinctBy { it.url }) { row ->
                DetailCommand({ select(row) }) { Text(row.language.ifBlank { "Unknown language" } + " · " + row.provider) }
            }
        }
    }, confirmButton = { DetailCommand(close) { Text("Close") } })
}
