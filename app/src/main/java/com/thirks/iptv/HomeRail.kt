package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal fun homeRailDelay(target: String?, expanded: Boolean): Long? =
    if (target != null && !expanded) 2_000L else null

/** One focus tree for both widths. Changing labels never replaces the focused button. */
@Composable
internal fun BoxScope.TvRail(
    tabs: List<String>, navigation: HomeNavigation?, content: FocusRequester,
    menu: Boolean, setMenu: (Boolean) -> Unit, select: (String) -> Unit, current: String, browse: TvBrowseState?, competitions: (() -> Unit)? = null
) {
    val first = remember { FocusRequester() }
    var target by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    val latestMenu by rememberUpdatedState(setMenu)
    fun close() {
        expanded = false
        target = null
        setMenu(false)
        val saved = browse?.last ?: navigation?.lastFocus?.let { navigation.requesters[it] }
        (saved ?: content).requestFocus()
    }
    LaunchedEffect(menu) {
        if (menu && target == null) first.requestFocus()
        if (!menu && target != null) close()
    }
    LaunchedEffect(target) {
        homeRailDelay(target, expanded)?.let { dwell ->
            delay(dwell)
            expanded = true
        }
    }
    LaunchedEffect(menu, interaction, Theme.autoHideMenu) {
        if (menu && Theme.autoHideMenu) {
            delay(8_000)
            close()
        }
    }
    BackHandler(enabled = menu) { close() }
    if (expanded) Box(Modifier.matchParentSize().background(Color(0x61000613)).focusProperties { canFocus = false }.clickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null, onClick = ::close
    ))
    Column(Modifier.align(Alignment.TopStart).padding(start=6.dp, top=8.dp, bottom=8.dp)
        .width(if (expanded) 192.dp else 48.dp).heightIn(max=520.dp)
        .background(Color(0xF011253F), RoundedCornerShape(14.dp))
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            interaction++
            when (event.key) {
                Key.DirectionRight -> { close(); true }
                Key.DirectionLeft -> true
                else -> false
            }
        }.onFocusChanged {
            if (!it.hasFocus && target != null) {
                target = null
                expanded = false
                latestMenu(false)
            }
        }.focusGroup().verticalScroll(rememberScrollState()).padding(4.dp),
        verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp),verticalAlignment=Alignment.CenterVertically) {
            Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark), "ThirksIPTV",
                Modifier.padding(horizontal=8.dp).size(24.dp))
            if (expanded) Text("ThirksIPTV",style=MaterialTheme.typography.titleMedium,color=Color.White)
        }
        val entries = (if (expanded) listOf("") else emptyList()) +
            (if (browse != null) listOf("Catalogues") else if (competitions != null) listOf("Competitions") else emptyList()) + tabs
        entries.forEachIndexed { index, id -> key(id) {
            val focused = target == id
            val shape = RoundedCornerShape(9.dp)
            Row(Modifier.fillMaxWidth().height(40.dp)
                .then(if (id==current) Modifier.focusRequester(first) else Modifier)
                .onPreviewKeyEvent { event ->
                    (index == 0 && event.key == Key.DirectionUp) ||
                        (index == entries.lastIndex && event.key == Key.DirectionDown)
                }
                .onFocusChanged {
                    if (it.isFocused) {
                        target = id
                        latestMenu(true)
                    }
                }
                .background(if (id==current) Theme.midnightSelection else Color.Transparent,shape)
                .border(2.dp,if (focused) Color(0xFFC2F3FF) else Color.Transparent,shape)
                .clickable {
                    when {
                        id=="Competitions" || (competitions!=null && id==current) -> { close(); competitions?.invoke() }
                        id=="Catalogues" || (browse!=null && id==current) -> {
                            close()
                            browse?.open=true
                        }
                        id.isEmpty() || id==current -> close()
                        else -> select(id)
                    }
                },
                verticalAlignment=Alignment.CenterVertically) {
                val label = if (id.isEmpty()) "Close menu" else navLabel(id)
                if(id in servicesByName) ServiceGlyph(servicesByName.getValue(id)) else Icon(if (id.isEmpty()) Icons.Filled.Close else if (id=="Catalogues" || id=="Competitions") Icons.AutoMirrored.Filled.List else navIcon(id),
                    if (expanded) null else label, Modifier.padding(horizontal=9.dp).size(22.dp),
                    tint=if (focused) Color(0xFFC2F3FF) else Color.White)
                if (expanded) Text(label, color=Color.White, maxLines=1, overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.titleMedium)
            }
        } }
    }
}
