package com.thirks.iptv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.DataReader
import androidx.media3.extractor.*
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import kotlinx.coroutines.*
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Read container headers only. Never create a player, renderer or watch history entry.
internal object MovieProbe {
    val foreground = androidx.compose.runtime.mutableStateOf(false)
    private const val LIMIT = 2 * 1024 * 1024
    // Single safety switch covers saved opt-ins, legacy details and manual checks.
    const val enabled=false
    val gate=InspectionGate()
    val handoff=MediaHandoff()
    private val active = AtomicReference<okhttp3.Call?>()
    private val client get() =
        SharedHttp.client().newBuilder().callTimeout(7, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).build()

    fun stop() { active.get()?.let { SharedHttp.cleanup.execute(it::cancel) } }

    fun supports(movie: Channel): Boolean {
        val url = movie.url.substringBefore('?').lowercase()
        return movie.type == "movie" && (url.startsWith("http://") || url.startsWith("https://")) &&
            url.substringAfterLast('.') in listOf("mkv", "webm", "mp4", "m4v", "mov")
    }

    private class Tracks : ExtractorOutput {
        var video: Format? = null
        var audio: Format? = null
        var complete = false
        override fun endTracks() { complete = true }
        override fun seekMap(seekMap: SeekMap) {}
        override fun track(id: Int, type: Int): TrackOutput =
            object : TrackOutput by DummyTrackOutput() {
                override fun format(format: Format) {
                    if (type == C.TRACK_TYPE_VIDEO && video == null && format.width > 0 && format.height > 0)
                        video = format
                    if (type == C.TRACK_TYPE_AUDIO && audio == null) audio = format
                }
            }
    }

    fun permitted(c:Channel):Boolean {
        val policy=if(c.type=="addon") {
            if(c.streamId.startsWith("series:")) "episode" else "movie"
        } else c.type
        return enabled && foreground.value && !gate.blocked && !VpnGuard.switching &&
            ((VpnGuard.policy(policy)=="Optional" && VpnGuard.policy(c.type)=="Optional") || VpnGuard.ready())
    }

    suspend fun inspect(movie:Channel,agent:String):Boolean {
        if(!permitted(movie)) return false
        val result=scan(movie,agent)
        SourceQuality.record(movie,result)
        return result?.detected?.let { it>0 }==true
    }

