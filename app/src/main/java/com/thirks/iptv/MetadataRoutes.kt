package com.thirks.iptv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.net.InetAddress
import java.net.URL

internal object MetadataRoutes {
    private const val ESPN="site.api.espn.com"
    private const val FOOTBALL="v3.football.api-sports.io"
    private const val TMDB="api.themoviedb.org"
    private val dropbox=setOf("api.dropboxapi.com","content.dropboxapi.com")
    val services=linkedMapOf(ESPN to "ESPN", FOOTBALL to "API-Football", TMDB to "TMDB metadata") + dropbox.associateWith { "Dropbox · "+it.substringBefore('.') }
    private data class Path(val vpn:Network,val direct:Network,val generation:Long,val links:Int)
    private val generation=java.util.concurrent.atomic.AtomicLong()
    @Volatile private var verified:Path?=null
    @Volatile private var app:Context?=null
    private val job=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    var running by mutableStateOf(false)
        private set
    var report by mutableStateOf("")
        private set

    private var attempted:Path?=null
    private var failures=0
    private var retryAt=0L
    var automatic by mutableStateOf(false)
        private set
    var lastSuccess by mutableLongStateOf(0L)
        private set
    var summary by mutableStateOf("")
        private set

    fun init(ctx:Context) {
        app=ctx.applicationContext
        SharedHttp.connectivity=ctx.getSystemService(ConnectivityManager::class.java)
        val p=prefs(ctx)
        lastSuccess=p.getLong("last_success",0L)
        if(!p.getBoolean("routing_42",false)) {
            val edit=p.edit().putBoolean("routing_42",true)
            if(!p.contains(FOOTBALL) && (p.getBoolean(ESPN,false) || p.getBoolean(TMDB,false)))
                edit.putBoolean(FOOTBALL,true)
            edit.apply()
        }
    }
    fun checkSession() {
        if(verified!=null && !VpnGuard.ready()) invalidate()
    }
    fun invalidate() {
        SharedHttp.invalidate()
        generation.incrementAndGet()
        verified=null
    }
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("metadata_routes",0)
    fun enabled(ctx:Context,host:String)=prefs(ctx).getBoolean(host,host in dropbox)
    fun preferAll(ctx:Context) {
        prefs(ctx).edit().putBoolean(ESPN,true).putBoolean(FOOTBALL,true).putBoolean(TMDB,true).putBoolean("api.dropboxapi.com",true).putBoolean("content.dropboxapi.com",true).apply()
    }
    fun toggle(ctx:Context,host:String,on:Boolean) {
        require(host in services)
        prefs(ctx).edit().putBoolean(host,on).apply()
    }

