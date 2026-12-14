package com.thirks.iptv

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.net.VpnService
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private data class Location(val id: String, val label: String)

private object Profiles {
    private const val alias = "thirks.wg.v1"
    private const val limit = 65536

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        require(create)
        val spec = KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private fun file(ctx: Context, id: String): AtomicFile {
        require(UUID.fromString(id).toString() == id)
        return AtomicFile(File(ctx.noBackupFilesDir, "wg-$id"))
    }

    private fun validate(data: ByteArray): Config {
        val config = Config.parse(data.inputStream())
        val peer = config.peers.single()
        val iface = config.getInterface()
        require(peer.endpoint.isPresent && iface.addresses.isNotEmpty() && iface.dnsServers.isNotEmpty())
        require(iface.includedApplications.isEmpty() && iface.excludedApplications.isEmpty())
        require(peer.allowedIps.any { it.mask == 0 && it.address.address.size == 4 })
        // A missing address family is blocked by Android for a single default-route peer.
        val ipv6 = iface.addresses.any { it.address.address.size == 16 } ||
            iface.dnsServers.any { it.address.size == 16 } ||
            peer.allowedIps.any { it.address.address.size == 16 }
        require(!ipv6 || peer.allowedIps.any { it.address.address.size == 16 && it.mask == 0 })
        return config
    }

    fun save(ctx: Context, uri: Uri, label: String): Location {
        require(uri.scheme == "content" && label.isNotBlank())
        val bytes = requireNotNull(ctx.contentResolver.openInputStream(uri)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= limit)
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        try {
            validate(bytes)
            val item = Location(UUID.randomUUID().toString(), label.trim())
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            cipher.updateAAD(item.id.toByteArray())
            val encrypted = cipher.iv + cipher.doFinal(item.label.toByteArray() + byteArrayOf(0) + bytes)
            val target = file(ctx, item.id)
            val output = target.startWrite()
            try {
                output.write(encrypted)
                target.finishWrite(output)
            } catch (e: Exception) {
                target.failWrite(output)
                throw e
            }
            return item
        } finally { bytes.fill(0) }
    }

    private fun <T> read(ctx: Context, id: String, block: (String,ByteArray) -> T): T {
        val encrypted = file(ctx,id).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128,encrypted,0,12))
        cipher.updateAAD(id.toByteArray())
        val plain = cipher.doFinal(encrypted,12,encrypted.size-12)
        try {
            val split = plain.indexOf(0.toByte())
            require(split > 0)
            val data = plain.copyOfRange(split+1,plain.size)
            try { return block(String(plain,0,split,Charsets.UTF_8),data) }
            finally { data.fill(0) }
        } finally { plain.fill(0) }
    }

    fun load(ctx: Context,id: String) = read(ctx,id) { _, data -> validate(data) }
    fun delete(ctx: Context,id: String) = file(ctx,id).delete()
    fun list(ctx: Context) = ctx.noBackupFilesDir.list().orEmpty()
        .filter { it.matches(Regex("wg-[a-f0-9-]{36}")) }.map { name ->
            val id = name.removePrefix("wg-")
            Location(id,runCatching { read(ctx,id) { label,_ -> label } }.getOrDefault("Unreadable profile"))
        }.sortedBy { it.label }
}

// One process-wide backend. Leaving Settings must not tear down the tunnel.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private object VpnSession : Tunnel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private var backend: GoBackend? = null
    var active by mutableStateOf<Location?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("Disconnected")
        private set
    override fun getName() = "ThirksIPTV"
    override fun onStateChange(newState: Tunnel.State) {
        if (newState == Tunnel.State.DOWN) scope.launch {
            active = null
            status = "Disconnected"
        }
    }

    fun change(context: Context, target: Location?) {
        if (busy || (target != null && active != null)) return
        val app = context.applicationContext
        busy = true
        status = if (target == null) "Disconnecting…" else "Connecting…"
        scope.launch {
            try {
                withContext(serial) {
                    val engine = backend ?: GoBackend(app).also { backend = it }
                    if (target == null) {
                        engine.setState(this@VpnSession,Tunnel.State.DOWN,null)
                    } else {
                        val config = Profiles.load(app,target.id)
                        check(VpnService.prepare(app) == null)
                        engine.setState(this@VpnSession,Tunnel.State.UP,config)
                    }
                }
                active = target
                status = if (target == null) "Disconnected" else "Tunnel up · waiting for handshake"
            } catch (_: Exception) {
                status = if (target == null) "Disconnect failed · retry" else "Connection failed · check permission, profile and network"
            } catch (_: LinkageError) {
                status = "WireGuard unavailable on this device"
            } finally { busy = false }
        }
    }

    suspend fun refresh() {
        val item = active ?: return
        if (busy) return
        val engine = backend ?: return
        val message = withContext(serial) {
            runCatching {
                val stats = engine.getStatistics(this@VpnSession)
                val last = stats.peers().maxOfOrNull { stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
                when {
                    last <= 0 -> "Tunnel up · waiting for handshake"
                    System.currentTimeMillis()-last !in 0L..180000L -> "Tunnel up · no recent handshake"
                    else -> "Connected · recent WireGuard handshake"
                }
            }.getOrDefault("Tunnel up · handshake unknown")
        }
        if (!busy && active == item) status = message
    }
}

