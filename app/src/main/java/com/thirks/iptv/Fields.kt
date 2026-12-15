package com.thirks.iptv

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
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
                fm.moveFocus(if (e.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up) } else false })
}

/** Fire TV uses a selectable button and a native text-entry dialog, avoiding D-pad traps in inline editors. */
@Composable
fun ProviderField(value: String, onChange: (String) -> Unit, label: String,
                  modifier: Modifier = Modifier, password: Boolean = false, uri: Boolean = false, compact:Boolean=false) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tv = isTelevision(context)
    if (!tv) {
        TvField(value, onChange, label, modifier, password, uri)
        return
    }
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.material3.OutlinedButton(
        onClick = {
            showTvEditor(context, value, label, password, uri, onChange)
        },
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        contentPadding=if(compact) PaddingValues(horizontal=10.dp,vertical=3.dp) else androidx.compose.material3.ButtonDefaults.ContentPadding,
        border = androidx.compose.foundation.BorderStroke(if (focused) 2.dp else 1.dp,
            if (focused) androidx.compose.ui.graphics.Color(0xFF38BDF8) else androidx.compose.ui.graphics.Color(0xFF64748B)),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = if (focused) androidx.compose.ui.graphics.Color(0xFF155D91) else androidx.compose.ui.graphics.Color(0xFF14263C),
            contentColor = androidx.compose.ui.graphics.Color.White)
    ) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
            if(compact) Text(if(value.isBlank()) label else "$label: "+if(password) "••••••••" else value,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.labelLarge)
            else {
            Text(label, color = androidx.compose.ui.graphics.Color(0xFF38BDF8))
            Text(if (value.isEmpty()) "Press OK to enter" else if (password) "••••••••" else value,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

fun isTelevision(context: android.content.Context): Boolean {
    val pm = context.packageManager
    val mode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
    return mode == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
        pm.hasSystemFeature("android.software.leanback") || pm.hasSystemFeature("amazon.hardware.fire_tv")
}

internal fun showTvEditor(context: android.content.Context, value: String, label: String,
                          password: Boolean, uri: Boolean, onChange: (String) -> Unit) {
    val editor = android.widget.EditText(context).apply {
        setSingleLine(true)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or when {
            password -> android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            uri -> android.text.InputType.TYPE_TEXT_VARIATION_URI
            else -> android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        setText(value)
        setSelection(text.length)
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    }
    val dialog = android.app.AlertDialog.Builder(context)
        .setTitle(label).setView(editor)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ -> onChange(editor.text.toString()) }
        .create()
    editor.setOnEditorActionListener { _, action, _ ->
        if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
            onChange(editor.text.toString()); dialog.dismiss(); true
        } else false
    }
    dialog.setOnShowListener {
        editor.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        editor.post {
            (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }
    dialog.show()
}
