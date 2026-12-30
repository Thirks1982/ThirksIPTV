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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey



internal object Profiles {
    private val changes=kotlinx.coroutines.flow.MutableStateFlow(0)
    val revision:kotlinx.coroutines.flow.StateFlow<Int> = changes
    fun refresh() { changes.value++ }
    fun canRemove(id:String)=id!=VpnGuard.profile && id!=VpnSession.active?.id && !VpnSession.busy
    fun verify(ctx:Context,id:String,label:String,expected:ByteArray) {
        read(ctx,id) { _,data -> check(data.contentEquals(expected)); validate(data) }
        check(list(ctx).any { it.id==id && it.label==label })
    }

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

    fun validate(data: ByteArray): Config {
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
        return try { install(ctx,UUID.randomUUID().toString(),label,bytes).also { CloudSync.changed(Part.VPN) } }
        finally { bytes.fill(0) }
    }

    fun export(ctx:Context) = list(ctx).map { item ->
        read(ctx,item.id) { name,data ->
            Entry(Part.VPN,"wg",item.id,listOf(name,android.util.Base64.encodeToString(data,2)))
        }
    }

    fun install(ctx:Context,id:String,label:String,bytes:ByteArray):Location {
            require(bytes.size in 1..limit && label.isNotBlank() && '\u0000' !in label)
            validate(bytes)
            val item = Location(id, label.trim())
            val encrypted = ProfileCipher.seal(key(true),id,item.label,bytes)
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
    }

    private fun <T> read(ctx: Context, id: String, block: (String,ByteArray) -> T): T {
        val encrypted = file(ctx,id).readFully()
        return ProfileCipher.open(key(false),id,encrypted,block)
    }

    fun load(ctx: Context,id: String) = read(ctx,id) { _, data -> validate(data) }
    fun delete(ctx: Context,id: String) = file(ctx,id).delete()
    fun list(ctx: Context) = listProfiles(ctx.noBackupFilesDir) { id ->
        read(ctx,id) { label,_ -> label }
    }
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
            VpnGuard.reset()
            active = null
            status = "Disconnected"
        }
    }

    fun change(context: Context, target: Location?) {
        if (busy || (target != null && active != null)) return
        val app = context.applicationContext
        VpnGuard.reset()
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
        var handshake=0L
        val message = withContext(serial) {
            runCatching {
                val stats = engine.getStatistics(this@VpnSession)
                val last = stats.peers().maxOfOrNull { stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
                handshake=last
                when {
                    last <= 0 -> "Tunnel up · waiting for handshake"
                    System.currentTimeMillis()-last !in 0L..180000L -> "Tunnel up · no recent handshake"
                    else -> "Connected · recent WireGuard handshake"
                }
            }.getOrDefault("Tunnel up · handshake unknown")
        }
        if (!busy && active == item) { VpnGuard.observed(handshake); status = message }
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
    val profileRevision by Profiles.revision.collectAsState()
    LaunchedEffect(profileRevision) {
        items = withContext(Dispatchers.IO) { Profiles.list(app) }
        if (selected == null) selected = items.firstOrNull { it.id==VpnGuard.profile }?.id ?: items.firstOrNull()?.id
        // Restored locations must never become defaults just by opening Settings.
    }


    fun importFile(uri: Uri?) {
        if (uri == null || editing) return
        editing = true
        scope.launch {
            try {
                val added = withContext(Dispatchers.IO) { Profiles.save(app,uri,label) }
                items = (items + added).sortedBy { it.label }
                selected = added.id
                if(VpnGuard.profile.isBlank()) VpnGuard.select(added.id)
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
        SettingsButton(onClick = { VpnGuard.manual(true); session.change(app, null) }, enabled = !session.busy) {
            Text("Disconnect")
        }
    } else {
        SettingsButton(
            onClick = { note = ""; confirm = "connect" },
            enabled = !session.busy && !editing && chosen != null
        ) { Text(if (session.busy) "Connecting…" else "Connect") }
        chosen?.let { Text(it.label) }
    }
    Text("Device-wide VPN. Playback rules are not a system kill switch. Traffic can use your normal connection if the VPN drops.")
    SplitSettings()
    Text("Saved WireGuard profiles · "+items.size,style=MaterialTheme.typography.titleMedium)

    AutomationSettings(items)
    LaunchedEffect(VpnGuard.profile) { if(VpnGuard.profile.isNotBlank()) selected=VpnGuard.profile }
    if (!session.busy && !editing && active == null) {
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
    }
    if (!session.busy && !editing) {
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
                            withContext(Dispatchers.IO) { Profiles.delete(app,chosen.id); CloudSync.changed(Part.VPN) }
                            items=items.filterNot { it.id==chosen.id }
                            if(VpnGuard.profile==chosen.id) VpnGuard.select("")
                            selected=items.firstOrNull()?.id
                            note="Profile removed."
                        } catch (_: Exception) { note="Could not remove profile." }
                        finally { editing=false }
                    }
                } else {
                    try {
                        VpnGuard.manual(false)
                        VpnGuard.select(chosen.id)
                        val intent=VpnService.prepare(context)
                        if (intent==null) session.change(app,chosen)
                        else { pending=chosen; consent.launch(intent) }
                    } catch (_: Exception) { pending=null; note="VPN permission unavailable on this device." }
                }
            }) { Text(if(remove) "Remove" else "Connect") }})
    }
}

