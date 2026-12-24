package com.thirks.iptv

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class YouTubeTest {
    private val a = "UC"+"a".repeat(22)
    private val b = "UC"+"b".repeat(22)
    private val now = 1700000000000L
    private fun id(n: Int) = n.toString().padStart(11,'0')
    private fun json(text: String) = JsonParser.parseString(text).asJsonObject
    private fun video(n: Int = 1) = """{"id":"${id(n)}",
        "snippet":{"channelId":"${if(n<=50) a else b}","title":"Highlights","channelTitle":"Publisher",
        "publishedAt":"2023-08-01T12:00:00Z","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/${id(n)}/hqdefault.jpg","width":480,"height":360}}},
        "contentDetails":{"duration":"PT29S","regionRestriction":{"allowed":["GB"]}},
        "status":{"privacyStatus":"public","uploadStatus":"processed","embeddable":false}}"""
    private fun parse(raw: String) = parseVideo(json(raw),"GB",now)

    @Test fun batchesDeduplicateAndOnlyRefreshChanges() = runBlocking {
        val sizes = mutableListOf<Int>()
        var changed = false
        val api = YouTubeApi { endpoint, params ->
            assertTrue(params.getValue("fields").startsWith("items("))
            val items = when (endpoint) {
                "channels" -> listOf(a,b).map {
                    """{"id":"$it","contentDetails":{"relatedPlaylists":{"uploads":"playlist$it"}}}"""
                }
                "playlistItems" -> {
                    assertEquals("50",params["maxResults"])
                    val ids = when (params["playlistId"]) {
                        "playlist$a" -> (1..50).toList()
                        "playlist$b" -> listOf(51,51,if(changed) 53 else 52)
                        else -> error("Unknown playlist")
                    }
                    ids.map { """{"contentDetails":{"videoId":"${id(it)}"}}""" }
                }
                "videos" -> params.getValue("id").split(",").also { sizes.add(it.size) }.map { video(it.toInt()) }
                else -> error("Unexpected endpoint")
            }
            json("""{"items":[${items.joinToString()}]}""")
        }
        val first = api.refresh(listOf(a,b),emptyList(),"GB",now)
        assertEquals(52,first.size)
        assertEquals(listOf(50,2),sizes)
        changed = true
        val next = api.refresh(listOf(a,b),first,"GB",now+1)
        assertEquals(listOf(50,2,1),sizes)
        assertFalse(next.any { it.id == id(52) })
        assertTrue(next.any { it.id == id(53) })
        api.refresh(listOf(a,b),next,"GB",now+DAY_MS+2)
        assertEquals(listOf(50,2,1,50,2),sizes)
    }

    @Test fun handleAndUploadsAreCheckedTogether() {
        var calls = 0
        var playlist = "uploads"
        val api = YouTubeApi { endpoint, params ->
            calls++
            assertEquals("channels",endpoint)
            assertEquals("@publisher",params["forHandle"])
            assertFalse(params.containsKey("id"))
            json("""{"items":[{"id":"$a","contentDetails":{"relatedPlaylists":{"uploads":"$playlist"}}}]}""")
        }
        assertEquals(a,runBlocking { api.verify("@publisher","") })
        assertEquals(1,calls)
        assertThrows(VideoFailure::class.java) { runBlocking { api.verify("@publisher",b) } }
        playlist = ""
        assertThrows(VideoFailure::class.java) { runBlocking { api.verify("@publisher",a) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.verify("@bad/path","") } }
        assertEquals(3,calls)
    }

    @Test fun missingOrWrongIdentityFailsClosed() {
        val api = YouTubeApi { _,_ -> json("""{"items":[{"id":"$b","contentDetails":{"relatedPlaylists":{"uploads":"pl"}}}]}""") }
        assertThrows(VideoFailure::class.java) { runBlocking { api.uploads(listOf(a)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.uploads(listOf("not an id")) } }
        assertEquals(28,videoPublishers.values.sumOf { it.size })
        assertTrue(VideoOptions().channels.isEmpty())
    }

    @Test fun statusRegionShortsAndMissingFields() {
        val v = requireNotNull(parse(video()))
        assertEquals(29L,v.seconds)
        assertFalse(v.embed)
        assertEquals("",v.quality)
        assertNull(parse("{}"))
        assertNull(parse(video().replace("public","private")))
        assertNull(parse(video().replace("allowed","blocked")))
        assertNull(parse(video().replace("GB","US")))
        assertNull(parse(video().replace("Highlights","Highlights #Shorts")))
        assertNull(parse(video().replace("publishedAt","other")))
        assertEquals("HD",parse(video().replace("duration","definition\":\"hd\",\"duration"))?.quality)
        assertEquals(480,v.thumbnail(320,180,true)?.width)
        val large = v.copy(art=v.art+VideoArt("large",1280,720))
        assertEquals(480,large.thumbnail(640,360,true)?.width)
        assertEquals(1280,large.thumbnail(640,360,false)?.width)
    }

    @Test fun spoilersAndRetention() {
        assertTrue(maskVideo(true,VideoOptions().protect,false,false))
        assertTrue(maskVideo(true,false,true,false))
        assertFalse(maskVideo(true,true,true,true))
        assertFalse(maskVideo(false,true,true,false))
        val v = requireNotNull(parse(video()))
        assertTrue(v.current(now+27*DAY_MS))
        assertFalse(v.current(now+28*DAY_MS))
        assertFalse(v.current(now-1))
    }

    @Test fun mixedCacheRetainsFreshVideosWithoutResettingAge() {
        val fresh = requireNotNull(parse(video()))
        val disabled = fresh.copy(channel=b,id=id(2))
        val otherRegion = fresh.copy(region="US",id=id(3))
        val expired = fresh.copy(fetched=now-28*DAY_MS,id=id(4))
        val items = listOf(fresh,disabled,otherRegion,expired)
        assertEquals(items.take(3),currentVideos(items,now))
        val options = VideoOptions(channels=listOf(Subscription(a,VideoGroup.Combat),
            Subscription(b,VideoGroup.Football,false)))
        assertEquals(listOf(fresh),currentVideos(items,now,options,"GB"))
        assertEquals(listOf(otherRegion),currentVideos(items,now,options,"US"))
    }

    @Test fun quotaResetRespectsDaylightSavingAndLongerSchedules() {
        fun millis(iso: String) = java.time.Instant.parse(iso).toEpochMilli()
        val start = millis("2026-03-08T08:00:00Z")
        val reset = millis("2026-03-09T07:00:00Z")
        assertEquals(reset,quotaReset(start))
        assertEquals(start,nextVideoRefresh(start,0,94,100,start))
        assertEquals(reset,nextVideoRefresh(start,0,95,100,start))
        assertEquals(reset+DAY_MS,nextVideoRefresh(reset+DAY_MS,0,100,100,start))
        assertEquals(reset+1,nextVideoRefresh(start,reset+1,95,100,start))
    }

    @Test fun malformedRegionalRulesAndMismatchedArtworkFailClosed() {
        assertNull(parse(video().replace("""["GB"]""","null")))
        assertNull(parse(video().replace("""["GB"]""","[null]")))
        assertNull(parse(video().replace("""["GB"]""","[]")))
        assertNotNull(parse(video().replace("allowed","blocked").replace("""["GB"]""","[]")))
        assertTrue(requireNotNull(parse(video().replace("/vi/${id(1)}/","/vi/${id(2)}/"))).art.isEmpty())
    }

    @Test fun budgets() {
        assertEquals("",quotaStatus(79,100))
        assertTrue("warning" in quotaStatus(80,100))
        assertTrue("paused" in quotaStatus(95,100))
        assertTrue("exhausted" in quotaStatus(100,100))
        assertEquals("2024-06-30",quotaDay(java.time.Instant.parse("2024-07-01T06:59:59Z").toEpochMilli()))
    }

    @Test fun localFilters() {
        assertTrue(matchesVideo("Oxford United vs Leeds United",listOf("Oxford United","Leeds"),null,false))
        assertFalse(matchesVideo("Oxford United",listOf("Oxford United","Leeds"),null,false))
        assertFalse(matchesVideo("A show · Season 10 Trailer",listOf("A show"),1,false))
        val options = VideoOptions(channels=listOf(Subscription(a,VideoGroup.Football)))
        assertTrue(HomeRow.FootballVideos in videoRows(listOf(parse(video())!!),options))
    }
}
