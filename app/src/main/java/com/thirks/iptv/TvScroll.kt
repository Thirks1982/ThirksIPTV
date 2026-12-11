package com.thirks.iptv

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch

/** Remote support for long screens: Up/Down moves focus if there is something to focus, otherwise scrolls the page. */
@Composable
fun Modifier.tvScroll(state: ScrollState): Modifier {
    val fm = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    return this.onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) false else when (e.key) {
            Key.DirectionDown -> { if (!fm.moveFocus(FocusDirection.Down)) scope.launch { state.animateScrollTo((state.value + 120).coerceIn(0, state.maxValue)) }; true }
            Key.DirectionUp -> { if (!fm.moveFocus(FocusDirection.Up)) scope.launch { state.animateScrollTo((state.value - 120).coerceIn(0, state.maxValue)) }; true }
            else -> false
        }
    }
}
