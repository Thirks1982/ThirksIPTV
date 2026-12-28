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
import kotlinx.coroutines.flow.update
import java.io.File

private val artworkChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)
private fun publishArtworkChange() {
    artworkChanges.update { it+1 }
}
private fun posterStore(ctx:Context)=PosterStore(ctx.noBackupFilesDir,ctx.cacheDir)
internal fun ownedFile(ctx:Context,key:String)=posterStore(ctx).owned(key)
internal fun sharedPoster(ctx:Context,key:String)=posterStore(ctx).shared(key)
private fun chosenFile(ctx:Context,key:String)=posterStore(ctx).cached(key)

@Composable internal fun selectedArtwork(key:String):MutableState<String?> {
    val ctx=LocalContext.current.applicationContext
    val state=remember(key) { mutableStateOf<String?>(null) }
    val revision by artworkChanges.collectAsState()
    LaunchedEffect(key,revision) {
        val file=withContext(Dispatchers.IO) {
            posterStore(ctx).resolve(key,System.currentTimeMillis(),aiKey(ctx).enabled)
        }
        state.value=file?.let { posterModelId(it,revision) }
    }
    return state
}

@Composable internal fun posterImageRequest(model:String):coil.request.ImageRequest {
    val ctx=LocalContext.current
    return remember(ctx,model) {
        val file=File(java.net.URI(model.substringBeforeLast('#')))
        coil.request.ImageRequest.Builder(ctx).data(file).memoryCacheKey(model).build()
    }
}

