package com.thirks.iptv

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Match approximately 4:3 content inside a 16:9 raster, rejecting black or near-black scenes. */
internal fun hasEmbeddedSideBars(pixels: IntArray, width: Int, height: Int): Boolean {
    if (width < 32 || height < 16 || pixels.size != width * height) return false
    fun light(x: Int, y: Int): Int {
        val value = pixels[y * width + x]
        return (value shr 16 and 255) * 3 + (value shr 8 and 255) * 6 + (value and 255)
    }
    val edgeWidth = width / 10
    var edgeDark = 0
    var edgeCount = 0
    var interiorLit = 0
    var interiorCount = 0
    for (y in height / 6 until height * 5 / 6) {
        for (x in 0 until edgeWidth) {
            if (light(x, y) < 180) edgeDark++
            if (light(width - 1 - x, y) < 180) edgeDark++
            edgeCount += 2
        }
        for (x in width / 6 until width * 5 / 6) {
            if (light(x, y) > 380) interiorLit++
            interiorCount++
        }
    }
    return edgeDark * 100 >= edgeCount * 98 && interiorLit * 10 >= interiorCount * 6
}

/** Three tiny samples, only when requested. Secure or unavailable surfaces fail closed. */
internal suspend fun detectEmbeddedSideBars(view: View): Boolean {
    if (view.height <= 0 || view.width.toFloat() / view.height !in 1.72f..1.83f) return false
    repeat(3) { index ->
        if (index > 0) delay(250)
        if (!view.isAttachedToWindow) return false
        val bitmap = when {
            view is TextureView && view.isAvailable -> runCatching { view.getBitmap(64, 36) }.getOrNull()
            Build.VERSION.SDK_INT >= 24 && view is SurfaceView -> copySurface(view)
            else -> null
        } ?: return false
        val result = try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            hasEmbeddedSideBars(pixels, bitmap.width, bitmap.height)
        } finally { bitmap.recycle() }
        if (!result) return false
    }
    return true
}

@RequiresApi(24)
private suspend fun copySurface(view: SurfaceView): Bitmap? = suspendCancellableCoroutine { continuation ->
    if (!view.holder.surface.isValid) { continuation.resume(null); return@suspendCancellableCoroutine }
    val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
    try {
        PixelCopy.request(view, bitmap, { status ->
            if (status == PixelCopy.SUCCESS && continuation.isActive) continuation.resume(bitmap)
            else {
                bitmap.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        bitmap.recycle()
        continuation.resume(null)
    }
}
