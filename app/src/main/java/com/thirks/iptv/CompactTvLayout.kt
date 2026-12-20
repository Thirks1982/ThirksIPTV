package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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
    cornerRadius: Dp = if (control) 9.dp else 10.dp
): Modifier {
    val shape=RoundedCornerShape(cornerRadius)
    val fill=when {
        !enabled && !quiet -> Theme.panel.copy(alpha=0.20f)
        selected && enabled -> if(Theme.midnight) Theme.midnightSelection else Color(0xFF304C66)
        control && !quiet -> if(Theme.midnight) Theme.panel else Theme.panel.copy(alpha=0.65f)
        else -> Color.Transparent
    }
    val outline=when {
        focused && enabled -> Theme.focusOutline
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

/** Same existing menu, catalogue state, refresh and group management actions on one line.
 * A narrower TV or larger user typography may scroll the action group rather than clip controls.
 * Search only opens the keyboard on explicit Select, not on remote focus.
 */
@Composable internal fun CompactCatalogueHeader(
    title:String,state:CatalogueState,index:CatalogueIndex,query:String,
    onMenu:()->Unit,onQuery:(String)->Unit,onCategory:()->Unit,onGroups:()->Unit,
    clock:@Composable ()->Unit
) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(bottom=CompactTvLayout.gap),
        horizontalArrangement=Arrangement.spacedBy(CompactTvLayout.gap),
        verticalAlignment=Alignment.CenterVertically) {
        CompactTvControl(onClick=onMenu) {
            Icon(Icons.Filled.Menu,contentDescription="Open navigation",modifier=Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(title)
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement=Arrangement.spacedBy(CompactTvLayout.gap),verticalAlignment=Alignment.CenterVertically) {
            CatalogueSource.values().forEach { option ->
                CompactTvControl(selected=state.source==option,onClick={
                    state.source=option
                    state.selected=null
                    state.returnFocusId=null
                    onCategory()
                    scope.launch { state.grid.scrollToItem(0) }
                }) { Text(option.label) }
            }
            CompactTvControl(onClick={index.request++},enabled=!index.running) { Text("Refresh catalogues") }
            CompactTvControl(onClick={
                showTvEditor(context,query,"Search channels and titles",false,false,onQuery)
            }) { Icon(Icons.Filled.Search,contentDescription="Search",modifier=Modifier.size(18.dp)) }
            if(query.isNotBlank()) {
                Text(query,style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.widthIn(max=100.dp))
                CompactTvControl(onClick={onQuery("")}) {
                    Icon(Icons.Filled.Close,contentDescription="Clear search",modifier=Modifier.size(18.dp))
                }
            }
            CompactTvControl(onClick=onGroups) {
                Icon(Icons.Filled.Settings,contentDescription="Manage groups",modifier=Modifier.size(18.dp))
            }
        }
        androidx.compose.foundation.Image(painterResource(R.drawable.logo_mark),contentDescription="ThirksIPTV",modifier=Modifier.size(24.dp))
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