// Keep automation scoped to our own WireGuard session. Never request consent
// or take over another VPN from a background reconnect.
internal object VpnGuard {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private lateinit var prefs: android.content.SharedPreferences
    private var foreground = false
    private var exitJob: Job? = null
    private var monitor: Job? = null
    private var connecting by mutableStateOf(false)
    private var fresh by mutableStateOf(false)

    enum class Indicator(val tint:Color, val description:String) {
        Connected(Color(0xFF55E69E), "WireGuard connected"),
        Checking(Color(0xFFFFC45C), "WireGuard connecting or awaiting verification"),
        Disconnected(Color(0xFFFF8585), "WireGuard disconnected"),
        Off(Color(0xFFC0C8D4), "Built-in VPN off")
    }

    val indicator: Indicator
        get() = when {
            connecting || switching || VpnSession.busy -> Indicator.Checking
            VpnSession.active!=null && fresh && route!=null && !manualStop -> Indicator.Connected
            VpnSession.active!=null && lastHandshake>0 && route==null -> Indicator.Disconnected
            VpnSession.active!=null -> Indicator.Checking
            profile.isNotBlank() || launch || policies.values.any { it!="Optional" } -> Indicator.Disconnected
            else -> Indicator.Off
        }
    var switching by mutableStateOf(false)
        private set
    val currentName get()=VpnSession.active?.label
    val canChooseLocation get()=!VpnSession.busy && !switching && !connecting
    val canDisconnect get()=VpnSession.active!=null && !VpnSession.busy && !switching && !connecting
    fun disconnectOwned() {
        if(!canDisconnect) return
        manual(true)
        VpnSession.change(app,null)
    }
    val status get()=VpnSession.status
    suspend fun switchTo(id:String):Boolean {
        if(switching || VpnSession.busy || !foreground) return false
        switching=true
        try {
            val item=withContext(Dispatchers.IO) { Profiles.list(app).firstOrNull { it.id==id } } ?: return false
            if(!foreground || VpnSession.busy || !runCatching { VpnService.prepare(app)==null }.getOrDefault(false)) return false
            manual(false)
            if(VpnSession.active!=null) {
                VpnSession.change(app,null)
                while(VpnSession.busy) delay(100)
                if(VpnSession.active!=null) return false
                if(withTimeoutOrNull(4000L) { while(network()!=null) delay(100); true }!=true) return false
            }
            if(!foreground || network()!=null) return false
            VpnSession.change(app,item)
            val success=ensure() && VpnSession.active?.id==id
            if(success) select(id)
            return success
        } finally { switching=false }
    }
    private var lastHandshake by mutableLongStateOf(0L)
    private var route by mutableStateOf<android.net.Network?>(null)
    var manualStop by mutableStateOf(false)
        private set
    var profile by mutableStateOf("")
        private set
    var launch by mutableStateOf(false)
        private set
    var exit by mutableStateOf(false)
        private set
    var reconnect by mutableStateOf(false)
        private set
    private val policies = mutableStateMapOf<String,String>()
    val modes = listOf("Optional","Ask","Auto","Require")
    val groups = mapOf("live" to "Live TV and catch-up","movie" to "Movies","episode" to "Series")
    fun playback(c:Channel)=playbackPolicy(c,::policy)
    fun policy(type: String) = policies[when(type) {
        "series" -> "episode"
        "catchup","catch-up" -> "live"
        else -> type
    }] ?: "Optional"
    fun setMode(type: String, mode: String) {
        policies[type]=mode
        prefs.edit().putString(type,mode).apply()
    }
    fun options(start:Boolean=launch, leave:Boolean=exit, retry:Boolean=reconnect) {
        launch=start; exit=leave; reconnect=retry
        prefs.edit().putBoolean("start",start).putBoolean("exit",leave).putBoolean("retry",retry).apply()
    }
    fun select(id:String) {
        profile=id
        prefs.edit().putString("profile",id).apply()
    }

