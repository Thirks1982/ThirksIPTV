package com.thirks.iptv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.DataReader
import androidx.media3.extractor.*
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Read container headers only. Never create a player, renderer or watch history entry.
internal object MovieProbe {
    val foreground = androidx.compose.runtime.mutableStateOf(false)
    private const val LIMIT = 2 * 1024 * 1024
    private val lock = Mutex()
    private val active = AtomicReference<okhttp3.Call?>()
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(7, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).build()
    }

    fun stop() { active.get()?.cancel() }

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

    suspend fun inspect(movie: Channel, agent: String): Boolean = lock.withLock {
        if (!supports(movie) || !VpnGuard.canProbe()) return@withLock false
        val tracks = withTimeoutOrNull(9000L) {
            coroutineScope {
                val task = async(Dispatchers.IO) {
                    try { readHeaders(movie, agent) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null } // Provider exceptions may contain credentials.
                }
                try { task.await() } finally { stop() }
            }
        }
        val video = tracks?.video ?: return@withLock false
        val tags = StreamStats.formatBadges(video, tracks.audio).drop(1)
        MovieQuality.save(movie, MovieQuality.lines(video.width, video.height), tags, true)
        true
    }

    private suspend fun readHeaders(movie: Channel, agent: String): Tracks? {
        val ext = movie.url.substringBefore('?').substringAfterLast('.').lowercase()
        val extractor: Extractor = if (ext == "mkv" || ext == "webm")
            MatroskaExtractor(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES) else Mp4Extractor()
        val tracks = Tracks()
        val seek = PositionHolder()
        val job = currentCoroutineContext()
        var remaining = LIMIT
        var offset = 0L
        try {
            extractor.init(tracks)
            // MP4 may store its index after the media. Follow extractor seeks only
            // when the server honours byte ranges. Never skip through a whole movie.
            repeat(3) {
                job.ensureActive()
                if (!VpnGuard.canProbe() || remaining <= 0) return null
                val request = Request.Builder().url(movie.url)
                    .header("Accept-Encoding", "identity")
                    .header("Range", "bytes=$offset-${offset + remaining - 1}")
                if (agent.isNotBlank()) request.header("User-Agent", agent.trim())
                val call = client.newCall(request.build())
                active.set(call)
                try {
                    job.ensureActive()
                    call.execute().use { response ->
                        if (!response.isSuccessful || (offset > 0 && response.code != 206)) return null
                        val body = response.body ?: return null
                        val range = response.header("Content-Range").orEmpty()
                        if (response.code == 206 && !range.startsWith("bytes $offset-")) return null
                        val length = if (response.code == 206) range.substringAfter('/').toLongOrNull() ?: -1L
                            else body.contentLength()
                        val stream = body.byteStream()
                        val reader = DataReader { bytes, start, size ->
                            job.ensureActive()
                            if (remaining <= 0) -1 else stream.read(bytes, start, minOf(size, remaining))
                                .also { if (it > 0) remaining -= it }
                        }
                        val input = DefaultExtractorInput(reader, offset, length)
                        while (!tracks.complete) {
                            job.ensureActive()
                            val result = extractor.read(input, seek)
                            if (result == Extractor.RESULT_END_OF_INPUT) return tracks
                            if (result == Extractor.RESULT_SEEK) {
                                offset = seek.position
                                break
                            }
                        }
                        if (tracks.complete) return tracks
                    }
                } finally { active.compareAndSet(call, null) }
            }
            return null
        } finally { extractor.release() }
    }
}
