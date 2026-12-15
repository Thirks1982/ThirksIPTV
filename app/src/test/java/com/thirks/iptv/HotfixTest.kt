package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class HotfixTest {
    @Test fun cacheTargetsUseGrantedHeapAndLowRamFlag() {
        val cube=cacheBudget(384,false,1900)
        val light=cacheBudget(384,true,1900)
        assertTrue(cube.artMiB>light.artMiB)
        assertEquals(1,light.workers)
        assertEquals(1,cacheBudget(128,false,4096).workers)
        assertTrue(cacheBudget(1024,false,8000).artMiB<=64)
        assertTrue(light.pages<cube.pages && light.prefetch<cube.prefetch)
    }
    @Test fun verificationDiagnosticsKeepOffsetsAndDiscardSecrets() {
        val msg="Verifier rejected class com.thirks.iptv.MainActivityKt at [0x1234] register v321"
        assertEquals(msg,diagnosticMessage(VerifyError(msg)))
        listOf("https://example.invalid/private", "password=private", "token=private",
            "10.12.23.34", "Bearer private", "-----BEGIN PRIVATE KEY-----").forEach {
            assertFalse(diagnosticMessage(VerifyError(it)).contains(it))
        }
        assertFalse(diagnosticMessage(java.io.IOException("private")).contains("private"))
        assertTrue(diagnosticMessage(VerifyError("a".repeat(20000))).length<=16384)
    }
    @Test fun checksRequireKnownFreeSlot() {
        listOf(null,"unknown","1 of 1 in use","0 of 0 in use","-1 of 1 in use").forEach {
            assertFalse(probeSlotAvailable(it))
        }
        assertTrue(probeSlotAvailable("0 of 1 in use"))
        assertFalse(occupied(null))
    }
    @Test fun largeCataloguePreservesSources() {
        val rows=(1..6000).flatMap { i ->
            listOf("EN - ","NF - ").map { tag ->
                Listing(Channel("${tag}Feature $i (2011)","variant-$tag$i",type="movie",streamId="$tag$i"))
            }
        }
        val groups=groupTitles(rows)
        assertEquals(6000,groups.size)
        assertTrue(groups.all { it.listings.size==2 })
    }
}
