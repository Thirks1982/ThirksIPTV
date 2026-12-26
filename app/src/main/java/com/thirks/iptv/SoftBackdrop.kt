package com.thirks.iptv

import android.content.Context
import android.graphics.Bitmap
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import coil.size.Size
import coil.transform.Transformation

/** A small, cached bitmap for the decorative background behind TV content. */
internal fun softBackdropRequest(context: Context, url: String): ImageRequest.Builder =
    homeImageRequest(context, url, fade = 180)
        .size(160, 90)
        .scale(Scale.FIT)
        .precision(Precision.EXACT)
        .allowHardware(false)
        .transformations(BackdropBlur)

private object BackdropBlur : Transformation {
    override val cacheKey = "thirks-backdrop-blur-2"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        // The request normally supplies a small bitmap. Clamp here as well so unusual sources
        // or a decoder that ignores the requested size cannot multiply the blur work.
        val aspect = input.width.toFloat() / input.height
        val width = minOf(input.width, 160, (90 * aspect).toInt().coerceAtLeast(1))
        val height = minOf(input.height, 90, (160 / aspect).toInt().coerceAtLeast(1))
        val source = Bitmap.createScaledBitmap(input, width, height, true)
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val blurred = blurPixels(pixels,width,height)
        return Bitmap.createBitmap(blurred, width, height, Bitmap.Config.ARGB_8888)
    }
}

/** Rolling vertical sums then a horizontal window. Keep premultiplied sums exact
 * until the final divide so transparent edges match the original 5x5 kernel. */
internal fun blurPixels(pixels: IntArray, width: Int, height: Int): IntArray {
    val columns = IntArray(width * 4)
    val output = IntArray(pixels.size)
    fun accumulate(y: Int, sign: Int) {
        if (y !in 0 until height) return
        for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            val a = (pixel ushr 24) * sign
            val i = x * 4
            columns[i] += a
            columns[i + 1] += (pixel ushr 16 and 255) * a
            columns[i + 2] += (pixel ushr 8 and 255) * a
            columns[i + 3] += (pixel and 255) * a
        }
    }
    accumulate(0,1)
    accumulate(1,1)
    val sum = IntArray(4)
    for (y in 0 until height) {
        accumulate(y - 3,-1)
        accumulate(y + 2,1)
        sum.fill(0)
        val rows = minOf(y + 3,height) - maxOf(y - 2,0)
        for (x in -2 until width) {
            for (i in 0..3) {
                if (x >= 3) sum[i] -= columns[(x-3)*4+i]
                if (x + 2 < width) sum[i] += columns[(x+2)*4+i]
            }
            val a = sum[0]
            if (x < 0 || a == 0) continue
            val count = rows * (minOf(x+3,width) - maxOf(x-2,0))
            output[y*width+x] = ((a/count) shl 24) or ((sum[1]/a) shl 16) or
                ((sum[2]/a) shl 8) or (sum[3]/a)
        }
    }
    return output
}