    @Suppress("DEPRECATION")
    private fun path():Path? = runCatching {
        val epoch=generation.get()
        val ctx=app ?: return null
        if(!VpnGuard.ready() || VpnGuard.switching) return null
        val cm=ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        val vpn=cm.activeNetwork ?: return null
        if(cm.getNetworkCapabilities(vpn)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)!=true) return null
        // API 23+ exposes physical networks via ConnectivityManager. Prefer
        // one validated Wi-Fi or Ethernet path when several networks exist.
        val candidates=cm.allNetworks.filter { net ->
            val caps=cm.getNetworkCapabilities(net) ?: return@filter false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        val physical=candidates.singleOrNull() ?: candidates.filter { net ->
            val caps=cm.getNetworkCapabilities(net)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)==true
        }.singleOrNull() ?: return null
        Path(vpn,physical,epoch,cm.getLinkProperties(physical)?.linkAddresses?.hashCode() ?: 0)
    }.getOrNull()

    fun valid():Boolean {
        val prior=verified ?: return false
        if(path()==prior) return true
        if(verified===prior) verified=null
        return false
    }

    private fun bound(url:URL,net:Network?):HttpExchange {
        val c=SharedHttp.bound(url,net)
        c.redirects=false
        c.connectTimeout=6000
        c.readTimeout=8000
        c.header("Connection","close")
        c.header("Cache-Control","no-cache")
        c.header("User-Agent","ThirksIPTV/1.0 (Android)")
        return c
    }

    // Only metadata call sites use this entry point. No process-wide network change.
    fun open(url:URL):HttpExchange {
        HomeDiagnostics.request()
        HomeDiagnostics.routed(url.host)
        val ctx=app
        val p=verified
        if(ctx!=null && p!=null && url.protocol=="https" && url.userInfo==null &&
            (url.port==-1 || url.port==443) && url.host in services &&
            enabled(ctx,url.host) && valid() && verified===p) {
            return SharedHttp.metadata(url,p.direct).apply {
                connectTimeout=6000
                readTimeout=8000
                header("Cache-Control","no-cache")
                header("User-Agent","ThirksIPTV/1.0 (Android)")
            }
        }
        return HttpExchange(url)
    }

    private fun address(net:Network?,six:Boolean):InetAddress {
        val host=if(six) "api6.ipify.org" else "api.ipify.org"
        val c=bound(URL("https://$host/"),net)
        try {
            check(c.status==200)
            val raw=c.inputStream.bufferedReader().use { it.readLine().orEmpty().trim() }
            require(if(six) ':' in raw && raw.matches(Regex("[0-9A-Fa-f:]{2,39}"))
                    else android.util.Patterns.IP_ADDRESS.matcher(raw).matches() && ':' !in raw)
            return InetAddress.getByName(raw).also { require(it.address.size==if(six) 16 else 4) }
        } finally { c.close() }
    }

    private fun test(ctx:Context,p:Path,host:String,net:Network):String {
        if(host in dropbox) return "Checked on Dropbox requests only"
        val key=when(host) {
            FOOTBALL -> FootballData.prefs(ctx).getString("key","").orEmpty().trim()
            TMDB -> Ratings.tmdbKey.trim()
            else -> ""
        }
        if(host!=ESPN && key.isBlank()) return "Skipped · no key"
        val endpoint=when(host) {
            ESPN -> "/apis/site/v2/sports/soccer/eng.1/scoreboard"
            FOOTBALL -> "/fixtures?live=all"
            TMDB -> "/3/configuration?api_key="+android.net.Uri.encode(key)
            else -> error("Unsupported service")
        }
        val start=SystemClock.elapsedRealtime()
        var result="No response"
        var quota=""
        try {
            val c=bound(URL("https://$host$endpoint"),net)
            try {
                if(host==FOOTBALL) c.header("x-apisports-key",key)
                c.header("Accept","application/json")
                val code=c.status
                result="HTTP $code"
                if(host==FOOTBALL) {
                    val left=c.responseHeader("x-ratelimit-requests-remaining")?.toIntOrNull()
                    val limit=c.responseHeader("x-ratelimit-requests-limit")?.toIntOrNull()
                    if(left!=null) {
                        quota=" · $left left"
                        FootballData.prefs(ctx).edit().putInt("remaining",left)
                            .putLong("quotaDay",System.currentTimeMillis()/86400000L)
                            .putString("quota","$left of ${limit ?: "?"} daily requests left").apply()
                    }
                }
                if(code in 200..299) {
                    val valid=runCatching {
                        val obj=c.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
                        when(host) {
                            ESPN -> obj.get("events")?.isJsonArray==true
                            FOOTBALL -> obj.get("response")?.isJsonArray==true &&
                                obj.get("errors")?.toString() in listOf(null,"[]","{}")
                            else -> obj.get("images")?.isJsonObject==true
                        }
                    }.getOrDefault(false)
                    result+=if(valid) " · valid data" else " · invalid data or API error"
                }
            } finally { c.close() }
        } catch (_:Exception) { /* Never surface URLs, response bodies or keys. */ }
        return "$result · ${SystemClock.elapsedRealtime()-start} ms$quota"
    }

    private fun hasV6(ctx:Context,n:Network)=ctx.getSystemService(ConnectivityManager::class.java)
        ?.getLinkProperties(n)?.linkAddresses?.any {
            it.address.address.size==16 && !it.address.isLinkLocalAddress
        }==true

    private suspend fun compareExits(application:Context,p:Path):List<Pair<Boolean,InetAddress>> =
        withContext(Dispatchers.IO) {
        val families=if(hasV6(application,p.vpn) && hasV6(application,p.direct))
            listOf(false,true) else listOf(false)
        families.map { six ->
            check(path()==p)
            val normal=address(null,six)
            val tunnel=address(p.vpn,six)
            val direct=address(p.direct,six)
            check(normal==tunnel && direct!=tunnel && path()==p)
            six to tunnel
        }
    }

    private suspend fun confirmExits(p:Path, checks:List<Pair<Boolean,InetAddress>>) {
        withContext(Dispatchers.IO) {
            for((six,expected) in checks) check(path()==p && address(null,six)==expected)
            check(path()==p)
        }
    }

    private fun passed(ctx:Context,p:Path) {
        check(path()==p)
        verified=p
        attempted=p
        failures=0
        lastSuccess=System.currentTimeMillis()
        prefs(ctx).edit().putLong("last_success",lastSuccess).apply()
        summary="IP exits verified"
    }

    // Called by the foreground WireGuard monitor. No sports or TMDB calls here.
    suspend fun checkChanges() {
        val ctx=app ?: return
        if(running || services.keys.none { enabled(ctx,it) && (it !in dropbox || Dropbox(ctx).linked) }) return
        val p=withContext(Dispatchers.IO) { path() }
        if(running) return
        if(p==null) {
            verified=null
            attempted=null
            summary=""
            return
        }
        if(verified==p) return
        verified=null
        if(attempted!=p) {
            attempted=p
            failures=0
        } else if(failures>=2 || (failures>0 && SystemClock.elapsedRealtime()<retryAt)) return
        running=true
        automatic=true
        summary="Checking IP exits…"
        // Run separately so verification cannot delay handshake monitoring or playback.
        job.launch {
            try {
                val checks=compareExits(ctx,p)
                confirmExits(p,checks)
                passed(ctx,p)
            } catch (_:Exception) {
                failures++
                retryAt=SystemClock.elapsedRealtime()+30000L
                summary=if(failures==1) "IP check inconclusive · retry in 30s" else "IP check failed · normal routing"
            } finally {
                automatic=false
                running=false
            }
        }
    }

    fun runTest(ctx:Context) {
        if(running) return
        val application=ctx.applicationContext
        running=true
        verified=null
        summary="Manual test in progress…"
        report="Checking WireGuard and the physical network…"
        job.launch {
            val lines=mutableListOf<String>()
            try {
                val p=withContext(Dispatchers.IO) { path() }
                if(p==null) {
                    summary="Waiting for WireGuard"
                    report="No verified WireGuard connection or usable physical network. Connect and retry."
                    return@launch
                }
                val checks=compareExits(application,p)
                lines.add("IPv4 · default matches VPN · direct exit differs")
                lines.add(if(checks.size==2) "IPv6 · separate exits confirmed" else "IPv6 · unavailable on one or both routes")
                for((host,name) in services) {
                    for((route,net) in listOf("VPN" to p.vpn,"Direct" to p.direct)) {
                        report=lines.joinToString("\n")+"\nTesting $name · $route…"
                        val result=withContext(Dispatchers.IO) {
                            check(path()==p)
                            test(application,p,host,net)
                        }
                        lines.add("$name · $route\n$result")
                    }
                }
                confirmExits(p,checks)
                passed(application,p)
                report="Exit comparison passed · addresses hidden\n"+lines.joinToString("\n")
            } catch (_:Exception) {
                verified=null
                attempted=null
                summary="Manual check inconclusive"
                report="Inconclusive · routes changed, exits matched or IP check failed. Check the current routing status above.\n"+lines.joinToString("\n")
            } finally { running=false }
        }
    }
}

