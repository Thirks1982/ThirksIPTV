package com.thirks.iptv

import android.content.Context
import android.util.Xml
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.URL

internal fun sonosLanAddress(input: String): String? {
    val parts = input.trim().split('.')
    if (parts.size != 4 || parts.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) }) return null
    val octets = parts.map { it.toInt() }
    if (octets.any { it !in 0..255 }) return null
    val (first, second) = octets
    return input.trim().takeIf { first == 10 || first == 172 && second in 16..31 || first == 192 && second == 168 }
}

internal data class SonosLink(val address: String, val id: String, val name: String)

internal object SonosNight {
    private const val SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    private val lock = Mutex()

    private fun prefs(context: Context) = context.getSharedPreferences("device_sonos", Context.MODE_PRIVATE)

    fun load(context: Context): SonosLink? {
        val prefs = prefs(context)
        val address = prefs.getString("address", null)?.let(::sonosLanAddress) ?: return null
        val id = prefs.getString("id", null)?.takeIf(::validId) ?: return null
        return SonosLink(address, id, prefs.getString("name", "Sonos soundbar").orEmpty().ifBlank { "Sonos soundbar" })
    }

    fun save(context: Context, link: SonosLink?) {
        val edit = prefs(context).edit()
        if (link == null) edit.clear()
        else edit.putString("address", link.address).putString("id", link.id).putString("name", link.name)
        edit.apply()
    }

    suspend fun link(address: String): SonosLink? = request {
        val device = describe(address)
        check(read(device.address) != null)
        device
    }

    suspend fun apply(link: SonosLink, enabled: Boolean): Boolean = request {
        check(describe(link.address).id == link.id)
        val current = read(link.address) ?: error("Night Sound unavailable")
        if (current == enabled) true
        else {
            soap(link.address, "SetEQ", "<DesiredValue>${if (enabled) 1 else 0}</DesiredValue>")
            read(link.address) == enabled
        }
    } ?: false

    private suspend fun <T> request(block: () -> T): T? = lock.withLock {
        runInterruptible(Dispatchers.IO) { runCatching(block).getOrNull() }
    }

    private fun validId(id: String) = id.matches(Regex("uuid:RINCON_[0-9A-Fa-f]{12,32}"))

    private fun describe(address: String): SonosLink {
        val fields = exchange(address, "/xml/device_description.xml")
        val id = fields["UDN"]?.takeIf(::validId) ?: error("Missing Sonos ID")
        check(fields["manufacturer"].orEmpty().startsWith("Sonos", ignoreCase = true))
        return SonosLink(address, id, (fields["roomName"] ?: fields["modelName"] ?: "Sonos soundbar").take(60))
    }

    private fun read(address: String): Boolean? = when (soap(address, "GetEQ")["CurrentValue"]) {
        "0" -> false
        "1" -> true
        else -> null
    }

    private fun soap(address: String, action: String, argument: String = "") =
        exchange(address, "/MediaRenderer/RenderingControl/Control", action,
            """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:$action xmlns:u="$SERVICE"><InstanceID>0</InstanceID><EQType>NightMode</EQType>$argument</u:$action></s:Body></s:Envelope>""")

    private fun exchange(address: String, path: String, action: String? = null, body: String = ""): Map<String, String> {
        require(sonosLanAddress(address) == address)
        return HttpExchange(URL("http://$address:1400$path")).use { http ->
            http.redirects = false
            http.connectTimeout = 2_000
            http.readTimeout = 2_000
            if (action != null) {
                http.header("SOAPACTION", "\"$SERVICE#$action\"")
                http.header("Content-Type", "text/xml; charset=utf-8")
                http.post(body.toByteArray(Charsets.UTF_8))
            }
            val bytes = ByteArray(64 * 1024 + 1)
            val size = http.inputStream.use { input ->
                var count = 0
                while (count < bytes.size) {
                    val read = input.read(bytes, count, bytes.size - count)
                    if (read < 0) break
                    count += read
                }
                count
            }
            if (size == bytes.size) throw IOException("Sonos response too large")
            parseSonosFields(bytes.inputStream(0, size))
        }
    }
}

private fun parseSonosFields(input: java.io.InputStream): Map<String, String> {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    parser.setInput(input, "UTF-8")
    val names = setOf("UDN", "manufacturer", "roomName", "modelName", "CurrentValue")
    val fields = mutableMapOf<String, String>()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG && parser.name in names && !fields.containsKey(parser.name)) {
            val name = parser.name
            fields[name] = parser.nextText().trim()
        }
        event = parser.next()
    }
    return fields
}

@Composable
internal fun SonosLinkDialog(current: SonosLink?, onLink: (SonosLink?) -> Unit, close: () -> Unit) {
    var input by remember { mutableStateOf(current?.address.orEmpty()) }
    var checking by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(checking) {
        val address = checking ?: return@LaunchedEffect
        val link = SonosNight.link(address)
        checking = null
        if (link == null) message = "Couldn’t verify Night Sound. Check the address and LAN access."
        else {
            onLink(link)
            close()
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("Sonos Night Sound") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Link a soundbar on your local network. ThirksIPTV applies the Night mode schedule while the app is open, including when playback is idle.")
            current?.let { Text("Linked to " + it.name) }
            OutlinedTextField(input, { input = it; message = "" }, singleLine = true,
                label = { Text("Soundbar IP address") }, enabled = checking == null)
            if (message.isNotBlank()) Text(message)
            if (current != null) DetailCommand({ onLink(null); close() }, enabled = checking == null) { Text("Unlink") }
        }
    }, confirmButton = {
        DetailCommand({
            val address = sonosLanAddress(input)
            if (address == null) message = "Enter a private IPv4 address."
            else checking = address
        }, enabled = checking == null) { Text(if (checking == null) "Verify and link" else "Checking…") }
    }, dismissButton = { DetailCommand(close) { Text("Cancel") } })
}