@Composable
internal fun VpnSettings() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val session = VpnSession
    val active = session.active
    var items by remember { mutableStateOf(emptyList<Location>()) }
    var selected by rememberSaveable { mutableStateOf(active?.id) }
    var label by rememberSaveable { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Location?>(null) }
    var confirm by remember { mutableStateOf("") }
    val chosen = items.firstOrNull { it.id == selected }
    LaunchedEffect(Unit) {
        items = withContext(Dispatchers.IO) { Profiles.list(app) }
        if (selected == null) selected = items.firstOrNull()?.id
    }
    LaunchedEffect(active) {
        while (active != null) {
            session.refresh()
            delay(3000)
        }
    }

    fun importFile(uri: Uri?) {
        if (uri == null || editing) return
        editing = true
        scope.launch {
            try {
                val added = withContext(Dispatchers.IO) { Profiles.save(app,uri,label) }
                items = (items + added).sortedBy { it.label }
                selected = added.id
                label = ""
                note = "Saved locally. Keep the original file private."
            } catch (_: Exception) {
                note = "Import failed. Choose a single-server WireGuard .conf with DNS and a default route (64 KiB maximum)."
            } finally { editing = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importFile(it) }
    val fallback = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { importFile(it) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val target = pending
        pending = null
        if (it.resultCode == Activity.RESULT_OK && target != null) session.change(app,target)
        else note = "VPN permission was not granted. Select Connect to retry."
    }

    Text("Windscribe · WireGuard",style=MaterialTheme.typography.titleLarge,color=Color.White)
    Text(session.status,color=Theme.accent,style=MaterialTheme.typography.titleMedium)
    if (active != null) {
        Text(active.label)
        RemoteButton(onClick={ session.change(app,null) }) { Text("Disconnect") }
    }
    Text("Device-wide VPN. Leaving this app does not request disconnection. No automatic reconnect or kill switch. Traffic may use your normal connection if the VPN stops.")
    if (!session.busy && !editing && active == null) {
        if (chosen != null) {
            RemoteButton(onClick={ note=""; confirm="connect" }) { Text("Connect · "+chosen.label) }
        }
        items.forEach { item ->
            key(item.id) {
                SettingsChip(selected=item.id==selected,onClick={ selected=item.id; note="" }) {
                    Text(item.label)
                }
            }
        }
        if (chosen != null) {
            TextButton(onClick={ confirm="remove" }) { Text("Remove selected profile") }
        }
        Text("Import a location",style=MaterialTheme.typography.titleMedium)
        Text("Generate a WireGuard .conf at windscribe.com/getconfig/wireguard. Transfer it privately to this device. Choose a different name for each location.")
        OutlinedTextField(value=label,onValueChange={ label=it.filterNot { c -> c.isISOControl() }.take(40) },
            singleLine=true,label={Text("Location name")},modifier=Modifier.fillMaxWidth())
        RemoteButton(onClick={
            when {
                label.isBlank() -> note="Enter a location name first."
                items.any { it.label.equals(label.trim(),true) } -> note="Choose a unique location name."
                else -> {
                    note=""
                    try { picker.launch(arrayOf("*/*")) }
                    catch (_: Exception) {
                        try { fallback.launch("*/*") }
                        catch (_: Exception) { note="Install a file manager with a file picker to import profiles." }
                    }
                }
            }
        }) { Text("Import WireGuard file") }
    }
    if (editing) Text("Updating profiles…")
    if (note.isNotBlank()) Text(note,color=Theme.accent)
    Text("WireGuard tunnel library · © 2017–2025 WireGuard LLC · Apache 2.0",style=MaterialTheme.typography.labelSmall)

    if (confirm.isNotBlank() && chosen != null) {
        val remove = confirm=="remove"
        AlertDialog(onDismissRequest={confirm=""},
            title={Text(if(remove) "Remove "+chosen.label+"?" else "Connect to "+chosen.label+"?")},
            text={Text(if(remove) "Deletes this saved profile from ThirksIPTV."
                else "This replaces any current VPN. All apps on this device will use the selected server. Only connect to profiles you trust. Disconnect here when finished.")},
            dismissButton={TextButton(onClick={ confirm="" }) { Text("Cancel") }},
            confirmButton={TextButton(onClick={
                confirm=""
                if (remove) {
                    editing=true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { Profiles.delete(app,chosen.id) }
                            items=items.filterNot { it.id==chosen.id }
                            selected=items.firstOrNull()?.id
                            note="Profile removed."
                        } catch (_: Exception) { note="Could not remove profile." }
                        finally { editing=false }
                    }
                } else {
                    try {
                        val intent=VpnService.prepare(context)
                        if (intent==null) session.change(app,chosen)
                        else { pending=chosen; consent.launch(intent) }
                    } catch (_: Exception) { pending=null; note="VPN permission unavailable on this device." }
                }
            }) { Text(if(remove) "Remove" else "Connect") }})
    }
}
