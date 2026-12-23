package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoreRecoveryTest {
    @get:Rule val folder=TemporaryFolder()

    @Test fun keepsOriginalBytesAndRecoversLegacyWithoutClobberingBackups() {
        val dir=folder.root
        File(dir,"state.legacy.json").writeText("""{"active":"saved"}""")
        var warnings=0
        fun load(text:String)=Store.recoverState(dir,text.toByteArray()) { warnings++ }
        assertEquals("ok",load("""{"active":"ok"}""").active)
        assertEquals(0,warnings)
        repeat(2) { assertEquals("saved",load("{").active) }
        assertEquals(2,dir.list()!!.size)
        load("null")
        assertEquals("{",File(dir,"state.corrupt.json").readText())
        assertEquals("null",File(dir,"state.corrupt.1.json").readText())
        assertEquals(3,warnings)
    }

    @Test fun noResetIfPreservationFails() {
        val missing=File(folder.root,"missing")
        assertThrows(java.io.IOException::class.java) {
            Store.recoverState(missing,byteArrayOf()) { fail("Reset without backup") }
        }
    }
}
