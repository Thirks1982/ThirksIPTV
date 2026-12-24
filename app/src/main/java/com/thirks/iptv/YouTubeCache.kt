package com.thirks.iptv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*
import java.io.File
import java.net.URL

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
            if (bytes >= budget.artMiB * 1024L * 1024) break
            val file = File(dir,id)
            if (file.exists()) continue
            try {
                val conn = MetadataRoutes.open(URL(art.url))
                val data = try {
                    conn.instanceFollowRedirects=false
                    conn.useCaches=false
                    conn.connectTimeout=5000
                    conn.readTimeout=5000
                    if (conn.responseCode!=200 || conn.contentType?.startsWith("image/")!=true) continue
                    conn.inputStream.limited(400000)
                } finally { conn.disconnect() }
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
                val cache = File(cacheDir,"youtube-v1.json")
                val now = System.currentTimeMillis()
                if (cache.exists() && now-cache.lastModified() !in 0 until 26*DAY_MS) android.util.AtomicFile(cache).delete()
                VideoArtwork(applicationContext).files().values.forEach {
                    if (now-it.lastModified() !in 0 until 26*DAY_MS) it.delete()
                }
            } finally { if (isActive) jobFinished(params,false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { task?.cancel(); return true }
}
