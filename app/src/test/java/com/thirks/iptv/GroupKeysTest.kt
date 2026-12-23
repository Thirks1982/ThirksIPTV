package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors

class GroupKeysTest {
    @Test fun preservesKeysAcrossTypesSourcesAndConcurrentReads() {
        val keys=GroupKeys()
        val account=State(xtream=Xtream(" https://example.org/ ","ü"))
        val playlist=State(playlistUrl="https://example.org/list")
        fun expected(input:String)=java.security.MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
        val a=expected("https://example.org|ü")
        val b=expected(playlist.playlistUrl)
        assertSame(keys.key(account,"live"),keys.key(account,"live"))
        assertEquals("$a:series",keys.key(account,"series"))
        val pool=Executors.newFixedThreadPool(4)
        try {
            List(40) { i -> pool.submit {
                if(i%2==0) assertEquals("$a:live",keys.key(account,"live"))
                else assertEquals("$b:movie",keys.key(playlist,"movie"))
            } }.forEach { it.get() }
        } finally { pool.shutdownNow() }
    }
}