    private fun network(): android.net.Network? = runCatching {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)!!
        cm.activeNetwork?.takeIf {
            cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true
        }
    }.getOrNull()

    fun ready(): Boolean = protectedRouteReady(VpnSession.active!=null,VpnSession.busy,manualStop,
        lastHandshake,System.currentTimeMillis(),route,::network)

    internal fun verifiedNetwork(): android.net.Network? = route?.takeIf { ready() }

    fun canProbe() = !switching && (policy("movie")=="Optional" || ready())

    fun reset() {
        MetadataRoutes.invalidate()
        if(policy("movie")!="Optional") MovieProbe.stop()
        fresh=false
        lastHandshake=0L
        route=null
    }
    fun observed(time:Long) {
        lastHandshake=time
        route=if(time>0) network() else null
        // Let the existing foreground monitor expire green even when the timestamp stays unchanged.
        fresh=time>0 && System.currentTimeMillis()-time in 0L..180000L
        MetadataRoutes.checkSession()
    }
    fun manual(disconnect:Boolean) {
        manualStop=disconnect
        reset()
    }

    fun start(context:Context) {
        app=context.applicationContext
        MetadataRoutes.init(app)
        if (!::prefs.isInitialized) {
            prefs=app.getSharedPreferences("wireguard_options",Context.MODE_PRIVATE)
            profile=prefs.getString("profile","").orEmpty()
            launch=prefs.getBoolean("start",false)
            exit=prefs.getBoolean("exit",false)
            reconnect=prefs.getBoolean("retry",false)
            groups.keys.forEach { policies[it]=prefs.getString(it,null)?.takeIf { m -> m in modes } ?: "Optional" }
        }
        foreground=true
        val returning=exitJob?.isActive==true
        exitJob?.cancel()
        monitor?.cancel()
        monitor=scope.launch {
            if (!returning && VpnGuard.launch && VpnSession.active==null) {
                manualStop=false
                ensure()
            }
            var previouslyUp=VpnSession.active!=null
            while (isActive) {
                val up=VpnSession.active!=null
                if(up) {
                    VpnSession.refresh()
                    MetadataRoutes.checkChanges()
                }
                if(previouslyUp && !up && reconnect && !manualStop && !switching) {
                    delay(1500)
                    if(reconnect && !manualStop && !switching) ensure()
                }
                previouslyUp=up
                delay(2000)
            }
        }
    }

    fun stop() {
        foreground=false
        monitor?.cancel()
        exitJob=scope.launch {
            delay(4000)
            while(VpnSession.busy) delay(200)
            if(!foreground && exit && VpnSession.active!=null) {
                reset()
                VpnSession.change(app,null)
            }
        }
    }

    suspend fun ensure():Boolean {
        if(ready()) return true
        if(!foreground || manualStop) return false
        if(!switching && !connecting && !VpnSession.busy && VpnSession.active==null) {
            if(profile.isBlank() || network()!=null ||
                !runCatching { VpnService.prepare(app)==null }.getOrDefault(false)) return false
            connecting=true
            try {
                val id=profile
                val target=withContext(Dispatchers.IO) { Profiles.list(app).firstOrNull { it.id==id } }
                if(target==null || id!=profile || !foreground || manualStop || network()!=null) return false
                VpnSession.change(app,target)
            } finally { connecting=false }
        }
        var prompted=false
        return withTimeoutOrNull(18000L) {
            while(foreground && !manualStop && (connecting || VpnSession.busy || VpnSession.active!=null)) {
                if(VpnSession.active!=null && !VpnSession.busy) {
                    VpnSession.refresh()
                    if(ready()) return@withTimeoutOrNull true
                    // WireGuard initiates a handshake on traffic. Resolve only on
                    // the tunnel network, without contacting the IPTV provider.
                    val vpn=network()
                    if(!prompted && vpn!=null) {
                        prompted=true
                        scope.launch(Dispatchers.IO) { runCatching { vpn.getAllByName("windscribe.com") } }
                    }
                }
                delay(500)
            }
            false
        } ?: false
    }
}

