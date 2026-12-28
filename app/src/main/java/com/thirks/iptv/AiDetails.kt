package com.thirks.iptv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import java.io.File

private var artworkRevision by mutableIntStateOf(0)
private fun ownedFile(ctx:Context,key:String)=File(ctx.noBackupFilesDir,"combat-selected/"+aiDigest(key))
private fun chosenFile(ctx:Context,key:String)=File(ctx.cacheDir,"ai-selected/"+aiDigest(key))
@Composable internal fun selectedArtwork(key:String):MutableState<String?> {
    val ctx=LocalContext.current.applicationContext
    val state=remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key,artworkRevision) {
        if(!aiKey(ctx).enabled) return@LaunchedEffect
        val file=withContext(Dispatchers.IO) {
            ownedFile(ctx,key).takeIf { key.startsWith("event|") && it.isFile } ?:
            chosenFile(ctx,key).takeIf { it.isFile && System.currentTimeMillis()-it.lastModified() in 0..7*DAY_MS }
        }
        state.value=file?.let { it.toURI().toString()+"#"+artworkRevision }
    }
    return state
}
private fun saveChoice(ctx:Context,key:String,bytes:ByteArray,manual:Boolean=true):String {
    val path=if(manual && key.startsWith("event|")) ownedFile(ctx,key) else chosenFile(ctx,key)
    val dir=requireNotNull(path.parentFile)
    dir.mkdirs()
    val temp=File.createTempFile("choice",".part",dir)
    try {
        temp.writeBytes(bytes)
        check(temp.renameTo(path))
        dir.listFiles()?.filter { it!=path }?.sortedByDescending { it.lastModified() }?.drop(23)?.forEach { it.delete() }
    } finally { temp.delete() }
    artworkRevision++
    return path.toURI().toString()+"#"+artworkRevision
}

private data class AiPicture(val data:ByteArray,val source:String)
private suspend fun localBanner(ctx:Context,event:SportEvent):AiPicture {
    val bitmap=Bitmap.createBitmap(960,540,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    canvas.drawColor(0xff141a23.toInt())
    val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.color=0xff253040.toInt()
    canvas.drawRoundRect(RectF(20f,20f,940f,520f),32f,32f,paint)
    val bout=if(event.kind=="boxing") boxingBannerBouts(event).firstOrNull()
        else billedBouts(event).firstOrNull()
    val portraits=if(bout!=null && SportPolicy.read(ctx).allows(SportField.Faces,DB))
        listOf(bout.first to bout.firstImage,bout.second to bout.secondImage) else emptyList()
    var used=false
    for((index,pair) in portraits.withIndex()) {
        currentCoroutineContext().ensureActive()
        if(CloudSync.playing) break
        val (name,raw)=pair
        suspend fun portrait(url:String?)=url?.takeIf {
            publicAiUrl(it,setOf("www.thesportsdb.com","r2.thesportsdb.com"))
        }?.let { verifiedPicture(it,false,true) }
        val bytes=portrait(raw) ?: run {
            if(CloudSync.playing) return@run null
            val row=try { SportsMetadata.fighter(ctx,name,event.kind) }
                catch(e:CancellationException) { throw e } catch(e:Exception) { null }
            portrait(row?.field("strCutout")) ?: portrait(row?.field("strThumb"))
        } ?: continue
        val face=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=2 }) ?: continue
        val scale=minOf(310f/face.width,290f/face.height)
        val x=if(index==0) 242f else 718f
        val dx=face.width*scale/2
        canvas.drawBitmap(face,null,RectF(x-dx,335-face.height*scale,x+dx,335f),paint)
        face.recycle()
        used=true
    }
    paint.textAlign=Paint.Align.CENTER
    paint.color=0xffa7cfff.toInt()
    paint.textSize=32f
    canvas.drawText(event.kind.uppercase()+"  ·  "+aiDate(event),480f,if(used) 476f else 325f,paint)
    paint.color=0xffffffff.toInt()
    paint.textSize=52f
    paint.textSize*=minOf(1f,840f/paint.measureText(event.title))
    canvas.drawText(event.title,480f,if(used) 418f else 250f,paint)
    val bytes=java.io.ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.JPEG,92,bytes))
    bitmap.recycle()
    return AiPicture(bytes.toByteArray(),if(used) "Dark Glass · TheSportsDB portraits" else "Dark Glass · local title card")
}

