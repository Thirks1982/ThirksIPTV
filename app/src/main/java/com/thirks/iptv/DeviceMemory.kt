package com.thirks.iptv

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Debug
import java.util.concurrent.atomic.AtomicLong

internal data class CacheBudget(val artMiB:Int,val pages:Int,val channels:Int,val workers:Int,val prefetch:Int)

internal fun cacheBudget(heapMiB:Int,lowRam:Boolean,ramMiB:Long):CacheBudget {
    val small=lowRam || heapMiB<192 || ramMiB in 1..1400
    val large=!small && heapMiB>=352 && ramMiB>=1600
    return when {
        small -> CacheBudget((heapMiB/14).coerceIn(2,12),10,40,1,60)
        large -> CacheBudget((heapMiB/9).coerceAtMost(64),56,160,3,300)
        else -> CacheBudget((heapMiB/11).coerceAtMost(32),24,96,2,150)
    }
}

// Respect the existing ceilings even when the tier permits a larger cache.
internal fun runtimeBudget(heapMiB: Int, lowRam: Boolean, ramMiB: Long): CacheBudget {
    val tier = cacheBudget(heapMiB, lowRam, ramMiB)
    return tier.copy(artMiB = minOf(tier.artMiB, (heapMiB / 10).coerceIn(16, 32)),
        pages = minOf(tier.pages, 48), channels = minOf(tier.channels, 128))
}

internal object DeviceMemory {
    private const val MIB=1048576L
    private val runtime=Runtime.getRuntime()
    private val max=(runtime.maxMemory()/MIB).toInt()
    private val peak=AtomicLong()
    private var classes="Memory classes unavailable"
    @Volatile var budget=cacheBudget(max,true,0)
        private set
    fun init(ctx:Context) {
        val manager=ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info=ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val enabled=ctx.applicationInfo.flags and ApplicationInfo.FLAG_LARGE_HEAP != 0
        classes="Normal ${manager.memoryClass} · Large ${manager.largeMemoryClass} MiB · largeHeap $enabled · Low RAM ${manager.isLowRamDevice}"
        budget=runtimeBudget(max,manager.isLowRamDevice,info.totalMem/MIB)
        sample()
    }
    fun sample():Long {
        val used=runtime.totalMemory()-runtime.freeMemory()
        while(true) {
            val old=peak.get()
            if(old>=used || peak.compareAndSet(old,used)) return used
        }
    }
    fun describe():String {
        val used=sample()
        val native=runCatching { "${Debug.getNativeHeapAllocatedSize()/MIB} MiB" }.getOrDefault("unknown")
        return "$classes\nJava MiB · current ${used/MIB} · sampled peak ${peak.get()/MIB} · max $max\nNative allocated $native · artwork target ${budget.artMiB} MiB"
    }
}