@Composable
private fun AutomationSettings(items:List<Location>) {
    val guard=VpnGuard
    Text("Automatic connection",style=MaterialTheme.typography.titleMedium)
    Text("Default location · "+(items.firstOrNull { it.id==guard.profile }?.label ?: "Choose a saved profile"))
    items.forEach { item ->
        SettingsChip(selected=item.id==guard.profile,onClick={guard.select(item.id)}) { Text(item.label + if(item.id==VpnSession.active?.id) " · Connected" else " · Inactive") }
    }
    Text("Connect manually once to grant Android permission. Automation uses this device-wide VPN and will not replace another active VPN.")
    SettingsCheckRow("Connect on opening ThirksIPTV", guard.launch) { guard.options(start = it) }
    SettingsCheckRow("Reconnect after a drop", guard.reconnect) { guard.options(retry = it) }
    SettingsCheckRow("Disconnect after 4 seconds away", guard.exit) { guard.options(leave = it) }
    Text("Playback rules",style=MaterialTheme.typography.titleMedium)
    Text("Optional plays normally. Ask prompts before playing without this VPN. Auto tries to connect first, then asks. Require blocks playback until connected.")
    guard.groups.forEach { (type,title) ->
        Text(title+" · "+guard.policy(type))
        Column {
            guard.modes.chunked(2).forEach { pair ->
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    pair.forEach { mode ->
                        SettingsChip(selected=guard.policy(type)==mode,onClick={guard.setMode(type,mode)}) { Text(mode) }
                    }
                }
            }
        }
    }
    Text("Rules cover the built-in player. Movie scans wait for VPN when a movie rule is enabled. Other requests, external players and trailers are outside these rules.")
}

@Composable
internal fun PlayerLocations(close:()->Unit, choose:(String)->Unit) {
    val app=LocalContext.current.applicationContext
    var items by remember { mutableStateOf<List<Location>?>(null) }
    val profileRevision by Profiles.revision.collectAsState()
    LaunchedEffect(profileRevision) { items=withContext(Dispatchers.IO) { Profiles.list(app) } }
    AlertDialog(onDismissRequest=close,title={Text("VPN location")},
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(VpnGuard.status)
            Text("Switching restarts this stream and changes the VPN for the whole device. Traffic can go directly during the switch. The new location becomes your default after connecting.")
            if(items?.isEmpty()==true) Text("Import a profile in Settings → VPN first.")
            items.orEmpty().forEach { item ->
                RemoteButton(onClick={ if(!VpnSession.busy) choose(item.id) },modifier=Modifier.fillMaxWidth()) {
                    Text(item.label + if(item.id==VpnSession.active?.id) " · Current" else "")
                }
            }
        }},confirmButton={TextButton(onClick=close){ Text("Cancel") }})
}

/** Only a live route query can authorize guarded playback. */
internal inline fun <T:Any> protectedRouteReady(active:Boolean,busy:Boolean,stopped:Boolean,
    handshake:Long,now:Long,verified:T?,current:()->T?) =
    active && !busy && !stopped && handshake>0 && now-handshake in 0L..180000L &&
        verified!=null && verified==current()

// An add-on is a source, not a separate playback policy. Older saved links
// can lack a media type. In that case honour the stricter VOD rule.
internal fun playbackPolicy(c:Channel,rule:(String)->String):String = when {
    c.type in listOf("live","catchup","catch-up") -> rule("live")
    c.type in listOf("episode","series") || !c.catalogueEpisode.isNullOrBlank() ||
        c.streamId.startsWith("series:") || c.group=="series" -> rule("episode")
    c.type=="movie" || c.streamId.startsWith("movie:") || c.group=="movie" -> rule("movie")
    else -> listOf(rule("movie"),rule("episode")).maxBy { listOf("Optional","Ask","Auto","Require").indexOf(it) }
}

internal fun protectionNeeded(mode:String,allowed:Boolean) =
    mode!="Optional" && !(allowed && mode in listOf("Ask","Auto"))
