package com.thirks.iptv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal data class PosterFrame(val zoom:Int=100,val x:Int=0,val y:Int=0,val wide:Boolean=false) {
    fun move(dx:Int,dy:Int)=copy(zoom=maxOf(zoom,110),x=(x+dx).coerceIn(-5,5),y=(y+dy).coerceIn(-5,5))

    fun window(w:Int,h:Int):List<Int> {
        val ratio=if(wide) 16.0/9 else w.toDouble()/h
        val width=(minOf(w.toDouble(),h*ratio)*100/zoom).roundToInt().coerceIn(1,w)
        val height=(minOf(h.toDouble(),w/ratio)*100/zoom).roundToInt().coerceIn(1,h)
        // Moving the picture right exposes the left side of the source.
        val left=(w-width)*(5-x)/10
        val top=(h-height)*(5-y)/10
        return listOf(left,top,left+width,top+height)
    }

    fun render(bytes:ByteArray):ByteArray {
        if(this==PosterFrame()) return bytes
        val source=posterBitmap(bytes)
        try {
            val (l,t,r,b)=window(source.width,source.height)
            val ratio=if(wide) 16.0/9 else source.width.toDouble()/source.height
            val edge=maxOf(source.width,source.height).coerceIn(960,1600)
            val w=if(ratio>=1) edge else (edge*ratio).roundToInt()
            val h=if(ratio>=1) (edge/ratio).roundToInt() else edge
            val output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            try {
                Canvas(output).drawBitmap(source,Rect(l,t,r,b),Rect(0,0,w,h),Paint(Paint.FILTER_BITMAP_FLAG))
                val stream=ByteArrayOutputStream()
                check(output.compress(Bitmap.CompressFormat.JPEG,94,stream))
                return stream.toByteArray()
            } finally { output.recycle() }
        } finally { source.recycle() }
    }
}

@Composable internal fun FrameControls(frame:PosterFrame,change:(PosterFrame)->Unit) {
    DetailActions {
        DetailCommand(enabled=frame.zoom>100,onClick={ change(frame.copy(zoom=frame.zoom-10)) }) { Text("−") }
        Text("${frame.zoom}%")
        DetailCommand(enabled=frame.zoom<300,onClick={ change(frame.copy(zoom=frame.zoom+10)) }) { Text("+") }
        DetailCommand(onClick={ change(PosterFrame()) }) { Text("Reset") }
    }
    DetailActions {
        DetailCommand(onClick={ change(frame.move(-1,0)) }) { Text("←") }
        DetailCommand(onClick={ change(frame.move(1,0)) }) { Text("→") }
        DetailCommand(onClick={ change(frame.move(0,-1)) }) { Text("↑") }
        DetailCommand(onClick={ change(frame.move(0,1)) }) { Text("↓") }
    }
    DetailCommand(onClick={ change(frame.copy(wide=!frame.wide)) }) {
        Text(if(frame.wide) "Use original proportions" else "Crop to 16:9")
    }
}

@Composable internal fun PosterCropPreview(bytes:ByteArray,frame:PosterFrame) {
    val bitmap by key(bytes) {
        produceState<Bitmap?>(null,bytes) {
            value=withContext(Dispatchers.Default) { runCatching { posterBitmap(bytes) }.getOrNull() }
        }
    }
    val source=bitmap
    if(source==null) {
        FlexibleFightImage(bytes,"Original poster",Modifier.fillMaxWidth(),320)
        return
    }
    val image=remember(source) { source.asImageBitmap() }
    val ratio=if(frame.wide) 16f/9f else source.width.toFloat()/source.height
    Box(Modifier.fillMaxWidth().heightIn(max=260.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.aspectRatio(ratio)) {
            val (left,top,right,bottom)=frame.window(source.width,source.height)
            drawImage(image,srcOffset=IntOffset(left,top),srcSize=IntSize(right-left,bottom-top),
                dstSize=IntSize(size.width.roundToInt().coerceAtLeast(1),size.height.roundToInt().coerceAtLeast(1)))
        }
    }
}
