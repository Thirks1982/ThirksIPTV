package com.thirks.iptv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Locale

private val navy = Color(0xFF091321)
private val panel = Color(0xFF14263C)
private val blue = Color(0xFF38BDF8)
class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); Store.init(this); Addons.init(this); setContent { MaterialTheme(colorScheme = darkColorScheme(primary=blue, background=navy, surface=panel)) { App() } } }
}
@Composable private fun Tile(label: String, action: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    Surface(color=if(focus) Color(0xFF155D91) else panel, shape=RoundedCornerShape(10.dp), modifier=Modifier.fillMaxWidth().padding(vertical=3.dp).onFocusChanged { focus=it.isFocused }.clickable(onClick=action)) { Text(label, Modifier.padding(14.dp), color=Color.White) }
}
@Composable fun App() {
    val ctx=LocalContext.current; val scope=rememberCoroutineScope()
    var groupType by remember { mutableStateOf("live") }; var groupQuery by remember { mutableStateOf("") }
    var streamInfo by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("Home") }; var tick by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<Channel?>(null) }; var full by remember { mutableStateOf(false) }
    var episodes by remember { mutableStateOf<List<Channel>?>(null) }; var query by remember { mutableStateOf("") }
    val player=remember { ExoPlayer.Builder(ctx).build() }
    LaunchedEffect(player, playing) {
        streamInfo = ""
        while (playing != null) {
            val v = player.videoFormat; val a = player.audioFormat
            streamInfo = listOfNotNull(v?.takeIf { it.width > 0 && it.height > 0 }?.let { "${it.width} × ${it.height}" }, v?.frameRate?.takeIf { it > 0 }?.let { "${it} FPS" }, v?.sampleMimeType, a?.sampleMimeType).joinToString("  |  ")
            delay(1000)
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    fun play(c: Channel) { if(c.url.isNotBlank()) { playing=c; player.setMediaItem(MediaItem.fromUri(c.url)); player.prepare(); player.playWhenReady=true } }
    fun work(block: () -> Unit) { if(!busy) scope.launch { busy=true; status="Working..."; try { withContext(Dispatchers.IO) { block() }; status=Store.status; tick++ } catch(e: Exception) { status="Request failed. Check your source and connection." } finally { busy=false } } }
    BackHandler(full || episodes!=null || tab!="Home") { if(full) full=false else if(episodes!=null) episodes=null else tab="Home" }
    val tabs=listOf("Home","Live TV","Sports Centre","Movies","Series","TV Guide","Catch-up","Favourites","Recordings","Stremio Add-ons","Settings")
    val prefs=remember { ctx.getSharedPreferences("favourites",0) }; var fav by remember { mutableStateOf(prefs.getStringSet("names",emptySet()).orEmpty().toSet()) }
    BoxWithConstraints(Modifier.fillMaxSize().background(navy).padding(12.dp)) {
        val wide=maxWidth>=720.dp
        Column(Modifier.fillMaxSize()) {
            if(!full) { Text("ThirksIPTV", style=MaterialTheme.typography.headlineMedium, color=blue); Text("YOUR ENTERTAINMENT CENTRE", color=Color.LightGray, style=MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=8.dp), horizontalArrangement=Arrangement.spacedBy(6.dp)) { tabs.forEach { t -> FilterChip(selected=tab==t,onClick={tab=t;episodes=null;query=""},label={Text(t)}) } } }
            @Composable fun PlayerPane(mod: Modifier) { Column(mod) { AndroidView(factory={ PlayerView(it).apply { this.player=player; useController=true } }, modifier=Modifier.weight(1f).fillMaxWidth()); playing?.let { c -> Text(c.name,color=blue); if(streamInfo.isNotBlank()) Text(streamInfo, color=Color.LightGray, style=MaterialTheme.typography.labelSmall); Row { TextButton(onClick={full=!full}) { Text(if(full) "Exit full screen" else "Full screen") }; TextButton(onClick={player.stop();playing=null}) { Text("Stop") }; TextButton(onClick={fav=if(c.name in fav) fav-c.name else fav+c.name; prefs.edit().putStringSet("names",fav).apply()}) { Text(if(c.name in fav) "Unfavourite" else "Favourite") } }; if(c.type=="live") Text("Now: ${Epg.now(c.tvgId)?.title ?: "No guide data"}",color=Color.LightGray) } } }
            @Composable fun Content(mod: Modifier) { Column(mod) {
                when(tab) {
                    "Settings" -> { var url by remember { mutableStateOf(Store.state.playlistUrl) }; var host by remember { mutableStateOf(Store.state.xtream?.host.orEmpty()) }; var user by remember { mutableStateOf(Store.state.xtream?.user.orEmpty()) }; var pass by remember { mutableStateOf(Store.state.xtream?.pass.orEmpty()) }
                        Column(Modifier.verticalScroll(rememberScrollState())) { OutlinedTextField(url,{url=it},label={Text("M3U playlist URL")},modifier=Modifier.fillMaxWidth()); Button(enabled=!busy,onClick={work { Store.importPlaylist(url); Store.status="Playlist imported" }}) {Text("Import playlist")}; OutlinedTextField(host,{host=it},label={Text("Xtream server URL")}); OutlinedTextField(user,{user=it},label={Text("Username")}); OutlinedTextField(pass,{pass=it},label={Text("Password")},visualTransformation=PasswordVisualTransformation()); Button(enabled=!busy,onClick={work { val x=Xtream(host,user,pass); XtreamClient(x).account(); Store.state.xtream=x; Store.save(); Store.syncXtream() }}) {Text("Connect and sync")}; Tile("Manage groups") { tab="Manage Groups" }; Text("Live TV profile: ${Store.state.active}"); (listOf("All channels")+Store.state.profiles.map{it.name}).distinct().forEach { p -> Tile(p) {Store.state.active=p;Store.save();tick++} }; Text(status) } }
                    "Manage Groups" -> {
                        Text("Manage groups", color=blue)
                        Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("live" to "Live TV", "movie" to "Movies", "series" to "Series").forEach { (t,n) -> FilterChip(selected=groupType==t,onClick={groupType=t;groupQuery=""},label={Text(n)}) } }
                        OutlinedTextField(groupQuery,{groupQuery=it},label={Text("Search groups")},singleLine=true)
                        val all=remember(groupType,tick){Store.allGroups(groupType)}; val hidden=remember(groupType,tick){Store.hidden(groupType)}
                        Row { TextButton(onClick={Store.setHidden(groupType,emptySet());if(groupType=="live"){Store.state.active="All channels";Store.save()};tick++}){Text("Show all")}; TextButton(onClick={Store.setHidden(groupType,all.toSet());tick++}){Text("Hide all")}; TextButton(onClick={tab="Settings"}){Text("Done")} }
                        Text("${all.count { it !in hidden }} of ${all.size} groups enabled")
                        LazyColumn(Modifier.weight(1f)) { items(all.filter{it.contains(groupQuery,true)}) { g -> Row(Modifier.fillMaxWidth().clickable { Store.setHidden(groupType,if(g in hidden) hidden-g else hidden+g);tick++ }.padding(8.dp),verticalAlignment=Alignment.CenterVertically) { Text(g.ifBlank{"Uncategorised"},Modifier.weight(1f)); Switch(checked=g !in hidden,onCheckedChange={Store.setHidden(groupType,if(it) hidden-g else hidden+g);tick++}) } } }
                    }
                    "Stremio Add-ons" -> AddonScreen { play(Channel(it.first,it.second,type="addon")) }
                    "Recordings" -> Text("Recording support is planned for a future build.")
                    else -> { if(tab=="Home") { Text("Discover your next favourite",style=MaterialTheme.typography.headlineSmall); Text("${Store.state.channels.size} items in your library",color=blue); if(Store.state.channels.isEmpty()) Tile("Connect your IPTV source") {tab="Settings"} }
                        if(tab=="Sports Centre") Text("LIVE SPORTS  /  Channel discovery",color=blue)
                        OutlinedTextField(query,{query=it},label={Text("Search channels and titles")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                        val list=remember(tab,tick,episodes,query,fav) { (episodes ?: when(tab) { "Movies"->Store.visible("movie"); "Series"->Store.visible("series"); "Sports Centre"->Store.visible("live").filter { Regex("sport|football|soccer|cricket|rugby|tennis|f1|racing|espn",RegexOption.IGNORE_CASE).containsMatchIn(it.group+" "+it.name) }; "Favourites"->Store.state.channels.filter{it.name in fav}; "Catch-up"->Store.visible("live").filter{it.archiveDays>0}; else->Store.visible("live") }).filter{it.name.contains(query,true)} }
                        if(tab in listOf("Live TV","Movies","Series") && episodes==null) TextButton(onClick={groupType=when(tab){"Movies"->"movie";"Series"->"series";else->"live"};tab="Manage Groups"}) { Text("Manage groups") }; if(episodes!=null) Tile("Back to series") {episodes=null}
                        LazyColumn(Modifier.weight(1f)) { items(list) { c -> Tile(c.name + if(tab=="TV Guide") "  |  ${Epg.now(c.tvgId)?.title ?: "No guide data"}" else "") { if(c.type=="series") scope.launch { try { episodes=withContext(Dispatchers.IO){Store.client()?.episodes(c.seriesId).orEmpty()} } catch(e:Exception){status="Could not load episodes"} } else play(c) } }; if(list.isEmpty()) item {Text("No matching content. Check group visibility or sync your provider in Settings.")} }
                        if(tab=="Catch-up") playing?.let { c -> if(c.archiveDays>0) { val past=Epg.forChannel(c.tvgId).filter{it.stop<System.currentTimeMillis()}.takeLast(20); LazyColumn(Modifier.heightIn(max=160.dp)) {items(past){g->Tile(SimpleDateFormat("EEE HH:mm",Locale.UK).format(g.start)+"  "+g.title){Store.client()?.let{play(c.copy(url=it.catchupUrl(c.streamId,g.start,(g.stop-g.start)/60000)))}}}} } }; Text(status) }
                }
            } }
            if(full) PlayerPane(Modifier.weight(1f)) else if(wide) Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) { Content(Modifier.weight(1f).fillMaxHeight()); PlayerPane(Modifier.weight(1f).fillMaxHeight()) } else { if(playing!=null) PlayerPane(Modifier.height(240.dp).fillMaxWidth()); Content(Modifier.weight(1f).fillMaxWidth()) }
        }
    }
}
@Composable private fun AddonScreen(play: (Pair<String,String>)->Unit) {
    val scope=rememberCoroutineScope(); var urls by remember {mutableStateOf(Addons.saved())}; var input by remember {mutableStateOf("")}; var selected by remember {mutableStateOf("")}; var rows by remember {mutableStateOf<List<JsonObject>>(emptyList())}; var stage by remember {mutableStateOf("installed")}; var status by remember {mutableStateOf("")}; var busy by remember {mutableStateOf(false)}; var title by remember {mutableStateOf("")}
    fun load(block: ()->List<JsonObject>, next:String) { if(!busy) scope.launch {busy=true;status="Loading...";try {rows=withContext(Dispatchers.IO){block()};stage=next;status=if(rows.isEmpty()) "No results" else ""} catch(e:Exception){status="Add-on request failed. Check URL and compatibility."} finally {busy=false} } }
    Text("Stremio Add-ons",style=MaterialTheme.typography.headlineSmall,color=blue)
    if(stage=="installed") {OutlinedTextField(input,{input=it},label={Text("HTTPS manifest.json URL")},modifier=Modifier.fillMaxWidth()); Button(enabled=!busy,onClick={val u=input.trim();scope.launch {busy=true;try {withContext(Dispatchers.IO){Addons.manifest(u)};urls=(urls+u).distinct();Addons.save(urls);input="";status="Installed"}catch(e:Exception){status="Invalid or unavailable manifest"}finally{busy=false}}}){Text("Install add-on")}}
    else TextButton(onClick={stage="installed";rows=emptyList()}){Text("Back to installed add-ons")}
    Text(status)
    LazyColumn { if(stage=="installed") items(urls){u->Tile(u){selected=u;load({Addons.rows(Addons.manifest(u),"catalogs")},"catalogs")}; TextButton(onClick={urls=urls-u;Addons.save(urls)}){Text("Remove")}} else items(rows){o-> val name=Addons.str(o,"name").ifBlank{Addons.str(o,"title")}.ifBlank{"Unnamed source"}; Tile(name){ when(stage){"catalogs"->load({Addons.rows(Addons.resource(selected,"catalog",Addons.str(o,"type"),Addons.str(o,"id")),"metas")},"metas");"metas"->{title=name;val type=Addons.str(o,"type");val id=Addons.str(o,"id");if(type=="series") load({Addons.rows(Addons.resource(selected,"meta",type,id).getAsJsonObject("meta"),"videos")},"episodes") else load({Addons.rows(Addons.resource(selected,"stream",type,id),"streams")},"streams")};"episodes"->load({Addons.rows(Addons.resource(selected,"stream","series",Addons.str(o,"id")),"streams")},"streams");"streams"->{val u=Addons.str(o,"url");if(u.startsWith("https://")||u.startsWith("http://")) play(title to u) else status="This stream type is not supported yet"} } } } }
}
