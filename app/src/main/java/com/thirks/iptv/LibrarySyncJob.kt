package com.thirks.iptv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*

/** One network-constrained fallback for the existing in-process sync timer.
 * No media, account details or credentials are passed to Android's scheduler. */
class LibrarySyncJob : JobService() {
    internal companion object {
        private const val ID=8308
        val parts=setOf(Part.WATCH,Part.HISTORY,Part.PROGRESS,Part.FAV)
        private var queued=false

        @Synchronized fun queue(ctx:Context) {
            if(queued) return
            queued=runCatching {
                val job=JobInfo.Builder(ID,ComponentName(ctx,LibrarySyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(60_000)
                    .setBackoffCriteria(60_000,JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
                ctx.getSystemService(JobScheduler::class.java)?.schedule(job)==JobScheduler.RESULT_SUCCESS
            }.getOrDefault(false)
        }

        @Synchronized fun cancel(ctx:Context) {
            queued=false
            runCatching { ctx.getSystemService(JobScheduler::class.java)?.cancel(ID) }
        }
    }

    private var task:Job?=null
    override fun onStartJob(params:JobParameters):Boolean {
        synchronized(Companion) { queued=false }
        task=CoroutineScope(Dispatchers.IO).launch {
            val retry=try {
                CloudSync.recoverLibrary(applicationContext,coroutineContext.job)
                false
            } catch(e:Exception) {
                e is java.io.IOException || e is SyncConflict
            }
            if(isActive) jobFinished(params,retry)
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        task?.cancel()
        return true
    }
}