internal fun saveChoice(ctx:Context,key:String,bytes:ByteArray,manual:Boolean=true,shared:Boolean=false):String {
    val file=posterStore(ctx).save(key,bytes,manual,shared)
    publishArtworkChange()
    return posterModelId(file,artworkChanges.value)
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
    selected:MutableState<String?>?=null,review:Boolean=false,build:()->AiLookup) {
    val ctx=LocalContext.current.applicationContext
    val aiEnabled=aiKey(ctx).enabled && aiPrefs(ctx).getBoolean(task.name,false)
    val combat=task.combatArt && event!=null
    if(!aiEnabled && !combat) return
    val scope=rememberCoroutineScope()
    var open by remember(identity,task) { mutableStateOf(false) }
    var result by remember(identity,task) { mutableStateOf<AiOutcome?>(null) }
    var job by remember(identity,task) { mutableStateOf<Job?>(null) }
    var choices by remember(identity,task) { mutableStateOf(emptyList<AiPicture>()) }
    var busy by remember(identity,task) { mutableStateOf(false) }
    var stage by remember(identity,task) { mutableStateOf("") }
    var preview by remember(identity,task) { mutableStateOf<ByteArray?>(null) }
    var message by remember(identity,task) { mutableStateOf("") }
    fun close() { job?.cancel(); open=false; choices=emptyList(); preview=null; message="" }
    var frame by remember(preview) { mutableStateOf(PosterFrame()) }
    val sourceBytes=preview
    val rendered by key(sourceBytes) { produceState<Pair<PosterFrame,ByteArray>?>(null,sourceBytes,frame) {
        val requested=frame
        if(sourceBytes==null) { value=null; return@produceState }
        if(requested!=PosterFrame()) delay(110)
        try {
            value=requested to withContext(Dispatchers.Default) { requested.render(sourceBytes) }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { value=null; message="Cannot adjust this image · reset or choose another" }
    } }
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
                    if(combat && response.result?.source!=null && response.result.value==null)
                        AiLocal(ctx).rememberFree(query.key,response.result)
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
                if(task.artwork && answer.result?.value!=null && pictures.isEmpty())
                    result=answer.copy(status="Artwork could not be opened · the image may be unavailable or unsupported")
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { result=AiOutcome("Could not display results · check Google AI activity before retrying") }
            finally { busy=false }
        }
    }
    val label=if(review) "Review or choose artwork" else if(task.artwork) "Find better artwork" else "Find missing information"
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
            val local=AiLocal(ctx)
            val now=System.currentTimeMillis()
            val eventKey=aiEventKey(event,task)
            (local.freeBook().fresh(eventKey,now) ?: local.book().fresh(eventKey,now))
                ?.source?.takeIf { publicAiUrl(it) }
                ?: priorCombatPage(local.log(),task,event)
        } else null
    }
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if(open && uri!=null) {
            if(uri.scheme!="content" && uri.scheme!="file") {
                message="The picker returned an unsupported file location"
                return@rememberLauncherForActivityResult
            }
            busy=true
            stage="Checking selected poster"
            message=""
            job=scope.launch {
                try {
                    preview=withContext(Dispatchers.IO) {
                        val stream=ctx.contentResolver.openInputStream(uri)
                            ?: throw AiBlocked("Could not open the selected file")
                        val bytes=try { stream.limited(4000000) }
                            catch(e:IllegalArgumentException) { throw AiBlocked("Image exceeds the 4 MB limit") }
                        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                        if(bounds.outMimeType !in setOf("image/jpeg","image/png","image/webp"))
                            throw AiBlocked("Unsupported image format · choose JPEG, PNG or WebP")
                        if(!combatShape(bounds.outWidth,bounds.outHeight))
                            throw AiBlocked("Unsupported size · ${bounds.outWidth} × ${bounds.outHeight}. Choose an image at least 480 × 320 with a long edge of 600 or more.")
                        bounds.inJustDecodeBounds=false
                        bounds.inSampleSize=4
                        val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                            ?: throw AiBlocked("The selected image could not be decoded")
                        decoded.recycle()
                        bytes
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:AiBlocked) { preview=null; message=e.reason }
                catch(e:Exception) { preview=null; message="Could not read the selected image · choose the file again" }
                finally { busy=false }
            }
        }
    }
    if(open) AlertDialog(onDismissRequest={ close() },title={ Text(task.label) },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(combat) {
                if(aiEnabled) Text("Check free sources and preview a local banner first. Google can search for official posters and banners. It cannot generate an image here.")
                if(selected?.value!=null && preview==null) DetailCommand(enabled=!busy,onClick={
                    busy=true
                    stage="Opening saved poster"
                    job=scope.launch {
                        try {
                            preview=withContext(Dispatchers.IO) {
                                listOf(ownedFile(ctx,identity),sharedPoster(ctx,identity),chosenFile(ctx,identity))
                                    .first { it.isFile }.inputStream().limited(4000000)
                            }
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { message="Could not open saved poster" }
                        finally { busy=false }
                    }
                }) { Text("Adjust current poster") }
                if(selected?.value!=null && preview==null) DetailCommand(enabled=!busy,onClick={
                    busy=true
                    job=scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                for(file in listOf(chosenFile(ctx,identity),ownedFile(ctx,identity),posterStore(ctx).legacyOwned(identity),sharedPoster(ctx,identity)).distinct())
                                    check(!file.exists() || file.delete())
                            }
                            selected.value=null
                            publishArtworkChange()
                            close()
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { result=AiOutcome("Could not restore sports artwork") }
                        finally { busy=false }
                    }
                }) { Text("Restore original sports artwork") }
            } else Text("Checks free sources first. An unresolved lookup sends the public title and date to Google and may use shared credit.")
            if(aiEnabled && !review && (result==null || result?.canOverride==true)) Text(model.id+" · "+estimate)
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
                DetailCommand(enabled=!busy,onClick={
                    try { picker.launch("image/*") }
                    catch(e:android.content.ActivityNotFoundException) { message="No image picker installed on this device" }
                }) { Text("Choose poster from device") }
                if(page!=null && result?.result?.source!=page) {
                    Text("Previous event source · "+page)
                    val browser=androidx.compose.ui.platform.LocalUriHandler.current
                    DetailCommand(onClick={ runCatching { browser.openUri(page) } }) { Text("Open source") }
                }
                if(page!=null && preview==null) DetailCommand(enabled=!busy,onClick={
                    busy=true
                    stage="Checking source page for an image"
                    message=""
                    job=scope.launch {
                        try {
                            preview=withContext(Dispatchers.IO) { previewCombatPage(page) }
                            if(preview==null) message="Page loaded · no supported poster image passed the checks."
                        } catch(e:CancellationException) { throw e }
                        catch(e:AiBlocked) { message=e.reason }
                        catch(e:Exception) { message="Could not load source preview" }
                        finally { busy=false }
                    }
                }) { Text("Preview source image · free") }
                if(message.isNotEmpty()) Text(message)
                preview?.let { bytes ->
                    FlexibleFightImage(rendered?.second ?: bytes,"Event image preview",Modifier.fillMaxWidth(),320)
                    FrameControls(frame) { if(!busy) frame=it }
                    DetailCommand(enabled=!busy,onClick={ preview=null; message="" }) { Text("Discard edit") }
                    Text("Check the fighters and date. Save only if you have permission to use this image.")
                }
            }
            if(aiEnabled && preview==null && combat && !review && result?.status=="No ready-made poster or banner found" && !busy) {
                Text("Optional Google search for this event only. Sends public matchup, venue and date and may use shared credit.")
                Text(model.id+" · "+estimate)
                DetailCommand(onClick={ run(false) }) { Text("Search Google for event art") }
            }
            if(preview==null) choices.forEach { picture ->
                if(combat) FlexibleFightImage(picture.data,picture.source,Modifier.fillMaxWidth(),320)
                else AsyncImage(model=picture.data,contentDescription=picture.source,contentScale=ContentScale.Fit,
                    modifier=Modifier.fillMaxWidth().height(150.dp))
                Text(picture.source)
                if(combat) DetailCommand(enabled=!busy,onClick={ preview=picture.data }) { Text("Review and use artwork") }
                else DetailCommand(onClick={
                    busy=true
                    job=scope.launch {
                        try {
                            val saved=withContext(Dispatchers.IO) { saveChoice(ctx,identity,picture.data) }
                            selected?.value=saved
                            close()
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { result=AiOutcome("Could not save artwork") }
                        finally { busy=false }
                    }
                },enabled=!busy) { Text("Use this artwork") }
            }
        }
    },confirmButton={
        val override=result?.canOverride==true
        val image=rendered?.takeIf { it.first==frame && preview!=null }?.second
        if(!busy && image!=null) DetailCommand(onClick={
            busy=true
            stage="Saving poster"
            job=scope.launch {
                try {
                    val saved=withContext(Dispatchers.IO) { saveChoice(ctx,identity,image) }
                    selected?.value=saved
                    android.widget.Toast.makeText(ctx,"Poster saved on this device",android.widget.Toast.LENGTH_SHORT).show()
                    close()
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { message="Could not save artwork" }
                finally { busy=false }
            }
        }) { Text("I have permission · save poster") }
        else if(aiEnabled && !busy && preview==null && (result==null || override || result?.billing=="Stopped before Google · £0")) DetailCommand(onClick={ run(override,combat && !override) }) {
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

@Composable internal fun FlexibleFightImage(model:Any,label:String,modifier:Modifier,maxHeight:Int) {
    val screen=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val limit=minOf(maxHeight,(screen*(if(maxHeight<=240) .30f else .48f)).toInt()).coerceAtLeast(80)
    var ratio by remember(model) { mutableFloatStateOf(16f/9f) }
    Box(modifier.heightIn(max=limit.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
        AsyncImage(model=model,contentDescription=label,contentScale=ContentScale.Fit,
            modifier=Modifier.aspectRatio(ratio),onSuccess={ state ->
                val image=state.result.drawable
                if(image.intrinsicWidth>0 && image.intrinsicHeight>0)
                    ratio=image.intrinsicWidth.toFloat()/image.intrinsicHeight
            })
    }
}
