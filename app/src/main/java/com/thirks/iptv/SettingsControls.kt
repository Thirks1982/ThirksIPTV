package com.thirks.iptv
import androidx.compose.runtime.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable fun SettingsButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    if (isTelevision(LocalContext.current)) {
        CompactTvControl(onClick, modifier, enabled = enabled, content = content)
        return
    }
    var focused by remember { mutableStateOf(false) }
    Button(onClick=onClick,modifier=modifier.onFocusChanged { focused=it.isFocused },enabled=enabled,
        colors=ButtonDefaults.buttonColors(containerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.panel else Color(0xFF263747),contentColor=Color.White),
        border=BorderStroke(if(focused) 2.dp else 1.dp,if(focused && Theme.midnight) Theme.focusOutline else if(focused) Color(0xFF38BDF8) else Color(0xFF64748B)),content=content)
}
@Composable fun SettingsChip(selected:Boolean,onClick:()->Unit,label:@Composable ()->Unit) {
    if (isTelevision(LocalContext.current)) {
        CompactTvControl(onClick = onClick, selected = selected) { label() }
        return
    }
    var focused by remember { mutableStateOf(false) }
    FilterChip(selected=selected,onClick=onClick,label=label,modifier=Modifier.onFocusChanged { focused=it.isFocused },
        colors=FilterChipDefaults.filterChipColors(containerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.panel else Color(0xFF263747),selectedContainerColor=if(focused) Color(0xFF155D91) else if(Theme.midnight) Theme.midnightSelection else Color(0xFF455C70),labelColor=Color.White,selectedLabelColor=Color.White),
        border=BorderStroke(if(focused) 2.dp else 1.dp,if(focused && Theme.midnight) Theme.focusOutline else if(focused) Color(0xFF38BDF8) else if(selected) Color.White else Color(0xFF64748B)))
}

@Composable
internal fun SettingsCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val tv = isTelevision(LocalContext.current)
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (tv) 36.dp else 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .compactTvFocus(focused)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = Theme.focusOutline, checkmarkColor = Theme.base)
        )
    }
}
