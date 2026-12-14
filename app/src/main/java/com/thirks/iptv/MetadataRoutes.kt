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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URL

internal object MetadataRoutes {
    private const val ESPN="site.api.espn.com"
    private const val FOOTBALL="v3.football.api-sports.io"
    private const val TMDB="api.themoviedb.org"
    val services=linkedMapOf(ESPN to "ESPN", FOOTBALL to "API-Football", TMDB to "TMDB metadata")
    private data class Path(val vpn:Network,val direct:Network,val generation:Long)
    private val generation=java.util.concurrent.atomic.AtomicLong()
    @Volatile private var verified:Path?=null
    @Volatile private var app:Context?=null
    private val job=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    var running by mutableStateOf(false)
        private set
    var report by mutableStateOf("")
        private set

    fun init(ctx:Context) { app=ctx.applicationContext }
    fun checkSession() {
        if(verified!=null && !VpnGuard.ready()) invalidate()
    }
    fun invalidate() {
        generation.incrementAndGet()
        verified=null
    }
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("metadata_routes",0)
    fun enabled(ctx:Context,host:String)=prefs(ctx).getBoolean(host,false)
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
        // Prefer the VPN's actual upstream. Never silently choose mobile data
        // when Wi-Fi and mobile are both available and upstream is ambiguous.
        val underlying=if(android.os.Build.VERSION.SDK_INT>=31)
            cm.getNetworkCapabilities(vpn)?.underlyingNetworks else null
        val candidates=(underlying ?: cm.allNetworks.toList()).filter { net ->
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
        Path(vpn,physical,epoch)
    }.getOrNull()

    fun valid():Boolean {
        val prior=verified ?: return false
        if(path()==prior) return true
        if(verified===prior) verified=null
        return false
    }

    private fun bound(url:URL,net:Network?):HttpURLConnection {
        val c=(net?.openConnection(url,Proxy.NO_PROXY) ?: url.openConnection(Proxy.NO_PROXY)) as HttpURLConnection
        c.instanceFollowRedirects=false
        c.useCaches=false
        c.connectTimeout=6000
        c.readTimeout=8000
        c.setRequestProperty("Connection","close")
        c.setRequestProperty("Cache-Control","no-cache")
        c.setRequestProperty("User-Agent","ThirksIPTV/1.0 (Android)")
        return c
    }

    // Only metadata call sites use this entry point. No process-wide network change.
    fun open(url:URL):HttpURLConnection {
        val ctx=app
        val p=verified
        if(ctx!=null && p!=null && url.protocol=="https" && url.userInfo==null &&
            (url.port==-1 || url.port==443) && url.host in services &&
            enabled(ctx,url.host) && valid() && verified===p) {
            return bound(url,p.direct)
        }
        return url.openConnection() as HttpURLConnection
    }

    private fun address(net:Network?,six:Boolean):InetAddress {
        val host=if(six) "api6.ipify.org" else "api.ipify.org"
        val c=bound(URL("https://$host/"),net)
        try {
            check(c.responseCode==200)
            val raw=c.inputStream.bufferedReader().use { it.readLine().orEmpty().trim() }
            require(if(six) ':' in raw && raw.matches(Regex("[0-9A-Fa-f:]{2,39}"))
                    else android.util.Patterns.IP_ADDRESS.matcher(raw).matches() && ':' !in raw)
            return InetAddress.getByName(raw).also { require(it.address.size==if(six) 16 else 4) }
        } finally { c.disconnect() }
    }

    private fun test(ctx:Context,p:Path,host:String,net:Network):String {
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
                if(host==FOOTBALL) c.setRequestProperty("x-apisports-key",key)
                c.setRequestProperty("Accept","application/json")
                val code=c.responseCode
                result="HTTP $code"
                if(host==FOOTBALL) {
                    val left=c.getHeaderField("x-ratelimit-requests-remaining")?.toIntOrNull()
                    val limit=c.getHeaderField("x-ratelimit-requests-limit")?.toIntOrNull()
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
            } finally { c.disconnect() }
        } catch (_:Exception) { /* Never surface URLs, response bodies or keys. */ }
        return "$result · ${SystemClock.elapsedRealtime()-start} ms$quota"
    }

    private fun hasV6(ctx:Context,n:Network)=ctx.getSystemService(ConnectivityManager::class.java)
        ?.getLinkProperties(n)?.linkAddresses?.any {
            it.address.address.size==16 && !it.address.isLinkLocalAddress
        }==true

    fun runTest(ctx:Context) {
        if(running) return
        val application=ctx.applicationContext
        running=true
        verified=null
        report="Checking WireGuard and the physical network…"
        job.launch {
            val lines=mutableListOf<String>()
            try {
                val p=withContext(Dispatchers.IO) { path() }
                if(p==null) {
                    report="No verified WireGuard connection or usable physical network. Connect and retry."
                    return@launch
                }
                val checks=withContext(Dispatchers.IO) {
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
                withContext(Dispatchers.IO) {
                    for((six,expected) in checks) check(path()==p && address(null,six)==expected)
                    check(path()==p)
                }
                verified=p
                report="Exit comparison passed · addresses hidden\n"+lines.joinToString("\n")
            } catch (_:Exception) {
                verified=null
                report="Inconclusive · routes changed, exits matched or IP check failed. Direct routing inactive.\n"+lines.joinToString("\n")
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
    LaunchedEffect(routes.running) {
        while(isActive) {
            verified=withContext(Dispatchers.IO) { routes.valid() }
            delay(2000)
        }
    }
    Text("Split tunnelling",style=MaterialTheme.typography.titleMedium)
    Text(if(verified) "Routes verified for this connection" else "Normal routing · test before using direct connections")
    Text("Direct services see your ordinary public IP. Choices are saved, but need a new test after a VPN or network change. Streams and artwork keep their normal routing.")
    routes.services.forEach { (host,name) ->
        var enabled by remember(host) { mutableStateOf(routes.enabled(ctx,host)) }
        SettingsChip(selected=enabled,onClick={
            enabled=!enabled
            routes.toggle(ctx,host,enabled)
        }) { Text(name+" · "+when { !enabled -> "Normal"; verified -> "Direct"; else -> "Direct pending test" }) }
    }
    RemoteButton(onClick={if(!routes.running) confirmation=true}) {
        Text(if(routes.running) "Testing connections…" else "Test connections")
    }
    if(routes.report.isNotBlank()) Text("Last test\n"+routes.report,style=MaterialTheme.typography.bodyMedium)
    if(confirmation) AlertDialog(onDismissRequest={confirmation=false},
        title={Text("Compare VPN and direct routes?")},
        text={Text("ipify receives both public addresses. ESPN and each configured API are tested on both routes, even if their switches are off. Up to two API-Football requests. No automatic repeats. Results exclude addresses and keys.")},
        confirmButton={TextButton(onClick={confirmation=false; verified=false; routes.runTest(ctx)}){Text("Run test")}},
        dismissButton={TextButton(onClick={confirmation=false}){Text("Cancel")}})
}
