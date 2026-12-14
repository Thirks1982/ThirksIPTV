package com.thirks.iptv

/** Buffering may overlap the resume seek. Both stop counting at the first rendered frame. */
internal class StartupTiming {
    private var since:Long?=null
    private var elapsed=0L
    private var reported=false
    private var seekStart:Long?=null
    var seekMs:Long?=null
        private set
    var firstFrameMs:Long?=null
        private set

    fun buffering(now:Long,active:Boolean) {
        if(firstFrameMs!=null) return
        if(active) {
            reported=true
            if(since==null) since=now
        } else {
            since?.let { elapsed+=now-it }
            since=null
        }
    }
    fun bufferMs(now:Long):Long?=if(reported) elapsed+(since?.let { now-it } ?: 0L) else null
    fun seeking(now:Long) { seekStart=now }
    fun sought(now:Long) {
        seekStart?.let { seekMs=now-it }
        seekStart=null
    }
    fun rendered(now:Long,opened:Long) {
        if(firstFrameMs!=null) return
        buffering(now,false)
        firstFrameMs=now-opened
        seekStart=null
    }
}
