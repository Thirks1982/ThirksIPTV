package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class CombatBatchTest {
    private val task=AiTask.UFC
    private val events=(1..10).map { SportEvent("event$it","Blue $it","Red","Blue $it vs Red","UFC","ufc",1800057600000L+DAY_MS*it) }
    @Test fun tenEventsOneRequestAndExactMatchesOnly() {
        val query=batchLookup(task,events)
        assertEquals(query.key,batchLookup(task,events.reversed()).key)
        for(e in events) assertTrue(query.prompt.contains(combatSearchTitle(e)))
        val url="https://www.ufc.com/event/card"
        val data=JsonParser.parseString("""{"events":[
            {"title":"UFC Blue 1 vs Red","date":"${aiDate(events[0])}","source":"$url"},
            {"title":"UFC Blue 2 vs Red","date":"${aiDate(events[0])}","source":"$url"},
            {"title":"UFC Blue 3 vs Red","date":"${aiDate(events[2])}","source":"https://example.org/private"}
        ]}""").asJsonObject
        assertEquals(mapOf(aiEventKey(events[0],task) to url),batchSources(events,task,data))
        data.getAsJsonArray("events").add(data.getAsJsonArray("events")[0])
        assertTrue(batchSources(events,task,data).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { batchLookup(task,events+events+events) }
    }
    @Test fun encryptedArtIsSeparateAndBoundToEventAndSport() {
        val key=posterId(events.first())
        val entry=Entry(Part.UI,artPath(task),key,listOf("cG9zdGVy"))
        val bytes=Backup.seal(Archive(listOf(entry)),"test example only")
        val received=Backup.open(bytes,"test example only")
        assertEquals(entry.values,approvedEntries(received,task)[key]?.values)
        assertNotEquals(key,posterId(events.first().copy(start=events.first().start+DAY_MS)))
        assertNotEquals(AI_PATH,artPath(task))
        assertThrows(IllegalArgumentException::class.java) { approvedEntries(received,AiTask.BOXING) }
        assertThrows(IllegalArgumentException::class.java) { approvedEntries(Archive(listOf(entry,entry)),task) }
    }
}
