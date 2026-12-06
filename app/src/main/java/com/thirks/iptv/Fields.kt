package com.thirks.iptv

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

/** Single-line field that works with a TV remote: D-pad up/down, and the keyboard's Next, Previous and Done keys, move focus. */
@Composable
fun TvField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
            password: Boolean = false, uri: Boolean = false, last: Boolean = false) {
    val fm = LocalFocusManager.current
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = if (last) ImeAction.Done else ImeAction.Next,
            keyboardType = if (password) KeyboardType.Password else if (uri) KeyboardType.Uri else KeyboardType.Text),
        keyboardActions = KeyboardActions(onNext = { fm.moveFocus(FocusDirection.Down) }, onPrevious = { fm.moveFocus(FocusDirection.Up) }, onDone = { fm.clearFocus() }),
        modifier = modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionDown || e.key == Key.DirectionUp)) {
                fm.moveFocus(if (e.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up); true } else false })
}
