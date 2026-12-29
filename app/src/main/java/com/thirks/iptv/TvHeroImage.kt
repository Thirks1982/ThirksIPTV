package com.thirks.iptv

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil.imageLoader
import coil.size.Scale
import kotlinx.coroutines.ensureActive

private const val TMDB_IMAGES = "https://image.tmdb.org/t/p/"

internal fun tvHeroSources(hero: String, backdrop: String, catalogue: String, tile: String, poster: String): List<String> {
    val landscapes = listOf(hero, backdrop, catalogue, tile).filter { it != poster }.flatMap { url ->
        val path = url.removePrefix(TMDB_IMAGES)
        if (url.startsWith(TMDB_IMAGES) && path.substringBefore('/') in listOf("w300", "w780") && '/' in path)
            listOf(TMDB_IMAGES + "w1280/" + path.substringAfter('/'), url)
        else listOf(url)
    }
    return (landscapes + poster).filter { it.startsWith("https://") || it.startsWith("http://") }.distinct()
}

// Keep a modest crop on wide art. A poster must fit vertically, even on an ultra-wide banner.
internal fun tvHeroWidth(width: Int, height: Int, frameWidth: Int, frameHeight: Int): Float {
    if (width <= 0 || height <= 0 || frameWidth <= 0 || frameHeight <= 0) return 0f
    val ratio = width.toFloat() / height
    val crop = if (ratio >= 1.4f) 2f else 1f
    return minOf(frameWidth.toFloat(), width * 1.25f, frameHeight * ratio * crop)
}

@Composable
internal fun BoxScope.TvHeroImage(urls: List<String>, active: Boolean) {
    val context = LocalContext.current
    var art by remember(urls) { mutableStateOf<Bitmap?>(null) }
    var complete by remember(urls) { mutableStateOf(false) }
    LaunchedEffect(urls, active) {
        if (!active || complete) return@LaunchedEffect
        var best = 0
        for (url in urls) {
            val request = homeImageRequest(context, url).size(1280, 720).scale(Scale.FIT).build()
            val result = context.imageLoader.execute(request)
            ensureActive()
            val image = ((result as? coil.request.SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: continue
            val landscape = image.width >= image.height * 1.4f
            val score = if (landscape) image.width else minOf(image.width, 320)
            if (score > best) {
                best = score
                art = image
            }
            if (landscape && image.width >= 960) break
        }
        complete = true
    }
    val bitmap = art ?: return
    BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
        val width = with(LocalDensity.current) {
            tvHeroWidth(bitmap.width, bitmap.height, constraints.maxWidth, constraints.maxHeight).toDp()
        }
        val landscape = bitmap.width >= bitmap.height * 1.4f
        val crop = landscape && bitmap.height * 1.25f >= constraints.maxHeight
        Box(Modifier.width(width).fillMaxHeight()) {
            Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.matchParentSize(),
                alignment = if (landscape) BiasAlignment(1f, -.45f) else Alignment.Center,
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
            if (landscape) Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to Color(0xFF060F20), .32f to Color.Transparent)))
        }
    }
}
