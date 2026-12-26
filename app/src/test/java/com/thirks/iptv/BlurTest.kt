package com.thirks.iptv

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class BlurTest {
    @Test fun rollingSumsMatchOriginalKernelIncludingAlphaAndEdges() {
        val random = java.util.Random(24)
        for (w in listOf(1,2,7,160)) for (h in listOf(1,2,5,90)) {
            val pixels = IntArray(w*h) { if (it%4 == 0) 0 else random.nextInt() }
            val expected = IntArray(w*h) { i ->
                val x = i%w
                val y = i/w
                var count = 0
                var alpha = 0
                var red = 0
                var green = 0
                var blue = 0
                for (dy in maxOf(y-2,0)..minOf(y+2,h-1)) for (dx in maxOf(x-2,0)..minOf(x+2,w-1)) {
                    val pixel = pixels[dy*w+dx]
                    val a = pixel ushr 24
                    count++
                    alpha += a
                    red += (pixel ushr 16 and 255)*a
                    green += (pixel ushr 8 and 255)*a
                    blue += (pixel and 255)*a
                }
                if (alpha==0) 0 else ((alpha/count) shl 24) or ((red/alpha) shl 16) or
                    ((green/alpha) shl 8) or (blue/alpha)
            }
            assertArrayEquals(expected,blurPixels(pixels,w,h))
        }
    }
}
