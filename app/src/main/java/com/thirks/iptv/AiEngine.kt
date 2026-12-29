package com.thirks.iptv

import android.content.Context
import com.google.gson.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal val aiJson=Gson()
internal fun aiKey(ctx:Context)=LocalApiKey(ctx,"gemini_local","thirks.gemini.key.v1")
internal fun aiPrefs(ctx:Context)=ctx.getSharedPreferences("ai_options_v1",0)
internal data class AiActivity(val time:Long,val task:AiTask,val device:String,val manual:Boolean,
    val reason:String,val status:String,val duration:Long,val model:AiModel?,val usage:AiMeter?,
    val cost:Long?,val citation:String?,val exchange:AiExchange?=null)
internal class AiLocal(ctx:Context) {
    private val prefs=aiPrefs(ctx)
    val device=prefs.getString("device",null) ?: UUID.randomUUID().toString().take(8).also {
        check(prefs.edit().putString("device",it).commit())
    }
    fun enabled(task:AiTask)=prefs.getBoolean(task.name,false)
    fun hasSnapshot()=prefs.contains("snapshot")
    fun book()=prefs.getString("snapshot",null)?.let { aiJson.fromJson(it,AiBook::class.java) } ?: AiBook()
    fun save(book:AiBook) { check(prefs.edit().putString("snapshot",aiJson.toJson(book)).commit()) }
    fun freeBook()=prefs.getString("free",null)?.let { aiJson.fromJson(it,AiBook::class.java) } ?: AiBook()
    fun rememberFree(key:String,entry:AiCached) {
        val free=freeBook()
        free.put(key,entry,System.currentTimeMillis())
        prefs.edit().putString("free",aiJson.toJson(free)).apply()
    }
    fun log()=aiJson.fromJson(prefs.getString("log","[]"),Array<AiActivity>::class.java).toList()
    fun append(entry:AiActivity)=synchronized(lock) {
        var count=0
        val rows=(listOf(entry)+log().take(149)).map { row ->
            val details=row.exchange
            if(details?.json!=null && ++count>8) row.copy(exchange=details.copy(json=null)) else row
        }
        prefs.edit().putString("log",aiJson.toJson(rows)).commit()
    }
    fun clear()=synchronized(lock) { SessionReplies.clear(); prefs.edit().remove("log").commit() }
    companion object { private val lock=Any() }
}

internal interface AiStorage {
    fun read():Pair<String,AiBook>
    fun write(revision:String?,book:AiBook)
}

internal fun transactAi(storage:AiStorage,last:AiBook,create:Boolean=false,change:((AiBook)->Unit)?=null):AiBook {
    val (rev,book)=if(create) null to AiBook() else storage.read()
    if(!last.ledger.all { book.ledger[it.key]==it.value }) throw AiBlocked("Ledger history differs · check the Dropbox account and latest revision")
    if(!last.holds.all { book.holds[it.key]==it.value || it.key in book.ledger }) throw AiBlocked("Missing reservation · reconcile the latest Dropbox revision")
    require(book.ledger.all { it.key==it.value.id } && book.cache.size<=128)
    if(change!=null || create) {
        change?.invoke(book)
        storage.write(rev,book)
    }
    return book
}

internal fun aiFailure(e:Exception,step:String):String=when(e) {
    is CancellationException -> throw e
    is AiBlocked -> e.reason
    is SyncConflict -> "Dropbox revision conflict · sync again before retrying"
    is CloudFailure -> e.safe
    is java.io.InterruptedIOException -> "$step · timed out"
    is java.io.IOException -> "$step · network or storage unavailable"
    else -> "$step · failed"
}

internal fun aiPass(linked:Boolean,read:()->String?):String {
    if(!linked) throw AiBlocked("Link Dropbox in Settings → Dropbox Sync & Backup on this device")
    val pass=try { read() } catch(e:Exception) {
        throw AiBlocked("Cannot read the saved passphrase · unlock an existing Dropbox backup on this device")
    }
    return pass ?: throw AiBlocked("No saved passphrase · use Dropbox Sync & Backup to make or unlock a backup on this device")
}