@Composable
internal fun SplitSettings() {
    val ctx=LocalContext.current
    val routes=MetadataRoutes
    var confirmation by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf(false) }
    var tunnel by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(routes.services.keys.filter { routes.enabled(ctx,it) }.toSet()) }
    val good=Color(0xFF55E69E)
    val warn=Color(0xFFFFC45C)
    val bad=Color(0xFFFF8585)
    LaunchedEffect(routes.running) {
        while(isActive) {
            val state=withContext(Dispatchers.IO) { routes.valid() to VpnGuard.ready() }
            verified=state.first
            tunnel=state.second
            delay(1500)
        }
    }
    val active=verified && !routes.running && tunnel
    HorizontalDivider()
    Text("Split tunnelling",style=MaterialTheme.typography.titleMedium)
    val status=when {
        active -> "IP exits verified"
        routes.running -> routes.summary
        choices.isEmpty() -> "Normal routing"
        !tunnel -> "Waiting for WireGuard"
        routes.summary.isBlank() || routes.summary=="IP exits verified" -> "Waiting for IP check"
        else -> routes.summary
    }
    Text(status,color=if(active) good else warn)
    if(routes.lastSuccess>0) {
        val stamp=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM)
        Text("Last verified · "+stamp.format(java.util.Date(routes.lastSuccess)),style=MaterialTheme.typography.bodySmall)
    }
    Text("Direct services see your usual IP. With Direct enabled, ipify compares exits after VPN or network changes. Automatic checks use no API quota.",style=MaterialTheme.typography.bodySmall)
    if(choices.size<routes.services.size) RemoteButton(onClick={
        routes.preferAll(ctx)
        choices=routes.services.keys.toSet()
    }) { Text("Use Direct for all three") }
    routes.services.forEach { (host,name) ->
        val selected=host in choices
        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SettingsChip(selected=selected,onClick={
                routes.toggle(ctx,host,!selected)
                choices=if(selected) choices-host else choices+host
            }) { Text(name) }
            val label=when {
                selected && active -> "Direct"
                selected -> "Normal · pending"
                tunnel -> "VPN"
                else -> "Normal"
            }
            Text(label,color=when { selected && active -> good; selected -> warn; else -> Color.LightGray },
                style=MaterialTheme.typography.labelMedium,modifier=Modifier.weight(1f))
        }
    }
    Text("Selected services use normal routing until verified. Streams and artwork are unchanged.",style=MaterialTheme.typography.bodySmall)
    HorizontalDivider()
    RemoteButton(onClick={if(!routes.running) confirmation=true}) {
        Text(when { routes.automatic -> "Checking exits…"; routes.running -> "Testing connections…"; else -> "Test connections" })
    }
    if(routes.report.isNotBlank()) {
        Text("Last manual test",style=MaterialTheme.typography.titleMedium)
        Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
            routes.report.lines().forEach { line ->
                val resultColor=when {
                    "invalid data" in line || "No response" in line || "Inconclusive" in line -> bad
                    "valid data" in line || "passed" in line || "matches VPN" in line || "confirmed" in line -> good
                    line.startsWith("HTTP") -> bad
                    "unavailable" in line || "Skipped" in line || "No verified" in line -> warn
                    else -> Color.White
                }
                if(line.startsWith("ESPN") || line.startsWith("API-Football") || line.startsWith("TMDB"))
                    Spacer(Modifier.height(5.dp))
                Text(line,color=resultColor,style=MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if(confirmation) AlertDialog(onDismissRequest={confirmation=false},
        title={Text("Compare VPN and direct routes?")},
        text={Text("ipify receives both public addresses. ESPN and each configured API are tested on both routes, even if their switches are off. Up to two API-Football requests. Automatic checks only compare IPs. Results exclude addresses and keys.")},
        confirmButton={TextButton(onClick={confirmation=false; verified=false; routes.runTest(ctx)}){Text("Run test")}},
        dismissButton={TextButton(onClick={confirmation=false}){Text("Cancel")}})
}
