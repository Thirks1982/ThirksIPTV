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

private fun chosenFile(ctx:Context,key:String)=File(ctx.cacheDir,"ai-selected/"+aiDigest(key))
@Composable internal fun selectedArtwork(key:String):MutableState<String?> {
    val ctx=LocalContext.current.applicationContext
    val state=remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key) {
        if(!aiKey(ctx).enabled) return@LaunchedEffect
        val file=withContext(Dispatchers.IO) {
            chosenFile(ctx,key).takeIf { it.isFile && System.currentTimeMillis()-it.lastModified() in 0..7*DAY_MS }
        }
        if(state.value==null) state.value=file?.toURI()?.toString()
    }
    return state
}
private fun saveChoice(ctx:Context,key:String,bytes:ByteArray):String {
    val path=chosenFile(ctx,key)
    val dir=requireNotNull(path.parentFile)
    dir.mkdirs()
    val temp=File.createTempFile("choice",".part",dir)
    try {
        temp.writeBytes(bytes)
        check(temp.renameTo(path))
        dir.listFiles()?.filter { it!=path }?.sortedByDescending { it.lastModified() }?.drop(23)?.forEach { it.delete() }
    } finally { temp.delete() }
    return path.toURI().toString()
}

private data class AiPicture(val data:ByteArray,val source:String)
private suspend fun localBanner(ctx:Context,event:SportEvent):AiPicture {
    val bitmap=Bitmap.createBitmap(960,540,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    canvas.drawColor(0xff141a23.toInt())
    val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.color=0xff253040.toInt()
    canvas.drawRoundRect(RectF(20f,20f,940f,520f),32f,32f,paint)
    val bout=event.fights?.firstOrNull()
    val portraits=if(SportPolicy.read(ctx).allows(SportField.Faces,DB))
        listOf(bout?.firstImage,bout?.secondImage) else emptyList()
    var used=false
    for((index,raw) in portraits.withIndex()) {
        if(raw==null || !publicAiUrl(raw,setOf("www.thesportsdb.com","r2.thesportsdb.com"))) continue
        val bytes=verifiedPicture(raw,false,true) ?: continue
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
    fun close() { job?.cancel(); open=false; choices=emptyList() }
    fun run(override:Boolean) {
        busy=true
        result=null
        job=scope.launch {
            try {
                val (answer,pictures)=withContext(Dispatchers.IO) {
                    val query=build()
                    val response=AiEngine.resolve(ctx,query,override=override)
                    val candidates=mutableListOf<AiPicture>()
                    if(task.artwork && !CloudSync.playing && aiKey(ctx).enabled && AiLocal(ctx).enabled(task)) {
                        response.result?.value?.split('|')?.take(3)?.forEach { url ->
                            verifiedPicture(url,event==null)?.let { candidates+=AiPicture(it,response.result.source.orEmpty()) }
                        }
                        if(event!=null) candidates+=localBanner(ctx,event)
                    }
                    response to candidates
                }
                result=answer
                choices=pictures
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { result=AiOutcome("Unavailable · check public title, date, source and TMDB configuration") }
            finally { busy=false }
        }
    }
    val label=if(task.artwork) "Find better artwork" else "Find missing information"
    DetailCommand(onClick={ result=null; open=true }) { Text(label) }
    if(!task.artwork) result?.result?.let { fact ->
        if(fact.value!=null) Text(fact.value+" · "+fact.source.orEmpty())
    }
    val model=if(event!=null) AiModel.SEARCH else AiModel.LIGHT
    val estimate by produceState<Long?>(null,open,result) {
        if(open) value=withContext(Dispatchers.IO) { model.reservation(AiLocal(ctx).book().rates) }
    }
    if(open) AlertDialog(onDismissRequest={ close() },title={ Text(task.label) },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Checks free sources first. An unresolved lookup sends the public title and date to Google and may use shared credit.")
            Text("Estimated reservation "+pounds(estimate)+" · "+model.id+". Actual charges can differ.")
            if(busy) Text("Checking…")
            result?.let { response ->
                Text(response.status)
                if(response.status=="Monthly budget") Text("This request would exceed £0.50 this month. Confirm only to override the monthly limit for this request.")
                if(!task.artwork) response.result?.value?.let { Text(it) }
                response.result?.source?.let { Text(it) }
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
        val override=result?.status=="Monthly budget"
        if(!busy && (result==null || override)) DetailCommand(onClick={ run(override) }) {
            Text(if(override) "Confirm one paid override" else "Check now")
        }
    },dismissButton={ DetailCommand(onClick={ close() }) { Text(if(busy) "Cancel" else "Close") } })
}