    suspend fun scan(movie:Channel,agent:String,onSkip:(String)->Unit={}):Observation? {
        if(!enabled) return null
        if(movie.type!="addon") {
            val account=Store.state.xtream
            if(account==null || !movie.url.startsWith(account.host.trim().trimEnd('/')+"/") ||
                !runCatching { StreamUrl.resolve(movie,account)==movie.url }.getOrDefault(false)) {
                onSkip("No matching provider status")
                return null
            }
            val status=try {
                runInterruptible(Dispatchers.IO) { Account.fetch(account,SourceQuality.timeout*1000)["Connections"] }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { null }
            if(!probeSlotAvailable(status)) {
                onSkip(if(occupied(status)) "Connection in use" else "Provider limit unknown")
                return null
            }
        }
        return gate.inspect({ permitted(movie) }) {
        val started=android.os.SystemClock.elapsedRealtime()
        while(!handoff.clear()) {
            if(!permitted(movie) || android.os.SystemClock.elapsedRealtime()-started>1500L) return@inspect null
            delay(50)
        }
        CrashDiagnostics.probing=true
        CrashDiagnostics.mediaStage="Checking ${movie.type.takeIf { it in listOf("movie","episode","addon") } ?: "media"}"
        try { withTimeoutOrNull(SourceQuality.timeout*1000L) {
            coroutineScope {
                val task=async(Dispatchers.IO) {
                    try { readHeaders(movie,agent) }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { null }
                }
                val guard=launch {
                    while(isActive) {
                        delay(100)
                        if(!permitted(movie)) { stop(); break }
                    }
                }
                try { task.await() } finally { guard.cancel(); stop() }
            }
        } } finally {
            CrashDiagnostics.probing=false
            handoff.cooling()
            CrashDiagnostics.mediaStage="Probe released"
        }
    }

    }

    private suspend fun readHeaders(movie: Channel, agent: String): Observation? {
        val started=android.os.SystemClock.elapsedRealtime()
        var responseTime=0L
        var fileSize=0L
        val ext = movie.url.substringBefore('?').substringAfterLast('.').lowercase()
        var extractor:Extractor?=null
        val tracks = Tracks()
        val seek = PositionHolder()
        val job = currentCoroutineContext()
        var remaining = LIMIT
        var offset = 0L
        try {
            fun observation()=tracks.video?.let { SourceQuality.measured(it,tracks.audio,false,fileSize,responseTime) }
            // MP4 may store its index after the media. Follow extractor seeks only
            // when the server honours byte ranges. Never skip through a whole movie.
            repeat(3) {
                job.ensureActive()
                if (!permitted(movie) || remaining <= 0) return null
                val request = Request.Builder().url(movie.url)
                    .header("Connection","close")
                    .header("Accept-Encoding", "identity")
                    .header("Range", "bytes=$offset-${offset + remaining - 1}")
                if (agent.isNotBlank()) request.header("User-Agent", agent.trim())
                val call = client.newCall(request.build())
                active.set(call)
                try {
                    job.ensureActive()
                    if(!permitted(movie)) return null
                    call.execute().use { response ->
                        if(responseTime==0L) responseTime=android.os.SystemClock.elapsedRealtime()-started
                        if (!response.isSuccessful || (offset > 0 && response.code != 206)) return null
                        val body = response.body ?: return null
                        val range = response.header("Content-Range").orEmpty()
                        if (response.code == 206 && !range.startsWith("bytes $offset-")) return null
                        val length = if (response.code == 206) range.substringAfter('/').toLongOrNull() ?: -1L
                            else body.contentLength()
                        fileSize=length
                        val head=response.peekBody(16).bytes()
                        if(ext=="m3u8" || String(head,Charsets.US_ASCII).startsWith("#EXTM3U")) {
                            val manifest=response.peekBody(65536).string()
                            val variants=Regex("""RESOLUTION=(\d+)x(\d+)""").findAll(manifest)
                            val heights=variants.mapNotNull { it.groupValues[2].toIntOrNull() }.toList()
                            val top=heights.maxOrNull() ?: return null
                            val bitrate=Regex("""BANDWIDTH=(\d+)""").findAll(manifest)
                                .mapNotNull { it.groupValues[1].toLongOrNull() }.maxOrNull()
                            return Observation(top,"HLS manifest up to ${top}p"+(bitrate?.let { " · ${it/1000} kbps" } ?: ""),responseMs=responseTime)
                        }
                        val parser=extractor ?: (if(ext=="mkv" || ext=="webm" || head.firstOrNull()?.toInt()==26)
                            MatroskaExtractor(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES) else Mp4Extractor())
                            .also { it.init(tracks); extractor=it }
                        val stream = body.byteStream()
                        val reader = DataReader { bytes, start, size ->
                            job.ensureActive()
                            if (remaining <= 0) -1 else stream.read(bytes, start, minOf(size, remaining))
                                .also { if (it > 0) remaining -= it }
                        }
                        val input = DefaultExtractorInput(reader, offset, length)
                        while (!tracks.complete) {
                            job.ensureActive()
                            val result = parser.read(input, seek)
                            if (result == Extractor.RESULT_END_OF_INPUT) return observation()
                            if (result == Extractor.RESULT_SEEK) {
                                offset = seek.position
                                break
                            }
                        }
                        if (tracks.complete) return observation()
                    }
                } finally { active.compareAndSet(call, null) }
            }
            return null
        } finally { extractor?.release() }
    }
}
