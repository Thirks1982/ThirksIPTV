package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.CancellationException

class CatalogueRowsTest {
    @Test fun largeArrayKeepsOrderAndScalarValues() {
        val text = (1..20000).joinToString(",", "[", "]") {
            """{"stream_id":$it,"name":"A, B","other":[{"nested":true}],"missing":null}"""
        }
        val ids = catalogueRows(text.reader()) {
            assertEquals("A, B", it["name"].asString)
            it["stream_id"].asInt
        }
        assertEquals((1..20000).toList(), ids)
        assertTrue(catalogueRows("[]".reader()) { it }.isEmpty())
    }

    @Test fun rejectsMalformedOrInterruptedArraysBeforePublication() {
        for (input in listOf("", "[{}", "[{},null]", "[{bad:1}]", "[{},]", "{}","[{}] []")) {
            assertThrows(Exception::class.java) { catalogueRows(input.reader()) { it } }
        }
        val interrupted = object : StringReader("[{},{}]") {
            override fun read(buffer:CharArray, off:Int, len:Int):Int {
                if (readOnce) throw IOException()
                readOnce=true
                return super.read(buffer,off,4)
            }
            var readOnce=false
        }
        assertThrows(IOException::class.java) { catalogueRows(interrupted) { it } }
        var parsed=0
        assertThrows(CancellationException::class.java) {
            catalogueRows("[{},{}]".reader(), { if(parsed==1) throw CancellationException() }) { parsed++ }
        }
        assertEquals(1,parsed)
    }
}
