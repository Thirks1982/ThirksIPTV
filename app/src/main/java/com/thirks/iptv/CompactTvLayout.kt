package com.thirks.iptv

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** TV-only sizing; keep existing density, text size and poster preferences authoritative. */
internal object CompactTvLayout {
    val gap get() = (5 * Theme.tvScale).dp
    val controlHeight get() = (28 * Theme.tvScale).dp
    val cataloguePosterWidth get() = compactCataloguePosterWidth(Theme.posterWidth,Theme.tvScale).dp
}

internal fun compactCataloguePosterWidth(existingWidth:Int,density:Float):Int =
    (existingWidth * 0.8f * density).roundToInt().coerceAtLeast(64)

/** A stable outline, without a scale animation or a border-driven layout shift. */
internal fun Modifier.compactTvFocus(
    focused: Boolean, selected: Boolean = false, enabled: Boolean = true,
    control: Boolean = false, quiet: Boolean = false,
    cornerRadius: Dp = if (control) 9.dp else 10.dp, focusColor: Color = Theme.focusOutline
): Modifier {
    val shape=RoundedCornerShape(cornerRadius)
    val fill=when {
        !enabled && !quiet -> Theme.panel.copy(alpha=0.20f)
        selected && enabled -> if(Theme.midnight) Theme.midnightSelection else Color(0xFF304C66)
        control && !quiet -> if(Theme.midnight) Theme.panel else Theme.panel.copy(alpha=0.65f)
        else -> Color.Transparent
    }
    val outline=when {
        focused && enabled -> focusColor
        quiet -> Color.Transparent
        !enabled -> Color(0x208CA8BF)
        selected || control -> Color(0x556D8BA6)
        else -> Color.Transparent
    }
    return clip(shape).background(fill,shape).border(if(focused) 2.dp else 1.dp,outline,shape)
}

/** Selected state is independent of focus; selectable semantics expose the value to accessibility. */
@Composable internal fun CompactTvControl(
    onClick:()->Unit, modifier:Modifier=Modifier, selected:Boolean?=null, enabled:Boolean=true,
    content:@Composable RowScope.()->Unit
) {
    var focused by remember { mutableStateOf(false) }
    val input=if(selected!=null) Modifier.selectable(selected=selected,enabled=enabled,role=Role.Tab,onClick=onClick)
        else Modifier.clickable(enabled=enabled,role=Role.Button,onClick=onClick)
    Row(modifier.sizeIn(minWidth=CompactTvLayout.controlHeight,minHeight=CompactTvLayout.controlHeight)
        .onFocusChanged { focused=it.isFocused }.compactTvFocus(focused,selected==true,enabled,control=true,quiet=true)
        .then(input).padding(horizontal=(7 * Theme.tvScale).dp,vertical=3.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
        CompositionLocalProvider(LocalContentColor provides if(enabled) Color.White else Color(0xFF8294A5)) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { content(this@Row) }
        }
    }
}

@Composable internal fun CompactCatalogueHeader(title:String, browse:TvBrowseState, clock:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom=CompactTvLayout.gap),
        horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title, style=MaterialTheme.typography.titleLarge, fontWeight=androidx.compose.ui.text.font.FontWeight.Bold, color=Color.White)
        CompactTvControl({ browse.open=true }) {
            Icon(Icons.Filled.Menu,contentDescription=null,modifier=Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Catalogues")
        }
        Spacer(Modifier.weight(1f))
        clock()
    }
}

/** Shared filter styling on TV with the existing Material touch target on phones. */
@Composable
internal fun BrowseChip(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, label: @Composable () -> Unit) {
    if (isTelevision(LocalContext.current)) {
        CompactTvControl(onClick = onClick, modifier = modifier, selected = selected) { label() }
    } else {
        FilterChip(selected = selected, onClick = onClick, modifier = modifier, label = label)
    }
}
