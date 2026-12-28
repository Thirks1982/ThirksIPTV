package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

@Composable internal fun UpcomingArtScan(task:AiTask,rows:List<SportEvent>) {
    val ctx=LocalContext.current.applicationContext
    if(!aiKey(ctx).enabled || !aiPrefs(ctx).getBoolean(task.name,false)) return
    val scope=rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(emptyList<SportEvent>()) }
    var unresolved by remember { mutableStateOf(emptyList<SportEvent>()) }
    var index by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf("") }
    var estimate by remember { mutableStateOf("") }
    var labels by remember { mutableStateOf(emptyMap<String,String>()) }
    val event=list.getOrNull(index)
    fun start(label:String,work:suspend ()->Unit) {
        if(job!=null) return
        status=label
        confirm=""
        job=scope.launch {
            try { withContext(Dispatchers.IO) { work() } }
            catch(e:CancellationException) { status="Stopped"; throw e }
            catch(e:Exception) { status=aiFailure(e,label) }
            finally { job=null }
        }
    }
    fun scan() {
        open=true
        list=emptyList()
        index=0
        unresolved=emptyList()
        labels=emptyMap()
        val snapshot=rows
        start("Checking upcoming events") {
            val now=System.currentTimeMillis()
            val events=snapshot.filter { it.kind==task.name.lowercase() && it.start>=now && it.phase!="post" }
                .distinctBy { combatKey(it) }.sortedBy { it.start }
            list=events
            val local=AiLocal(ctx)

            val pending=mutableListOf<SportEvent>()
            val reports=mutableMapOf<String,String>()
            for((i,e) in events.withIndex()) {
                currentCoroutineContext().ensureActive()
                if(CloudSync.playing || !local.enabled(task) || !aiKey(ctx).enabled) throw AiBlocked("Stopped · playback or disabled")
                status="Free checks · ${i+1} of ${events.size}"
                val key=combatKey(e)
                reports[key]=when {
                    ownedFile(ctx,key).isFile -> "Selected on this device"
                    !e.banner.isNullOrBlank() || !e.thumbnail.isNullOrBlank() || !e.poster.isNullOrBlank() -> "Existing artwork"
                    sharedPoster(ctx,key).isFile -> "Approved Dropbox artwork"
                    else -> {
                        val lookup=try { eventLookup(ctx,e,task) } catch(ex:AiBlocked) {
                            reports[key]=ex.reason
                            continue
                        }
                        val answer=AiEngine.resolve(ctx,lookup,freeOnly=true)
                        when {
                            answer.result?.value!=null -> "Free artwork available"
                            answer.result?.source!=null -> "Source ready for review"
                            answer.result!=null -> "Recent search · no match · open this event to retry"
                            answer.status=="No ready-made poster or banner found" -> {
                                pending+=e
                                "No ready-made poster"
                            }
                            else -> answer.status
                        }
                    }
                }
                if(i%2==1) delay(500)
            }
            labels=reports
            estimate=AiModel.SEARCH.holdDescription(local.book().rates)
            unresolved=pending.distinctBy { aiEventKey(it,task) }
            status="Checked ${events.size} · ${unresolved.size} ready for group search · £0"
        }
    }
    val batch=remember(unresolved) {
        var bytes=350
        unresolved.take(20).takeWhile {
            bytes+=combatSearchTitle(it).toByteArray().size+20
            bytes<=3500
        }
    }
    fun search(override:Boolean) {
        val targets=batch
        start("Searching for upcoming artwork") {
            val local=AiLocal(ctx)
            if(targets.any { ownedFile(ctx,combatKey(it)).exists() || sharedPoster(ctx,combatKey(it)).exists() }) {
                unresolved=unresolved.filterNot { ownedFile(ctx,combatKey(it)).exists() || sharedPoster(ctx,combatKey(it)).exists() }
                status="Excluded selected posters · review the updated group"
                return@start
            }
            if(targets.any { it.start<System.currentTimeMillis() }) {
                status="Event started · refresh free checks"
                return@start
            }
            val query=batchLookup(task,targets)
            val outcome=AiEngine.resolve(ctx,query,override=override) { status=it }
            if(outcome.canOverride) {
                status=outcome.status
                confirm="override"
                return@start
            }
            val result=outcome.result
            if(result==null) {
                status=outcome.status+" · "+outcome.billing
                return@start
            }
            val found=result.value?.let { aiJson.fromJson(it,com.google.gson.JsonObject::class.java) }
            var count=0
            val reports=labels.toMutableMap()
            for(e in targets) {
                val id=aiEventKey(e,task)
                val url=found?.field(id)?.takeIf { combatPageUrl(task,it) }
                if(url!=null) count++
                local.rememberFree(id,AiCached(result.time,result.expires,null,url))
                reports[combatKey(e)]=if(url==null) "No matching source" else "Source ready for review"
            }
            labels=reports
            unresolved=unresolved.drop(targets.size)
            index=list.indexOf(targets.first()).coerceAtLeast(0)
            status="$count sources for ${targets.size} events · "+outcome.billing
        }
    }
    DetailCommand(onClick={ if(list.isEmpty()) scan() else open=true }) { Text("Upcoming artwork · check and review") }
    if(!open) return
    AlertDialog(onDismissRequest={ if(job==null) { confirm=""; open=false } },title={ Text("Upcoming artwork") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(status)
            if(job!=null) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                DetailCommand(onClick={ scan() }) { Text("Refresh free checks") }
                DetailCommand(onClick={ start("Syncing approved posters") { status=transferPosters(ctx,task,list)
                    unresolved=unresolved.filterNot { sharedPoster(ctx,combatKey(it)).exists() }
                    labels=labels+list.filter { sharedPoster(ctx,combatKey(it)).exists() }.associate { combatKey(it) to "Approved Dropbox artwork" }
                } }) {
                    Text("Sync approved posters · Dropbox")
                }
                if(batch.isNotEmpty()) {
                    Text("One Gemini request for ${batch.size} of ${unresolved.size} unresolved events. Public matchups and dates only. Multiple searches may be billed.")
                    if(confirm=="paid" || confirm=="override") {
                        Text(estimate)
                        val prompt=remember(batch) { batchPrompt(batch) }
                        var showPrompt by remember(batch) { mutableStateOf(false) }
                        DetailCommand(onClick={ showPrompt=!showPrompt }) {
                            Text(if(showPrompt) "Hide prompt" else "Preview prompt · free")
                        }
                        if(showPrompt) Text(prompt)
                        DetailCommand(onClick={ search(confirm=="override") }) {
                            Text(if(confirm=="override") "Confirm one paid override" else "Confirm one group request")
                        }
                    } else DetailCommand(onClick={ confirm="paid" }) { Text("Review Google search cost") }
                }
                if(event!=null) androidx.compose.runtime.key(combatKey(event)) {
                    Text("${index+1} of ${list.size} · ${event.title} · ${aiDate(event)}")
                    val id=combatKey(event)
                    val selected=selectedArtwork(id)
                    val manual by produceState(false,selected.value) {
                        value=withContext(Dispatchers.IO) { ownedFile(ctx,id).isFile }
                    }
                    Text(if(manual) "Selected on this device" else labels[id].orEmpty())
                    selected.value?.let { FlexibleFightImage(posterImageRequest(it),event.title,Modifier.fillMaxWidth(),320) }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        DetailCommand(enabled=index>0,onClick={ confirm=""; index-- }) { Text("Previous") }
                        DetailCommand(enabled=index<list.lastIndex,onClick={ confirm=""; index++ }) { Text("Next") }
                    }
                    AiAction(task,id,event,selected,review=true) { eventLookup(ctx,event,task) }
                    LaunchedEffect(manual,id) {
                        if(manual && event in unresolved) {
                            unresolved=unresolved-event
                            confirm=""
                        }
                    }
                    if(manual && selected.value!=null) {
                        if(confirm=="share") {
                            Text("Confirm the event and permission to share this image across your devices. Replaces any shared choice for this event.")
                            DetailCommand(onClick={ start("Sharing poster") { status=transferPosters(ctx,task,list,event) } }) {
                                Text("Approve and share to Dropbox")
                            }
                        } else DetailCommand(onClick={ confirm="share" }) { Text("Share selected poster") }
                    }
                }
            }
        }
    },confirmButton={
        DetailCommand(onClick={ if(job==null) { confirm=""; open=false } else job?.cancel() }) { Text(if(job==null) "Close" else "Cancel") }
    })
}
