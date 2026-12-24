package com.thirks.iptv

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class YouTubePublishersTest {
    private val all = videoPublishers.values.flatten()
    private val pinned = all.filter { it.id.isNotBlank() }
    private fun row(p: VideoPublisher, id: String=p.id, handle: String=p.handle, name: String=p.name,
                    description: String="", uploads: String="uploads") =
        """{"id":"$id","snippet":{"title":"$name","customUrl":"$handle","description":"$description"},
           "contentDetails":{"relatedPlaylists":{"uploads":"$uploads"}}}"""
    private fun json(raw: String) = JsonParser.parseString(raw).asJsonObject

    @Test fun linksAreReadyBeforeConfiguration() {
        assertEquals(listOf(7,7,13),videoPublishers.values.map { it.size })
        assertEquals(27,all.map { it.link }.distinct().size)
        assertEquals(25,pinned.map { it.id }.distinct().size)
        assertTrue(pinned.all { it.link == "https://www.youtube.com/channel/"+it.id })
        assertTrue(all.all { handlePattern.matches(it.handle) })
        assertThrows(IllegalStateException::class.java) { youtubeChannelLink("@foo?redirect=bad") }
        assertEquals(setOf("UFC Europe","Netflix UK & Ireland"),all.filter { it.id.isEmpty() }.map { it.name }.toSet())
    }

    @Test fun verifyBatchAndApplyOnce() = runBlocking {
        var calls = 0
        val api = YouTubeApi { endpoint,params ->
            calls++
            assertEquals("channels",endpoint)
            assertEquals(pinned.map { it.id },params["id"]?.split(","))
            json("""{"items":[${pinned.reversed().joinToString { row(it) }}]}""")
        }
        val initial = VideoOptions()
        val candidates = initial.pendingDefaults(false)+initial.pendingDefaults(true)
        val enabled = initial.addDefaults(api.verifyDefaults(candidates))
        assertEquals(13,enabled.ids(false).size)
        assertEquals(12,enabled.ids(true).size)
        assertEquals(25,enabled.labels.size)
        assertTrue(enabled.valid())
        assertTrue(api.verifyDefaults(enabled.pendingDefaults(false)+enabled.pendingDefaults(true)).isEmpty())
        assertEquals(1,calls)
    }

    @Test fun mismatchesAndMissingChannelsStayOff() = runBlocking {
        val (a,b,c,d,e) = pinned
        val api = YouTubeApi { _,_ ->
            json("""{"items":[${row(a)},${row(b,handle="@wrong")},${row(c,name="Impostor")},${row(d,uploads="")}]}""")
        }
        assertEquals(listOf(a),api.verifyDefaults(listOf(a,b,c,d,e)))
        assertFalse(a.matches(json(row(a,id=b.id))))
        assertFalse(a.matches(json(row(a,handle="@wrong",description="https://www.skysports.com.example.org/"))))
        assertTrue(a.matches(json(row(a,handle="@new",description="https://www.skysports.com/football"))))
    }

    @Test fun existingChoicesSurviveUpgradeAndRefresh() {
        val (a,b,c) = pinned
        val saved = VideoOptions(channels=listOf(Subscription(a.id,VideoGroup.Football,false),
            Subscription(b.id,VideoGroup.Combat)),removed=setOf(c.name),labels=mapOf(b.id to "Custom"))
        val updated = saved.addDefaults(pinned)
        assertEquals(saved.channels,updated.channels.take(2))
        assertEquals("Custom",updated.labels[b.id])
        assertFalse(updated.channels.any { it.id==c.id })
        assertEquals(updated,updated.addDefaults(pinned))
        assertTrue(updated.valid())
    }

    @Test fun regionalHandleCannotSubstituteRenamedPublisher() {
        val regional = all.single { it.name=="Netflix UK & Ireland" }
        val api = YouTubeApi { _,params ->
            assertEquals(regional.handle,params["forHandle"])
            json("""{"items":[${row(regional,id="UCGie8GMlUo3kBKIopdvumVQ",name="Still Watching Netflix")}]}""")
        }
        assertThrows(VideoFailure::class.java) { runBlocking { api.verifyRegional(regional) } }
    }
}