internal class AiRemote(ctx:Context):AiStorage {
    private val dropbox=Dropbox(ctx)
    private val pass=aiPass(dropbox.linked) { DevicePassphrase(ctx).read() }
    private val local=AiLocal(ctx)
    private var previous:Snapshot?=null
    override fun read():Pair<String,AiBook> {
        val revision=dropbox.aiMetadata()
        previous=revision
        val bytes=try { dropbox.download(revision) }
        catch(e:Exception) { throw AiBlocked(aiFailure(e,"Dropbox AI download")) }
        val archive=try { Backup.open(bytes,pass) }
        catch(e:Exception) { throw AiBlocked("Cannot unlock AI document · verify the original passphrase and Dropbox account. Do not recreate it.") }
        val entry=archive.entries.singleOrNull()
        if(entry==null || entry.store!="ai" || entry.key!="v1") throw AiBlocked("Unsupported AI document · no changes made")
        return revision.rev to aiJson.fromJson(entry.values.single(),AiBook::class.java)
    }
    override fun write(revision:String?,book:AiBook) {
        val archive=Archive(listOf(Entry(Part.UI,"ai","v1",listOf(aiJson.toJson(book)))))
        val bytes=Backup.seal(archive,pass)
        check(!CloudSync.playing && previous?.rev==revision)
        try { dropbox.writeAi(bytes,previous) }
        catch(e:SyncConflict) {
            if(previous==null) throw AiBlocked("AI document already exists or changed · use Sync AI data now")
            throw e
        }
        catch(e:Exception) { throw AiBlocked(aiFailure(e,"Dropbox AI upload or verification")+" · sync before repeating changes") }
    }
    fun update(create:Boolean=false,change:((AiBook)->Unit)?=null):AiBook {
        if(CloudSync.playing) throw AiBlocked("Stop playback before syncing AI data")
        if(create && local.hasSnapshot()) throw AiBlocked("This device already synced AI data · use Sync AI data now. Do not replace the ledger.")
        return transactAi(this,local.book(),create,change).also(local::save)
    }
}

internal data class AiReply(val meter:AiMeter?,val result:JsonObject?,val sources:List<String>,val suggestions:String?,val finish:String?=null,val json:String?=null)
internal object AiRest {
    fun parse(body:String,model:AiModel):AiReply {
        val root=JsonParser.parseString(body).asJsonObject
        val candidate=root.getAsJsonArray("candidates")?.singleOrNull()?.asJsonObject
        val grounding=candidate?.getAsJsonObject("groundingMetadata")
        val meter=runCatching {
            val u=root.getAsJsonObject("usageMetadata")
            fun count(name:String)=u.get(name)?.toString()?.toIntOrNull()?.takeIf { it in 0..1000000 }
            val input=requireNotNull(count("promptTokenCount"))
            val output=requireNotNull(count("candidatesTokenCount"))
            val total=count("totalTokenCount")
            val thoughts=count("thoughtsTokenCount") ?: if(total==input+output) 0 else null
            val queries=if(model==AiModel.LIGHT) 0 else grounding?.getAsJsonArray("webSearchQueries")?.size()
            AiMeter(input,output,thoughts,queries)
        }.getOrNull()
        val sources=grounding?.getAsJsonArray("groundingChunks")?.mapNotNull {
            it.asJsonObject.getAsJsonObject("web")?.get("uri")?.asString
        }.orEmpty()
        val result=runCatching {
            require(candidate?.get("finishReason")?.asString=="STOP")
            val text=candidate!!.getAsJsonObject("content").getAsJsonArray("parts")
                .filter { it.asJsonObject["thought"]?.asBoolean!=true }.single().asJsonObject["text"].asString
            JsonParser.parseString(text.trim().removePrefix("```json").removeSuffix("```")).asJsonObject
        }.getOrNull()
        return AiReply(meter,result,sources,grounding?.getAsJsonObject("searchEntryPoint")?.get("renderedContent")?.asString,
            candidate?.field("finishReason")?.takeIf { it in setOf("STOP","MAX_TOKENS","SAFETY","RECITATION","OTHER","BLOCKLIST","PROHIBITED_CONTENT","MALFORMED_FUNCTION_CALL") },responseJson(root))
    }
    const val GENERATION_SECONDS=90L

