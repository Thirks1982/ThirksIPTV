package com.thirks.iptv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Recovery and updates must remain usable even if ART rejects MainActivityKt.
@Composable fun RemoteButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Button(onClick=onClick, modifier=modifier.onFocusChanged { focused=it.hasFocus }, shape=RoundedCornerShape(18.dp), colors=ButtonDefaults.buttonColors(containerColor=if(focused) Color.White else Theme.panel.copy(alpha=0.74f), contentColor=if(focused) Color(0xFF091321) else Color.White), border=BorderStroke(if(focused) 2.dp else 1.dp, if(focused) Color.White else Color(0x405E829D)), content={ CompositionLocalProvider(LocalContentColor provides if(focused) Color.Black else Color.White) { content(this@Button) } })
}
