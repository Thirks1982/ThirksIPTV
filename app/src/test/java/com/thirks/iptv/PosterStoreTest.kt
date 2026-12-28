package com.thirks.iptv

import java.io.File
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PosterStoreTest {
    @get:Rule val folder=TemporaryFolder()
    private val eventKey="event|ufc:42|100"
    private fun image(name:String):ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/posters/$name.txt")).bufferedReader().use {
            Base64.getDecoder().decode(it.readText().trim())
        }

    @Test fun localApprovalSurvivesRestartRefreshAndReplacement() {
        val privateDir=folder.newFolder()
        val cache=folder.newFolder()
        val original=PosterStore(privateDir,cache)
        val first=image("red")
        val second=image("green")
        val selected=original.save(eventKey,first,true,false)
        assertArrayEquals(first,File(URI(posterModelId(selected,1).substringBeforeLast('#'))).readBytes())
        val restarted=PosterStore(privateDir,cache)
        val correctedTime="event|ufc:42|200"
        restarted.save(correctedTime,second,false,true)
        restarted.save(correctedTime,second,false,false)
        assertArrayEquals(first,restarted.resolve(correctedTime,0,false)!!.readBytes())
        assertThrows(IllegalArgumentException::class.java) { restarted.save(eventKey,byteArrayOf(),true,false) }
        assertArrayEquals(first,restarted.resolve(eventKey,0,false)!!.readBytes())
        val replacement=restarted.save(eventKey,second,true,false)
        assertNotEquals(posterModelId(selected,1),posterModelId(replacement,2))
        assertArrayEquals(second,restarted.resolve(eventKey,0,false)!!.readBytes())
        assertTrue(replacement.delete())
        assertArrayEquals(second,restarted.resolve(correctedTime,0,false)!!.readBytes())
    }

    @Test fun cachedAiCandidateCanBeApprovedWithoutGeneration() = runBlocking {
        val store=PosterStore(folder.newFolder(),folder.newFolder())
        val result=AiCached(0,20,"https://www.ufc.com/art.jpg","https://www.ufc.com/event/card")
        val lookup=AiLookup(AiTask.UFC,"test","test",AiModel.SEARCH,{error("Unexpected free lookup")},{error("Unexpected generation")})
        val candidate=resolveLocal(true,lookup,result)?.result
        assertEquals(result,candidate)
        val mockedDownload=mapOf(result.value to image("blue"))
        val bytes=mockedDownload.getValue(candidate?.value)
        store.save(eventKey,bytes,true,false)
        assertArrayEquals(bytes,store.resolve(eventKey,99,false)!!.readBytes())
    }
}
