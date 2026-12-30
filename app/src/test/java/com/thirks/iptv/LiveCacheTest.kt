package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class LiveCacheTest {
    @get:Rule val folder=TemporaryFolder()
    private val channel=Channel("UK: Test HD","https://example.invalid/private-token","Sports",streamId="123")
    private val rows=listOf(channel,channel.copy(name="Test SD",url="b"))

    @Test fun restoreRebindsAndRespectsSiblingChanges() {
        val file=folder.newFile()
        val built=LiveIndexCache.prepare(rows,file) {}
        assertFalse(built.hit)
        assertFalse(file.readText().contains("private-token"))
        assertEquals(1,built.keys.values.distinct().size)
        val restored=LiveIndexCache.prepare(rows,file) { fail("unexpected rebuild") }
        assertEquals(built.copy(hit=true),restored)
        val decorated=rows.map { it.copy(logo="new") }
        assertEquals(decorated,LiveIndexCache.prepare(decorated,file) {}.keys.keys.toList())
        val changed=rows+channel.copy(name="US: Test",url="c")
        val rebuilt=LiveIndexCache.prepare(changed,file) {}
        assertFalse(rebuilt.hit)
        assertEquals(3,rebuilt.keys.values.distinct().size)
        assertFalse(LiveIndexCache.prepare(changed.reversed(),file) {}.hit)
    }

    @Test fun damagedCacheAndChangedInputsRebuild() {
        val file=folder.newFile()
        val data=LiveIndexCache.prepare(rows,file) {}
        file.writeBytes(file.readBytes().apply { this[lastIndex]=last().inc() })
        assertEquals(data,LiveIndexCache.prepare(rows,file) {})
        file.writeBytes(file.readBytes().take(40).toByteArray())
        assertEquals(data,LiveIndexCache.prepare(rows,file) {})
        for(c in listOf(channel.copy(group="French"),channel.copy(country="US"),channel.copy(tvgId="t"),
            channel.copy(name="Other"),channel.copy(url="u"),channel.copy(streamId="1"),channel.copy(sourceVariant="v"))) {
            assertFalse(LiveIndexCache.prepare(listOf(c,rows.last()),file) {}.hit)
            assertFalse(LiveIndexCache.prepare(rows,file) {}.hit)
        }
    }

    @Test fun sharedNameResolvesLanguageAndPreservesIdentifiers() {
        val variants=List(600) { channel.copy(group=if(it==0) "English" else "Sports",streamId="$it") }
        val updates=mutableListOf<LiveProgress>()
        val data=LiveIndexCache.prepare(variants,folder.newFile()) { updates.add(it) }
        assertEquals("name:uk|english|test",data.keys.values.distinct().single())
        assertEquals(600,updates.last().done)
        assertEquals(updates.map { it.percent }.sorted(),updates.map { it.percent })
        val digest=MessageDigest.getInstance("SHA-256").digest("${channel.url}|123|".toByteArray())
        assertEquals(digest.joinToString("") { "%02x".format(it) },LiveIdentity.source(channel))
    }
}