@Composable internal fun AiAction(task:AiTask,identity:String,event:SportEvent?=null,
    selected:MutableState<String?>?=null,build:()->AiLookup) {
    val ctx=LocalContext.current.applicationContext
    if(!aiKey(ctx).enabled || !aiPrefs(ctx).getBoolean(task.name,false)) return
    val scope=rememberCoroutineScope()
    var open by remember(identity,task) { mutableStateOf(false) }
    var result by remember(identity,task) { mutableStateOf<AiOutcome?>(null) }
    var job by remember(identity,task) { mutableStateOf<Job?>(null) }
    var choices by remember(identity,task) { mutableStateOf(emptyList<AiPicture>()) }
    var busy by remember(identity,task) { mutableStateOf(false) }
    var stage by remember(identity,task) { mutableStateOf("") }
    fun close() { job?.cancel(); open=false; choices=emptyList() }
    val combat=task.artwork && event!=null
    fun run(override:Boolean,free:Boolean=false) {
        busy=true
        result=null
        stage="Checking lookup details"
        job=scope.launch {
            try {
                val (answer,pictures)=withContext(Dispatchers.IO) {
                    val started=System.currentTimeMillis()
                    val query=try { build() }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) {
                        val reason=(e as? AiBlocked)?.reason ?: "Could not prepare lookup"
                        val local=AiLocal(ctx)
                        local.append(AiActivity(started,task,local.device,true,"Manual lookup",reason,
                            System.currentTimeMillis()-started,null,null,0,null))
                        return@withContext AiOutcome(reason,billing="Stopped before Google · £0") to emptyList<AiPicture>()
                    }
                    val response=AiEngine.resolve(ctx,query,override=override,freeOnly=free) { stage=it }
                    stage="Preparing results"
                    val candidates=mutableListOf<AiPicture>()
                    if(task.artwork && !CloudSync.playing && aiKey(ctx).enabled && AiLocal(ctx).enabled(task)) {
                        response.result?.value?.split('|')?.take(3)?.forEach { url ->
                            verifiedPicture(url,event==null,combat=event!=null)?.let { candidates+=AiPicture(it,response.result.source.orEmpty()) }
                        }
                        if(event!=null && candidates.isEmpty() && free) candidates+=localBanner(ctx,event)
                    }
                    response to candidates
                }
                result=answer
                if(free || pictures.isNotEmpty()) choices=pictures
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { result=AiOutcome("Could not display results · check Google AI activity before retrying") }
            finally { busy=false }
        }
    }
    val label=if(task.artwork) "Find better artwork" else "Find missing information"
    DetailCommand(onClick={ result=null; open=true }) { Text(label) }
    if(!task.artwork) result?.result?.let { fact ->
        if(fact.value!=null) Text(fact.value+" · "+fact.source.orEmpty())
    }
    val model=if(event!=null) AiModel.SEARCH else AiModel.LIGHT
    val estimate by produceState<String>("",open,result,model) {
        if(open) value=withContext(Dispatchers.IO) { model.holdDescription(AiLocal(ctx).book().rates) }
    }
    val previous by produceState<String?>(null,open,identity,task) {
        value=if(open && combat && event!=null) withContext(Dispatchers.IO) {
            priorCombatPage(AiLocal(ctx).log(),task,event)
        } else null
    }
    if(open) AlertDialog(onDismissRequest={ close() },title={ Text(task.label) },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(combat) {
                Text("Check free sources and preview a local banner first. Google can search for official posters and banners. It cannot generate an image here.")
                if(selected?.value!=null) DetailCommand(enabled=!busy,onClick={
                    busy=true
                    job=scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                for(file in listOf(chosenFile(ctx,identity),ownedFile(ctx,identity)))
                                    check(!file.exists() || file.delete())
                            }
                            selected.value=null
                            artworkRevision++
                            close()
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { result=AiOutcome("Could not restore sports artwork") }
                        finally { busy=false }
                    }
                }) { Text("Restore original sports artwork") }
            } else Text("Checks free sources first. An unresolved lookup sends the public title and date to Google and may use shared credit.")
            if(result==null || result?.canOverride==true) Text(model.id+" · "+estimate)
            if(busy) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stage+"…")
            }
            result?.let { response ->
                Text(response.status)
                if(response.billing.isNotBlank()) Text(response.billing)
                if(!task.artwork) response.result?.value?.let { Text(it) }
                response.result?.source?.let { source ->
                    if(combat && response.result.value==null && (publicAiUrl(source) || ufcPost(source))) {
                        Text("Possible source only · artwork or reuse permission unverified")
                        val browser=androidx.compose.ui.platform.LocalUriHandler.current
                        DetailCommand(onClick={ runCatching { browser.openUri(source) } }) { Text("Open source") }
                    }
                    Text(source)
                }
            }
            val page=result?.result?.takeIf { it.value==null }?.source?.takeIf { publicAiUrl(it) } ?: previous
            if(combat) {
                var preview by remember(page) { mutableStateOf<ByteArray?>(null) }
                var message by remember(page) { mutableStateOf("") }
                var confirm by remember(page) { mutableStateOf(false) }
                val picker=androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.GetContent()
                ) { uri ->
                    if(uri?.scheme=="content") {
                        busy=true
                        stage="Checking selected poster"
                        confirm=false
                        message=""
                        job=scope.launch {
                            try {
                                preview=withContext(Dispatchers.IO) {
                                    val bytes=requireNotNull(ctx.contentResolver.openInputStream(uri)).limited(4000000)
                                    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                                    require(bounds.outMimeType in setOf("image/jpeg","image/png","image/webp"))
                                    require(combatShape(bounds.outWidth,bounds.outHeight))
                                    bounds.inJustDecodeBounds=false
                                    bounds.inSampleSize=4
                                    requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)).recycle()
                                    bytes
                                }
                            } catch(e:CancellationException) { throw e }
                            catch(e:Exception) { preview=null; message="Choose a portrait poster or wide banner under 4 MB · JPEG, PNG or WebP" }
                            finally { busy=false }
                        }
                    }
                }
                DetailCommand(enabled=!busy,onClick={
                    try { picker.launch("image/*") }
                    catch(e:android.content.ActivityNotFoundException) { message="No image picker installed on this device" }
                }) { Text("Choose poster from device") }
                if(page!=null && result?.result?.source!=page) Text("Previous event source · "+page)
                if(page!=null && preview==null) DetailCommand(enabled=!busy,onClick={
                    busy=true
                    stage="Checking source page for an image"
                    message=""
                    job=scope.launch {
                        try {
                            preview=withContext(Dispatchers.IO) { previewCombatPage(page) }
                            if(preview==null) message="No suitable preview available. The page may be unavailable or have no supported image."
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { message="Could not load source preview" }
                        finally { busy=false }
                    }
                }) { Text("Preview source image · free") }
                if(message.isNotEmpty()) Text(message)
                preview?.let { bytes ->
                    AsyncImage(model=bytes,contentDescription="Event image preview",contentScale=ContentScale.Fit,
                        modifier=Modifier.fillMaxWidth().height(240.dp))
                    Text("Preview · check the fighters, date and your permission to use this image.")
                    if(!confirm) DetailCommand(enabled=!busy,onClick={ confirm=true }) { Text("Review for local use") }
                    else {
                        Text("Only confirm if this is the correct event and you have permission. Saved on this device only.")
                        DetailCommand(enabled=!busy,onClick={
                            busy=true
                            job=scope.launch {
                                try {
                                    val saved=withContext(Dispatchers.IO) { saveChoice(ctx,identity,bytes) }
                                    selected?.value=saved
                                    close()
                                } catch(e:CancellationException) { throw e }
                                catch(e:Exception) { message="Could not save artwork" }
                                finally { busy=false }
                            }
                        }) { Text("I have permission · use this image") }
                    }
                }
            }
            if(combat && result?.status=="No ready-made poster or banner found" && !busy) {
                Text("Optional Google search for this event only. Sends public matchup, venue and date and may use shared credit.")
                Text(model.id+" · "+estimate)
                DetailCommand(onClick={ run(false) }) { Text("Search Google for event art") }
            }
            choices.forEach { picture ->
                AsyncImage(model=picture.data,contentDescription=picture.source,contentScale=ContentScale.Fit,
                    modifier=Modifier.fillMaxWidth().height(150.dp))
                Text(picture.source)
                DetailCommand(onClick={
                    busy=true
                    job=scope.launch {
                        try {
                            val saved=withContext(Dispatchers.IO) { saveChoice(ctx,identity,picture.data) }
                            selected?.value=saved
                            open=false
                            choices=emptyList()
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { result=AiOutcome("Could not save artwork") }
                        finally { busy=false }
                    }
                },enabled=!busy) { Text("Use this artwork") }
            }
        }
    },confirmButton={
        val override=result?.canOverride==true
        if(!busy && (result==null || override || result?.billing=="Stopped before Google · £0")) DetailCommand(onClick={ run(override,combat && !override) }) {
            Text(if(override) "Confirm one paid override" else if(result!=null) "Retry" else if(combat) "Preview free artwork" else "Check now")
        }
    },dismissButton={ DetailCommand(onClick={ close() }) { Text(if(busy) "Cancel" else "Close") } })
}

