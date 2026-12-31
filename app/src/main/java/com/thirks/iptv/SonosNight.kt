package com.thirks.iptv

import android.content.Context
import android.util.Xml
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import java.net.InetAddress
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

internal data class SonosLink(val address: String, val id: String, val name: String, val directLan: Boolean = false)

internal object SonosNight {
    private const val SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    private val lock = Mutex()

    private fun prefs(context: Context) = context.getSharedPreferences("device_sonos", Context.MODE_PRIVATE)

    fun load(context: Context): SonosLink? {
        val prefs = prefs(context)
        val address = prefs.getString("address", null)?.let(::sonosLanAddress) ?: return null
        val id = prefs.getString("id", null)?.takeIf(::validId) ?: return null
        return SonosLink(address, id, prefs.getString("name", "Sonos soundbar").orEmpty().ifBlank { "Sonos soundbar" }, prefs.getBoolean("direct_lan", false))
    }

    fun save(context: Context, link: SonosLink?) {
        val edit = prefs(context).edit()
        if (link == null) edit.clear()
        else edit.putString("address", link.address).putString("id", link.id).putString("name", link.name).putBoolean("direct_lan", link.directLan)
        edit.apply()
    }

    suspend fun link(context: Context, address: String, directLan: Boolean): Result<SonosLink> = request {
        val verified = Connection.open(context, address, directLan).let { connection ->
            val device = connection.describe()
            check(connection.read() != null)
            device
        }
        verified.copy(directLan = directLan)
    }

    suspend fun apply(context: Context, link: SonosLink, enabled: Boolean): Result<Boolean> = request {
        val connection = Connection.open(context, link.address, link.directLan)
        check(connection.describe().id == link.id)
        val current = connection.read() ?: error("Night Sound unavailable")
        if (current == enabled) true
        else {
            connection.soap("SetEQ", "<DesiredValue>${if (enabled) 1 else 0}</DesiredValue>")
            connection.read() == enabled
        }
    }

    fun failure(error: Throwable?) = when (error) {
        is LanBlocked -> "Android VPN lockdown blocks direct LAN."
        is NoLocalRoute -> "No direct Wi-Fi or Ethernet route to this soundbar."
        else -> "Couldn’t verify Night Sound. Check the soundbar and LAN access."
    }

    private suspend fun <T> request(block: () -> T): Result<T> = lock.withLock {
        runInterruptible(Dispatchers.IO) { runCatching(block) }
    }

    private fun validId(id: String) = id.matches(Regex("uuid:RINCON_[0-9A-Fa-f]{12,32}"))

    private class LanBlocked : IOException()
    private class NoLocalRoute : IOException()

    private class Connection private constructor(private val address: String, private val network: Network?) {
        companion object {
            @Suppress("DEPRECATION")
            fun open(context: Context, address: String, directLan: Boolean): Connection {
                require(sonosLanAddress(address) == address)
                if (!directLan) return Connection(address, null)
                if (runCatching { Settings.Secure.getInt(context.contentResolver, "always_on_vpn_lockdown", 0) == 1 }
                        .getOrDefault(false)) throw LanBlocked()
                val manager = context.getSystemService(ConnectivityManager::class.java) ?: throw NoLocalRoute()
                val target = InetAddress.getByAddress(address.split('.').map { it.toInt().toByte() }.toByteArray())
                val network = manager.allNetworks.mapNotNull { candidate ->
                    val capabilities = manager.getNetworkCapabilities(candidate) ?: return@mapNotNull null
                    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                        !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return@mapNotNull null
                    val prefix = manager.getLinkProperties(candidate)?.linkAddresses
                        ?.filter { it.address.address.size == 4 && it.prefixLength > 0 }
                        ?.filter { sameIpv4Subnet(it.address.address, target.address, it.prefixLength) }
                        ?.maxOfOrNull { it.prefixLength } ?: return@mapNotNull null
                    candidate to prefix
                }.sortedByDescending { it.second }
                val best = network.firstOrNull() ?: throw NoLocalRoute()
                if (network.getOrNull(1)?.second == best.second) throw NoLocalRoute()
                return Connection(address, best.first)
            }
        }


        fun describe(): SonosLink {
            val fields = exchange("/xml/device_description.xml")
            val id = fields["UDN"]?.takeIf(::validId) ?: error("Missing Sonos ID")
            check(fields["manufacturer"].orEmpty().startsWith("Sonos", ignoreCase = true))
            return SonosLink(address, id, (fields["roomName"] ?: fields["modelName"] ?: "Sonos soundbar").take(60))
        }

        fun read(): Boolean? = when (soap("GetEQ")["CurrentValue"]) {
            "0" -> false
            "1" -> true
            else -> null
        }

        fun soap(action: String, argument: String = "") =
            exchange("/MediaRenderer/RenderingControl/Control", action,
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:$action xmlns:u="$SERVICE"><InstanceID>0</InstanceID><EQType>NightMode</EQType>$argument</u:$action></s:Body></s:Envelope>""")

        private fun exchange(path: String, action: String? = null, body: String = ""): Map<String, String> {
            require(sonosLanAddress(address) == address)
            val url = URL("http://$address:1400$path")
            val connection = network?.let { SharedHttp.bound(url, it) } ?: HttpExchange(url)
            return connection.use { http ->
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
    val context = androidx.compose.ui.platform.LocalContext.current
    var directLan by remember(current) { mutableStateOf(current?.directLan == true) }
    var input by remember { mutableStateOf(current?.address.orEmpty()) }
    var checking by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(checking) {
        val address = checking ?: return@LaunchedEffect
        val result = SonosNight.link(context, address, directLan)
        val link = result.getOrNull()
        checking = null
        if (link == null) message = SonosNight.failure(result.exceptionOrNull())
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
            DetailCommand({ directLan = !directLan; message = "" }, selected = directLan, enabled = checking == null) {
                Text("Direct LAN for this soundbar only · " + if (directLan) "On" else "Off")
            }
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

internal fun sameIpv4Subnet(local: ByteArray, target: ByteArray, prefix: Int): Boolean {
    if (local.size != 4 || target.size != 4 || prefix !in 1..32) return false
    return (0 until 4).all { index ->
        val bits = (prefix - index * 8).coerceIn(0, 8)
        val mask = (0xff shl (8 - bits)) and 0xff
        ((local[index].toInt() xor target[index].toInt()) and mask) == 0
    }
}
