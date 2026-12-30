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
    private var attempt:Channel?=null
    private var account:Xtream?=null
    private var started=false
    private var failed=false
    private var previous:Xtream?=null
    private var stoppedAt=0L

    @Synchronized fun opening(ticket:Long,item:Channel,provider:Xtream?) {
        if(!current(ticket)) return
        attempt=item
        account=provider?.takeIf { item.type in listOf("live","movie","episode") &&
            item.url.startsWith(it.host.trim().trimEnd('/')+"/") }
        started=false
        failed=false
    }

    // Consume one start and at most one terminal failure per actual open.
    @Synchronized fun outcome(success:Boolean):Channel? {
        val item=attempt ?: return null
        if(failed || (success && started)) return null
        if(success) started=true else failed=true
        return item
    }

    // The account API supplies an aggregate count, with no session ownership.
    // During a local transfer only, that count can include our retired stream.
    @Synchronized fun localTransfer(provider:Xtream)=
        previous==provider && clock()-stoppedAt in 0L..15000L && clear()

    @Synchronized fun retire(wasPlaying:Boolean=false):Long {
        if(account!=null && started) {
            previous=account
            stoppedAt=clock()
        }
        if(wasPlaying || attempt!=null) releasedAt=clock()
        account=null
        attempt=null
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

    fun releaseNative(release:()->Unit) {
        synchronized(this) { pending++ }
        SharedHttp.cleanup.execute { try { release() } finally { released() } }
    }

    fun track(factory:DataSource.Factory,ticket:Long,permitted:()->Boolean={true})=DataSource.Factory {
        val source=factory.createDataSource()
        object:DataSource by source {
            private var held=false
            override fun open(dataSpec:DataSpec):Long {
                if(!permitted()) throw IOException("VPN verification required")
                if(!acquire(ticket)) throw IOException("Playback superseded")
                held=true
                return try { source.open(dataSpec) }
                catch(t:Throwable) { try { close() } catch(_:Exception) {} ; throw t }
            }
            override fun close() {
                val releaseTicket=held
                held=false
                SharedHttp.closeNetwork {
                    try { source.close() } finally { if(releaseTicket) released() }
                }
            }
        }
    }
}