internal fun combatKey(event:SportEvent)="event|"+event.id+"|"+event.start
internal fun hasCombatPortraits(e:SportEvent)=!e.homeBadge.isNullOrBlank() || !e.awayBadge.isNullOrBlank() ||
    e.fights.orEmpty().any { !it.firstImage.isNullOrBlank() || !it.secondImage.isNullOrBlank() }

internal suspend fun fillBlankCard(ctx:Context,event:SportEvent,answer:AiOutcome) {
    if(hasCombatPortraits(event) || !event.poster.isNullOrBlank()) return
    val url=answer.result?.value ?: return
    val key=combatKey(event)
    if(ownedFile(ctx,key).exists() || chosenFile(ctx,key).exists()) return
    val bytes=verifiedPicture(url,false,combat=true) ?: return
    currentCoroutineContext().ensureActive()
    if(!chosenFile(ctx,key).exists()) saveChoice(ctx,key,bytes,manual=false)
}
internal fun upcomingArt(rows:List<SportEvent>,task:AiTask,now:Long)=rows.filter {
    it.kind==task.name.lowercase() && it.start>=now && it.phase!="post" &&
        listOf(it.banner,it.thumbnail).all { url -> url.isNullOrBlank() }
}.distinctBy { aiEventKey(it,task) }.sortedWith(compareBy<SportEvent> { hasCombatPortraits(it) }.thenBy { it.start })

