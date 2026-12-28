package com.thirks.iptv

import android.content.Context
import android.graphics.Bitmap
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import coil.size.Size
import coil.transform.Transformation

/** A small, cached bitmap for the decorative background behind TV content. */
internal fun softBackdropRequest(context: Context, url: String, gpu:Boolean=false): ImageRequest.Builder =
    homeImageRequest(context, url, fade = 180)
        .size(160, 90)
        .scale(Scale.FIT)
        .precision(Precision.EXACT)
        .allowHardware(gpu)
        .apply { if(!gpu) transformations(BackdropBlur) }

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
        val blurred = IntArray(pixels.size)
        // Keep the exact alpha-weighted box filter, sliding by one column.
        for (y in 0 until height) {
            var alpha=0
            var red=0
            var green=0
            var blue=0
            var count=0
            fun column(x:Int,sign:Int) {
                if(x !in 0 until width) return
                for(row in maxOf(y-2,0)..minOf(y+2,height-1)) {
                    val pixel=pixels[row*width+x]
                    val a=(pixel ushr 24)*sign
                    alpha+=a
                    red+=((pixel ushr 16) and 255)*a
                    green+=((pixel ushr 8) and 255)*a
                    blue+=(pixel and 255)*a
                    count+=sign
                }
            }
            column(0,1)
            column(1,1)
            for(x in 0 until width) {
                column(x-3,-1)
                column(x+2,1)
                blurred[y*width+x]=if(alpha==0) 0 else ((alpha/count) shl 24) or
                    ((red/alpha) shl 16) or ((green/alpha) shl 8) or (blue/alpha)
            }
        }
        return Bitmap.createBitmap(blurred, width, height, Bitmap.Config.ARGB_8888)
    }
}