    internal suspend fun send(req:Request):String=suspendCancellableCoroutine { continuation ->
        val client=SharedHttp.client().newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        // The inherited 10 s socket read can end a grounded search before the call deadline.
        if(req.method=="POST") client.readTimeout(GENERATION_SECONDS,TimeUnit.SECONDS)
            .callTimeout(GENERATION_SECONDS,TimeUnit.SECONDS)
        else client.callTimeout(35,TimeUnit.SECONDS)
        val call=client.build().newCall(req)
        continuation.invokeOnCancellation { SharedHttp.cleanup.execute(call::cancel) }
        call.enqueue(object:Callback {
            override fun onFailure(call:Call,e:java.io.IOException)=continuation.resumeWithException(e)
            override fun onResponse(call:Call,response:Response) {
                val data=runCatching { response.use {
                    if(it.code!=200) throw AiBlocked("Google HTTP "+it.code)
                    it.body!!.byteStream().limited(512*1024).toString(Charsets.UTF_8)
                } }
                continuation.resumeWith(data)
            }
        })
    }
    private fun request(key:String,model:AiModel,suffix:String="")=requireNotNull(GeminiApi.request(true,key))
        .newBuilder().url("https://generativelanguage.googleapis.com/v1beta/models/"+model.id+suffix)
    suspend fun available(key:String,model:AiModel) {
        val info=JsonParser.parseString(send(request(key,model).build())).asJsonObject
        if(info.field("name")!="models/"+model.id ||
            info.getAsJsonArray("supportedGenerationMethods")?.any { it.asString=="generateContent" }!=true)
            throw AiBlocked(model.id+" · generateContent unavailable for this key")
    }
    suspend fun generate(key:String,model:AiModel,prompt:String,sessionId:String):AiReply {
        require(prompt.toByteArray().size<=3500)
        val data=mutableMapOf<String,Any>("contents" to listOf(mapOf("parts" to listOf(mapOf("text" to prompt)))),
            "generationConfig" to mapOf("maxOutputTokens" to 2048,"responseMimeType" to "application/json",
                "thinkingConfig" to mapOf("thinkingLevel" to AI_THINKING)))
        if(model==AiModel.SEARCH) data["tools"]=listOf(mapOf("google_search" to emptyMap<String,String>()))
        val body=object:RequestBody() {
            override fun contentType()="application/json".toMediaType()
            override fun isOneShot()=true
            override fun writeTo(sink:BufferedSink) { sink.writeUtf8(aiJson.toJson(data)) }
        }
        val response=send(request(key,model,":generateContent").post(body).build())
        SessionReplies.keep(sessionId,response,key)
        return parse(response,model)
    }
}

internal data class AiLookup(val task:AiTask,val key:String,val prompt:String,val model:AiModel,
    val free:suspend ()->AiCached?,val validate:suspend (AiReply)->AiCached?,val groupKeys:List<String> = emptyList())
internal data class AiOutcome(val status:String,val result:AiCached?=null,val billing:String="",val canOverride:Boolean=false)
internal suspend fun resolveLocal(enabled:Boolean,lookup:AiLookup,local:AiCached?):AiOutcome? {
    if(!enabled) throw AiBlocked("Skipped · disabled")
    if(local!=null) return AiOutcome("Local cache",local)
    return lookup.free()?.let { AiOutcome("Free source",it) }
}

internal fun AiReply.reportedMissing():Boolean {
    val data=result ?: return false
    return finish=="STOP" && data.keySet()==setOf("missing") && data["missing"].toString()=="true"
}

internal fun lookupOutcome(reply:AiReply,validated:AiCached?,cost:Long?,task:AiTask?=null):String {
    val result=when {
        validated?.value!=null -> "Verified"
        validated?.source!=null -> "Source only · no reusable artwork verified"
        reply.reportedMissing() -> "No matching result"
        reply.result==null -> "Unreadable response"
        reply.result.field("source").isBlank() && !reply.result.has("id") -> "No source supplied"
        task?.combatArt==true -> "Rejected · check event identity, date or permitted source"
        reply.sources.isEmpty() && reply.result.has("source") -> "No Google citation to verify the source"
        else -> "Rejected · insufficient evidence"
    }
    return if(cost==null) "$result · cost unknown" else result
}

