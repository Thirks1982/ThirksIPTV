package com.thirks.iptv

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Retire a source generation before stopping its player. ExoPlayer releases
 * loaders asynchronously, so stop() alone cannot signal network quiescence. */
internal class MediaHandoff(private val clock:()->Long={System.nanoTime()/1_000_000}) {
    private var generation=0L
    private var pending=0
    private var releasedAt:Long?=null
    @Synchronized fun retire(wasPlaying:Boolean=false):Long {
        if(wasPlaying) releasedAt=clock()
        return ++generation
    }
    @Synchronized fun current(ticket:Long)=ticket==generation
    @Synchronized fun acquire(ticket:Long):Boolean {
        if(!current(ticket)) return false
        pending++
        return true
    }
    @Synchronized fun released() {
        check(pending>0)
        pending--
        releasedAt=clock()
    }
    @Synchronized fun cooling() { releasedAt=clock() }
    @Synchronized fun clear()=pending==0 && (releasedAt?.let { clock()-it>=750 } ?: true)
    suspend fun awaitRelease(ticket:Long):Boolean = withTimeoutOrNull(22000L) {
        while(current(ticket) && !clear()) delay(50)
        current(ticket)
    } ?: false

    fun track(factory:DataSource.Factory,ticket:Long)=DataSource.Factory {
        val source=factory.createDataSource()
        object:DataSource by source {
            private var held=false
            override fun open(dataSpec:DataSpec):Long {
                if(!acquire(ticket)) throw IOException("Playback superseded")
                held=true
                return try { source.open(dataSpec) }
                catch(t:Throwable) { try { close() } catch(_:Exception) {} ; throw t }
            }
            override fun close() {
                try { source.close() } finally {
                    if(held) { held=false; released() }
                }
            }
        }
    }
}
