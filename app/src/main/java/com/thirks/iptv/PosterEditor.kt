package com.thirks.iptv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
