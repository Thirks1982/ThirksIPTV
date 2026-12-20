package com.thirks.iptv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun TypefaceSetting() {
    var choosing by remember { mutableStateOf(false) }
    val tv = isTelevision(LocalContext.current)
    val buttonFocus = remember { FocusRequester() }
    var restoreFocus by remember { mutableStateOf(false) }
    fun close() {
        choosing = false
        restoreFocus = true
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Typeface", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        SettingsButton(onClick = { choosing = true }, modifier = Modifier.focusRequester(buttonFocus)) {
            Text(Theme.typeface.label)
        }
    }
    if (choosing) {
        var draft by remember { mutableStateOf(Theme.typeface) }
        val initialFocus = remember { FocusRequester() }
        val typography = (if (tv) Theme.tvTypography() else androidx.compose.material3.Typography())
            .withTypeface(draft)
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text("Typeface") },
            text = {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppTypeface.entries.forEach { option ->
                        var focused by remember { mutableStateOf(false) }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = if (tv) 36.dp else 48.dp)
                                .then(if (option == Theme.typeface) Modifier.focusRequester(initialFocus) else Modifier)
                                .onFocusChanged { focused = it.isFocused }
                                .compactTvFocus(focused)
                                .selectable(draft == option, role = Role.RadioButton) { draft = option }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(option.label, Modifier.weight(1f), style = typography.bodyMedium)
                            RadioButton(selected = draft == option, onClick = null)
                        }
                    }
                    Text("Live TV", style = typography.titleLarge)
                    Text("Evening news · 18:30", style = typography.bodyMedium)
                }
                if (tv) LaunchedEffect(Unit) { initialFocus.requestFocus() }
            },
            dismissButton = { SettingsButton(onClick = { close() }) { Text("Cancel") } },
            confirmButton = {
                SettingsButton(onClick = { Theme.changeTypeface(draft); close() }) { Text("Apply") }
            }
        )
    }
    if (!choosing && restoreFocus) LaunchedEffect(Unit) {
        if (tv) buttonFocus.requestFocus()
        restoreFocus = false
    }
}
