package com.thirks.iptv

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class WorkMode { Startup, InteractiveBrowsing, Fullscreen, MiniPlayer, IdleForeground, Background }
internal fun workMode(foreground:Boolean,ready:Boolean,playing:Boolean,full:Boolean,quiet:Long)=when {
    !foreground -> WorkMode.Background
    playing -> if(full) WorkMode.Fullscreen else WorkMode.MiniPlayer
    !ready -> WorkMode.Startup
    quiet<2000 -> WorkMode.InteractiveBrowsing
    else -> WorkMode.IdleForeground
}

internal fun trimFraction(level:Int)=when {
    level>=40 -> 0.0
    level>=15 -> 0.25
    else -> 0.5
}

internal object WorkloadCoordinator {
    private val running=MutableStateFlow(false)
    var foreground:Boolean
        get()=running.value
        set(value) { running.value=value }
    @Volatile var playing=false
    @Volatile var full=false
    @Volatile var ready=false
    @Volatile private var input=0L
    private var next=0L
    private val browsing=Semaphore(2)
    private val idle=Semaphore(2)
    fun touch() { input=SystemClock.elapsedRealtime() }
    fun mode(now:Long=SystemClock.elapsedRealtime())=workMode(foreground,ready,playing,full,now-input)
    suspend fun <T> interactive(block:suspend ()->T)=browsing.withPermit { block() }
    @Synchronized private fun claim():Boolean {
        val now=SystemClock.elapsedRealtime()
        if(mode(now)!=WorkMode.IdleForeground || now<next) return false
        next=now+350
        return true
    }
    suspend fun awaitIdle() {
        while(!claim()) {
            if(!foreground) running.first { it } else delay(175)
        }
    }
    suspend fun <T> deferred(block:suspend ()->T)=idle.withPermit { awaitIdle(); block() }
}
