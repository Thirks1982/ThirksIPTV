package com.thirks.iptv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.io.File
import java.net.URL

internal fun currentVideos(items: List<YouTubeVideo>, now: Long, options: VideoOptions? = null,
                           region: String = videoRegion()): List<YouTubeVideo> {
    val enabled = options?.channels?.filter { it.enabled }?.map { it.id }?.toSet()
    return items.filter { it.current(now) && (enabled == null || it.channel in enabled && it.region == region) }
}

// AtomicFile needs a shared lock across the foreground refresh and Android's expiry job.
internal object VideoCache {
    private val gson = Gson()
    private fun file(ctx: Context) = AtomicFile(File(ctx.cacheDir,"youtube-v1.json"))

    @Synchronized fun clear(ctx: Context) = file(ctx).delete()

    @Synchronized fun read(ctx: Context, now: Long, options: VideoOptions? = null): List<YouTubeVideo> {
        val cache = file(ctx)
        if (!cache.baseFile.exists() && !File(cache.baseFile.path+".bak").exists()) return emptyList()
        val all = try {
            cache.openRead().bufferedReader().use {
                require(cache.baseFile.length() <= 10_000_000)
                gson.fromJson(it, Array<YouTubeVideo>::class.java).filterNotNull().also { rows ->
                    require(rows.size <= 2500)
                }
            }
        } catch (_: Exception) {
            cache.delete()
            return emptyList()
        }
        val retained = currentVideos(all,now,options)
        if (retained.size != all.size) {
            try { write(ctx,retained) }
            catch (_: java.io.IOException) { cache.delete() }
        }
        return retained
    }

    @Synchronized fun write(ctx: Context, items: List<YouTubeVideo>) {
        val cache = file(ctx)
        if (items.isEmpty()) { cache.delete(); return }
        val stream = cache.startWrite()
        try {
            val writer = stream.bufferedWriter()
            gson.toJson(items,writer)
            writer.flush()
            if (stream.channel.size() > 10_000_000) throw java.io.IOException("YouTube cache size limit")
        } catch (e: Exception) {
            cache.failWrite(stream)
            throw e
        }
        cache.finishWrite(stream)
    }
}

// Refresh owns network access. Scrolling only reads local files via Coil.
internal class VideoArtwork(private val ctx: Context) {
    private val dir = File(ctx.cacheDir,"youtube-art")
    fun clear() { dir.deleteRecursively() }
    fun files() = dir.listFiles().orEmpty().associateBy { it.name }
    suspend fun refresh(videos: List<YouTubeVideo>, width: Int, options: VideoOptions) {
        dir.mkdirs()
        val budget = DeviceMemory.budget
        val layout = HomeLayout.load(ctx)
        val rows = videoRows(videos,options).filterKeys { layout.visible(it) }
        val widths = mutableMapOf<String,Int>()
        // Interleave the first screens of every row before filling the remaining budget.
        for (index in 0 until 30) for ((row,items) in rows) {
            val v = items.getOrNull(index) ?: continue
            val pixels = (width * layout.sizeFor(row.name).scale).toInt()
            widths[v.id] = maxOf(widths[v.id] ?: 0,pixels)
        }
        val byId = videos.associateBy { it.id }
        val targets = (widths.keys + videos.sortedByDescending { it.published }.map { it.id })
            .take(budget.prefetch).mapNotNull { id ->
                val px = widths[id] ?: width
                byId[id]?.thumbnail(px,px*9/16,budget.workers==1)?.let { "$id-${it.width}" to it }
            }.toMap()
        val now = System.currentTimeMillis()
        for ((id,file) in files()) {
            if (id !in targets || now-file.lastModified() !in 0 until 7*DAY_MS) file.delete()
        }
        var bytes = files().values.sumOf { it.length() }
        for ((id,art) in targets) {
            currentCoroutineContext().ensureActive()
            if (bytes >= budget.artMiB * 1024L * 1024 || !WorkloadCoordinator.canPrefetch()) break
            val file = File(dir,id)
            if (file.exists()) continue
            try {
                val conn = MetadataRoutes.open(URL(art.url))
                val data = try {
                    conn.redirects=false
                    conn.connectTimeout=5000
                    conn.readTimeout=5000
                    if (conn.status!=200 || conn.responseHeader("Content-Type")?.startsWith("image/")!=true) continue
                    conn.inputStream.limited(400000)
                } finally { conn.close() }
                currentCoroutineContext().ensureActive()
                file.writeBytes(data)
                bytes += data.size
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { file.delete() }
        }
    }
}

// Clean up even if the provider has been switched off or the app hasn't been opened.
class YouTubeExpiryJob : JobService() {
    companion object {
        fun schedule(ctx: Context) {
            val info = JobInfo.Builder(8310, ComponentName(ctx,YouTubeExpiryJob::class.java))
                .setPeriodic(DAY_MS).setPersisted(true).build()
            val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.allPendingJobs.none { it.id == info.id }) scheduler.schedule(info)
        }
    }
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                val current = VideoCache.read(applicationContext,now).mapTo(hashSetOf()) { it.id }
                VideoArtwork(applicationContext).files().values.forEach {
                    if (it.name.substringBeforeLast('-') !in current || now-it.lastModified() !in 0 until 26*DAY_MS) it.delete()
                }
            } finally { if (isActive) jobFinished(params,false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { task?.cancel(); return true }
}
