package com.thirks.iptv
import androidx.compose.runtime.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable fun SettingsButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Button(onClick=onClick,modifier=modifier.onFocusChanged { focused=it.isFocused },enabled=enabled,
        colors=ButtonDefaults.buttonColors(containerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.panel else Color(0xFF263747),contentColor=Color.White),
        border=BorderStroke(if(focused) 2.dp else 1.dp,if(focused && Theme.midnight) Theme.focusOutline else if(focused) Color(0xFF38BDF8) else Color(0xFF64748B)),content=content)
}
@Composable fun SettingsChip(selected:Boolean,onClick:()->Unit,label:@Composable ()->Unit) {
    var focused by remember { mutableStateOf(false) }
    FilterChip(selected=selected,onClick=onClick,label=label,modifier=Modifier.onFocusChanged { focused=it.isFocused },
        colors=FilterChipDefaults.filterChipColors(containerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.panel else Color(0xFF263747),selectedContainerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.midnightSelection else Color(0xFF455C70),labelColor=Color.White,selectedLabelColor=Color.White),
        border=BorderStroke(if(focused) 2.dp else 1.dp,if(focused && Theme.midnight) Theme.focusOutline else if(focused) Color(0xFF38BDF8) else if(selected) Color.White else Color(0xFF64748B)))
}