@Composable internal fun UpcomingArtScan(task:AiTask,rows:List<SportEvent>) {
    val ctx=LocalContext.current.applicationContext
    if(!aiKey(ctx).enabled || !aiPrefs(ctx).getBoolean(task.name,false)) return
    val scope=rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    Column {
        DetailCommand(onClick={
            if(job!=null) job?.cancel() else job=scope.launch {
                try {
                    status="Checking upcoming events…"
                    withContext(Dispatchers.IO) {
                        val targets=upcomingArt(rows,task,System.currentTimeMillis())
                        var found=0
                        var failed=0
                        val local=AiLocal(ctx)
                        for((index,e) in targets.withIndex()) {
                            ensureActive()
                            if(CloudSync.playing || !local.enabled(task) || !aiKey(ctx).enabled) {
                                status="Stopped · playback or feature disabled"
                                return@withContext
                            }
                            status="Checking ${index+1} of ${targets.size} · $found found"
                            val lookup=try { eventLookup(ctx,e,task) } catch(error:AiBlocked) {
                                local.append(AiActivity(System.currentTimeMillis(),task,local.device,true,"Upcoming artwork",
                                    error.reason,0,null,null,0,null))
                                failed++
                                continue
                            }
                            val answer=AiEngine.resolve(ctx,lookup,freeOnly=true)
                            if(answer.result?.value!=null) {
                                found++
                                fillBlankCard(ctx,e,answer)
                            }
                            else if(answer.status.startsWith("Failed")) failed++
                            if(index%2==1) delay(1000)
                        }
                        status="Checked ${targets.size} · $found found · $failed failed · £0. Open details to review artwork."
                    }
                } catch(e:CancellationException) { status="Scan stopped"; throw e }
                catch(e:Exception) { status="Scan stopped · check Google AI activity" }
                finally { job=null }
            }
        }) { Text(if(job==null) "Check upcoming artwork · free" else "Cancel artwork scan") }
        if(status.isNotEmpty()) Text(status)
    }
}
