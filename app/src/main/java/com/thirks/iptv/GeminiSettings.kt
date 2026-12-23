package com.thirks.iptv

import android.content.Context
import android.util.Base64
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

private class GeminiKey(context:Context) {
    // Deliberately outside the Dropbox schema. A separate alias isolates key loss.
    private val prefs=context.getSharedPreferences("gemini_local",0)
    private val alias="thirks.gemini.key.v1"
    val saved get()=prefs.contains("sealed")
    val enabled get()=saved && prefs.getBoolean("enabled",false)

    fun save(input:String) {
        val key=input.trim()
        require(key.length in 1..256 && key.all { it.code in 33..126 })
        val device=deviceKey(alias,true)
        val bytes=PassphraseCipher.seal(device,key)
        check(PassphraseCipher.open(device,bytes)==key)
        check(prefs.edit().putString("sealed",Base64.encodeToString(bytes,Base64.NO_WRAP))
            .putBoolean("enabled",false).commit())
    }
    fun read():String {
        check(enabled)
        val bytes=Base64.decode(requireNotNull(prefs.getString("sealed",null)),Base64.NO_WRAP)
        return PassphraseCipher.open(deviceKey(alias,false),bytes)
    }
    fun enable(value:Boolean) { check(prefs.edit().putBoolean("enabled",value && saved).commit()) }
    fun remove() { check(prefs.edit().clear().commit()) }
}

@Composable
internal fun GeminiSettings() {
    val ctx=LocalContext.current.applicationContext
    val store=remember(ctx) { GeminiKey(ctx) }
    val scope=rememberCoroutineScope()
    var saved by remember { mutableStateOf(store.saved) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var draft by remember { mutableStateOf("") }
    var confirmRemoval by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    fun runAction(action:suspend ()->String) {
        if(busy) return
        busy=true
        note="Working…"
        scope.launch {
            try {
                note=withContext(Dispatchers.IO) { action() }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { note="Could not access the device key. Check the key or save it again." }
            finally {
                saved=store.saved
                enabled=store.enabled
                busy=false
            }
        }
    }
    Text("Gemini API",style=MaterialTheme.typography.titleMedium,color=Theme.accent)
    Text(if(saved) "API key saved · Encrypted on this device only" else "No key saved · Enter a Gemini API key from Google AI Studio.")
    Text("Keys stay out of Dropbox. Saving a new key switches Gemini off.")
    Text("Test connection sends your key to Google to list models. No prompts, library data or scheduled requests.")
    ProviderField(draft,{ if(!busy) { draft=it; note="" } },if(saved) "Replacement Gemini API key" else "Gemini API key",password=true)
    SettingsButton(enabled=!busy && draft.isNotBlank(),onClick={
        val input=draft
        draft=""
        runAction { store.save(input); "Key saved. Enable Gemini to test it." }
    }) { Text(if(saved) "Replace key" else "Save key") }
    SettingsButton(enabled=saved && !busy,onClick={
        val next=!enabled
        runAction { store.enable(next); if(next) "Ready to test." else "Gemini disabled." }
    }) { Text(if(enabled) "Gemini · On" else "Gemini · Off") }
    SettingsButton(enabled=enabled && !busy && draft.isEmpty(),onClick={
        runAction { GeminiApi.check(store.enabled,store.read()) }
    }) { Text("Test connection") }
    if(saved) SettingsButton(enabled=!busy,onClick={ confirmRemoval=true }) { Text("Remove saved Gemini key") }
    if(confirmRemoval) androidx.compose.material3.AlertDialog(
        onDismissRequest={ confirmRemoval=false },
        title={ Text("Remove Gemini key?") },
        text={ Text("This disables Gemini and removes the key from this device. The key remains active at Google.") },
        dismissButton={ SettingsButton(onClick={ confirmRemoval=false }) { Text("Cancel") } },
        confirmButton={ SettingsButton(onClick={
            confirmRemoval=false
            draft=""
            runAction { store.remove(); "Key removed. Gemini disabled." }
        }) { Text("Remove key") } }
    )
    if(note.isNotEmpty()) Text(note)
}
