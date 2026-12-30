package com.thirks.iptv

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Owned by the current app session. Never persisted or synced. */
internal class GuidePosition {
    var offset by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var search by mutableStateOf(false)
    val rows by lazy { LazyListState() }
    val time by lazy { ScrollState(0) }
    var channel:String?=null
    var programme:Long?=null
}

internal fun guideOffset(hours:Int)=hours.coerceIn(-72,48)
internal fun guideFraction(p:Prog,now:Long)=
    ((now-p.start).toFloat()/(p.stop-p.start).coerceAtLeast(1L)).coerceIn(0f,1f)

internal fun archiveAvailable(c:Channel,p:Prog,now:Long)=
    c.archiveDays>0 && c.streamId.isNotBlank() && p.start<p.stop && p.stop<=now &&
        p.start>=now-c.archiveDays*86_400_000L

internal fun channelWindow(rows:List<Channel>,first:Int):List<Channel> {
    val from=(first.coerceIn(0,rows.size)/8)*8
    return rows.subList(from,minOf(from+32,rows.size))
}

internal fun LiveChannelIndex.filterGroup(group:String?)=when(group) {
    null -> merged
    "★" -> favourites
    else -> byGroup[group].orEmpty()
}

@Composable internal fun matchingChannels(rows:List<Channel>,input:String):List<Channel> {
    val query=input.trim()
    if(query.isEmpty()) return rows
    val matches by produceState<List<Channel>>(emptyList(),HomeInputKey(rows),query) {
        value=withContext(Dispatchers.Default) {
            rows.filter {
                ensureActive()
                it.name.contains(query,true) || LiveIdentity.displayName(it).contains(query,true)
            }
        }
    }
    return matches
}

@Composable internal fun guideClock():Long {
    val clock by produceState(System.currentTimeMillis()) {
        while(true) {
            kotlinx.coroutines.delay(30_000)
            value=System.currentTimeMillis()
        }
    }
    return clock
}

// Re-entering the same programme keeps the exact scroll offset. An explicit jump
// into a different group must resolve against that group's local row positions.
internal fun guideFocusIndex(rows:List<Channel>,positions:Map<String,Int>,target:String,
                             restore:String?,key:(Channel)->String):Int {
    if(target==restore) return -1
    return positions[target] ?: rows.indexOfFirst { key(it)==target }
}