internal object AiEngine {
    val lock=Mutex()
    @Volatile private var active:Job?=null
    fun stopForPlayback() { active?.cancel() }
    private val pending=mutableSetOf<String>()
    suspend fun resolve(ctx:Context,q:AiLookup,manual:Boolean=true,override:Boolean=false,freeOnly:Boolean=false,retryMiss:Boolean=false,stage:(String)->Unit={})=withContext(Dispatchers.IO) {
        val local=AiLocal(ctx)
        val start=System.currentTimeMillis()
        var model:AiModel?=null
        var meter:AiMeter?=null
        var exchange:AiExchange?=null
        var cost:Long?=0
        var outcome=AiOutcome("Cancelled")
        var step="Opening local AI data"
        fun progress(label:String) { step=label; stage(label) }
        val owner=synchronized(pending) { pending.add(q.key) }
        try {
            outcome=lock.withLock {
                active=currentCoroutineContext().job
                val credentials=aiKey(ctx)
                fun allowed() {
                    if(!credentials.enabled || !local.enabled(q.task)) throw AiBlocked("Skipped · disabled")
                    if(CloudSync.playing) throw AiBlocked("Skipped · playback")
                }
                allowed()
                if(!owner) throw AiBlocked("Skipped · duplicate")
                val now=System.currentTimeMillis()
                val retry=manual && !freeOnly && q.task.combatArt && q.groupKeys.isEmpty() && retryMiss
                val cached=local.freeBook().fresh(q.key,now).forLookup(retry)
                    ?: local.book().fresh(q.key,now).forLookup(retry)
                progress("Checking local cache and free sources")
                resolveLocal(credentials.enabled && local.enabled(q.task),q,cached)?.let {
                    if(cached==null && it.result!=null) local.rememberFree(q.key,it.result)
                    return@withLock it
                }
                ensureActive()
                allowed()
                if(freeOnly) return@withLock AiOutcome("No ready-made poster or banner found")
                progress("Checking shared Dropbox cache")
                val remote=AiRemote(ctx)
                val book=remote.update()
                book.fresh(q.key,System.currentTimeMillis()).forLookup(retry)?.let { return@withLock AiOutcome("Shared cache",it) }
                if(q.groupKeys.any { book.fresh(it,System.currentTimeMillis())!=null })
                    throw AiBlocked("New shared results · refresh free checks before searching")
                if(!manual && !AUTOMATIC_PAID_ACCEPTED) throw AiBlocked("Skipped · automatic lock")
                // Avoid a Google request at all when the current snapshot already blocks payment.
                book.reserve(q.key,local.device,q.task,q.model,System.currentTimeMillis(),manual,override,retry)
                progress("Reading encrypted Gemini key")
                val key=credentials.read()
                progress("Checking Google model access")
                AiRest.available(key,q.model)
                ensureActive()
                allowed()
                lateinit var hold:AiHold
                progress("Reserving shared credit")
                val reserved=remote.update { current ->
                    if(q.groupKeys.any { current.fresh(it,System.currentTimeMillis())!=null })
                        throw AiBlocked("Shared results changed · refresh free checks")
                    hold=current.reserve(q.key,local.device,q.task,q.model,System.currentTimeMillis(),manual,override,retry)
                }
                lateinit var reply:AiReply
                var validated:AiCached?=null
                try {
                    ensureActive()
                    allowed()
                    require(credentials.read()==key && System.currentTimeMillis() in hold.start until hold.end-TimeUnit.SECONDS.toMillis(AiRest.GENERATION_SECONDS+15))
                    val sessionId=UUID.randomUUID().toString()
                    exchange=AiExchange(safePrompt(q.prompt),AI_THINKING,reserved.rates,hold.estimate,sessionId=sessionId)
                    model=q.model
                    cost=null
                    progress("Waiting for Google AI · up to ${AiRest.GENERATION_SECONDS}s · no automatic retry")
                    reply=AiRest.generate(key,q.model,q.prompt,sessionId)
                    meter=reply.meter
                    cost=meter?.cost(q.model,reserved.rates)
                    exchange=exchange?.received(reply,q.model)
                    allowed()
                    progress("Checking sources and evidence")
                    validated=q.validate(reply)
                    if(retry) validated?.let { local.rememberFree(q.key,it) }
                } finally {
                    if(cost!=null) remote.update { current ->
                        check(current.rates==reserved.rates && current.holds[hold.id]==hold)
                        val now=System.currentTimeMillis()
                        current.settle(hold,meter ?: AiMeter(0,0,0,0),now)
                        validated?.takeIf { now<hold.end && it.expires>now }?.let { result ->
                            current.put(q.key,result,now)
                            if(q.groupKeys.isNotEmpty()) {
                                val found=result.value?.let { aiJson.fromJson(it,JsonObject::class.java) }
                                for(id in q.groupKeys) current.put(id,AiCached(result.time,result.expires,null,
                                    found?.field(id)?.takeIf { combatPageUrl(q.task,it) }),now)
                            }
                        }
                    }
                }
                AiOutcome(if(q.groupKeys.isNotEmpty()) (if(validated==null) "No readable group result" else "Group search · ${q.groupKeys.size} events") else lookupOutcome(reply,validated,cost,q.task),validated)
            }
        } catch(e:CancellationException) { throw e }
        catch(e:AiBlocked) { outcome=AiOutcome(e.reason,canOverride=e.canOverride) }
        catch(e:SyncConflict) { outcome=AiOutcome("Dropbox conflict · stopped") }
        catch(e:Exception) { outcome=AiOutcome(aiFailure(e,step)) }
        finally {
            if(owner) synchronized(pending) { pending.remove(q.key) }
            local.append(AiActivity(start,q.task,local.device,manual,if(q.groupKeys.isNotEmpty()) "Upcoming artwork · ${q.groupKeys.size}"+(if(override) " · override" else "") else if(override) "Override" else if(q.task.artwork) "Find artwork" else "Missing facts",
                outcome.status,System.currentTimeMillis()-start,model,meter,cost,outcome.result?.source?.takeIf {
                    it in listOf(DB,ESPN,SOCCER,UFCAL,BOXER,"Schedule") || combatPageUrl(q.task,it) || ufcPost(it) ||
                        it.matches(Regex("https://www[.]themoviedb[.]org/(tv|movie)/[0-9]+"))
                },exchange))
        }
        outcome.copy(billing=when {
            model==null -> "No generation request · £0"
            cost==null -> "Cost unknown · reservation retained. Check Google billing before confirming the charge in Google AI → Budget adjustments."
            else -> "Google usage estimate "+pounds(cost)
        })
    }
}
