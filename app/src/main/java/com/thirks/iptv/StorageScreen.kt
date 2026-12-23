package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class StorageUsage(val artwork:Long=0,val video:Long=0,val epg:Long=0,val catalogue:Long=0,val sports:Long=0,val free:Long=0)
private fun directoryBytes(file:File):Long = if(file.isDirectory) file.walkTopDown().filter{it.isFile}.sumOf{it.length()} else file.length()
private fun usage(ctx:Context)=StorageUsage(
    directoryBytes(File(ctx.cacheDir,"image_cache")),
    directoryBytes(File(ctx.cacheDir,"video_cache")),
    Epg.storageBytes(),Store.storageBytes(ctx),
    ctx.filesDir.listFiles().orEmpty().filter{it.name.startsWith("sports") && it.name.endsWith(".json") || it.name.startsWith("fixtures_v") && it.name.endsWith(".json")}.sumOf{it.length()}+
    ctx.cacheDir.listFiles().orEmpty().filter{it.name.startsWith("match_v") && it.name.endsWith(".json")}.sumOf{it.length()},
    ctx.filesDir.usableSpace
)
internal fun formatBytes(n:Long):String=when {
    n>=1073741824L -> String.format(Locale.UK,"%.2f GB",n/1073741824.0)
    n>=1048576L -> String.format(Locale.UK,"%.1f MB",n/1048576.0)
    n>=1024 -> String.format(Locale.UK,"%.1f KB",n/1024.0)
    else -> "$n B"
}
@Composable fun StorageScreen(canClearVideo:Boolean,externalBusy:Boolean,startupMs:Long,videoEnabled:Boolean) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val prefs=remember{ctx.getSharedPreferences("storage_limits",0)}
    var imageMb by remember{mutableStateOf(prefs.getInt("image_mb",250))}
    var videoMb by remember{mutableStateOf(prefs.getInt("video_mb",1024))}
    var data by remember{mutableStateOf<StorageUsage?>(null)}
    var busy by remember{mutableStateOf(false)}
    var note by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf("")}
    fun refresh() { scope.launch { data=withContext(Dispatchers.IO){usage(ctx)} } }
    LaunchedEffect(Unit){data=withContext(Dispatchers.IO){usage(ctx)}}
    Text("Storage & cache",style=MaterialTheme.typography.titleLarge,color=Theme.accent)
    Text("Manage downloaded artwork and optional video cache. Your provider, favourites, watchlist, viewing history and resume positions are preserved.",color=Color.LightGray)
    data?.let{ d ->
        listOf("Artwork cache" to d.artwork,"Video cache" to d.video,"Programme guide (including backup)" to d.epg,"Catalogue (including settings and backup)" to d.catalogue,"Sports data and match details" to d.sports,"Free device storage" to d.free).forEach { (name,bytes) ->
            Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){Text(name,Modifier.weight(1f));Text(formatBytes(bytes),color=Theme.accent)}
        }
    } ?: Text("Calculating storage…")
    Text("Heap used: "+formatBytes(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())+" / "+formatBytes(Runtime.getRuntime().maxMemory()))
    Text("Startup local cache ready: $startupMs ms",color=Color.LightGray)
    Text(HomeDiagnostics.describe(),color=Color.LightGray)
    OutlinedButton(onClick={refresh()},enabled=!busy){Text("Refresh storage usage")}
    HorizontalDivider()
    Text("Artwork disk cache limit",color=Theme.accent)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf(100,250,500,1000).forEach{mb->FilterChip(selected=imageMb==mb,onClick={imageMb=mb;prefs.edit().putInt("image_mb",mb).apply();note="Artwork limit saved. Fully restart app to apply."},label={Text("$mb MB")},enabled=!busy)}
    }
    Text("Video disk cache: "+(if(videoEnabled) "Enabled (movies and episodes only)" else "Disabled (normal RAM buffering still active)"),color=Theme.accent)
    Text("Opening Storage does not clear cached video. Android may reclaim cache files when storage is low.",color=Color.LightGray)
    Text("Video disk cache limit",color=Theme.accent)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf(256,512,1024,2048,4096).forEach{mb->FilterChip(selected=videoMb==mb,onClick={videoMb=mb;prefs.edit().putInt("video_mb",mb).apply();note="Video limit saved. Fully restart app to apply."},label={Text(if(mb>=1024) "${mb/1024} GB" else "$mb MB")},enabled=!busy)}
    }
    Text("Limits apply after fully restarting the app. Video caching remains optional in Playback settings.",color=Color.LightGray)
    HorizontalDivider()
    OutlinedButton(onClick={confirm="Artwork"},enabled=!busy && !externalBusy){Text("Clear artwork cache")}
    OutlinedButton(onClick={confirm="Video"},enabled=!busy && canClearVideo){Text("Clear video cache")}
    if(!canClearVideo) Text("Close playback before clearing video cache.",color=Color.LightGray)
    if(note.isNotBlank()) Text(note,color=Theme.accent)
    if(confirm.isNotBlank()) AlertDialog(onDismissRequest={confirm=""},title={Text("Clear ${confirm.lowercase()} cache?")},text={Text("Cached downloads will be removed and can be downloaded again. Your personal library and settings are not affected.")},confirmButton={
        TextButton(onClick={
            val target=confirm;confirm=""
            if(target=="Video" && !canClearVideo)return@TextButton
            scope.launch{
                busy=true
                try{
                    withContext(Dispatchers.IO){
                        if(target=="Video") PlayerMemory.clearDisk(ctx)
                        else {val loader=coil.Coil.imageLoader(ctx);loader.memoryCache?.clear();loader.diskCache?.clear()}
                    }
                    data=withContext(Dispatchers.IO){usage(ctx)}
                    note="$target cache cleared."
                }catch(e:Exception){note="Unable to clear cache. Close playback and try again."}finally{busy=false}
            }
        }){Text("Clear")}
    },dismissButton={TextButton(onClick={confirm=""}){Text("Cancel")}})
}
