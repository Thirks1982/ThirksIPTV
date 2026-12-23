package com.thirks.iptv

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val cloudLock=Any()
private fun qr(url:String):Bitmap {
    val matrix=QRCodeWriter().encode(url,BarcodeFormat.QR_CODE,600,600)
    val pixels=IntArray(600*600) { if(matrix[it%600,it/600]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels,600,600,Bitmap.Config.ARGB_8888)
}

@Composable
internal fun DropboxSettings() {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val data=remember { BackupData(ctx.applicationContext) }
    var linked by remember { mutableStateOf(Dropbox(ctx).linked) }
    var listing by remember { mutableStateOf<Inventory?>(null) }
    var consent by remember { mutableStateOf<Consent?>(null) }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val vault=remember { DevicePassphrase(ctx.applicationContext) }
    val options=remember { ctx.getSharedPreferences("backup_options",0) }
    var backup by remember { mutableStateOf(Part.manual.filterNot {
        it==Part.VPN && !options.getBoolean("include_profiles",true)
    }.toSet()) }
    var saved by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var once by remember { mutableStateOf(false) }

    fun checkSaved() {
        val result=runCatching { vault.read()!=null }
        saved=result.getOrDefault(false)
        unavailable=result.isFailure
    }
    fun unlock(input:String?):String = input ?: try {
        requireNotNull(vault.read())
    } catch(e:Exception) {
        saved=false
        unavailable=true
        throw CloudFailure("Saved passphrase unavailable. Enter it manually.")
    }
    fun rememberVerified(input:String?):String {
        editing=false
        if(input==null || once) { once=false; return "" }
        return try {
            vault.save(input)
            saved=true
            unavailable=false
            ""
        } catch(e:Exception) {
            checkSaved()
            "\nCould not save this passphrase. Check device storage or forget the unavailable key."
        }
    }
    var preview by remember { mutableStateOf<Archive?>(null) }
    var selected by remember { mutableStateOf(emptySet<Part>()) }
    var confirm by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf("") }

    fun task(action:Dropbox.()->String) {
        if(busy) return
        busy=true
        message="Working…"
        scope.launch {
            try {
                message=withContext(Dispatchers.IO) {
                    synchronized(cloudLock) { Dropbox(ctx.applicationContext).action() }
                }
            } catch(e:CloudFailure) { message=e.safe }
            catch(e:RollbackFailure) { message="Rollback incomplete. Check local storage and settings before continuing." }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { listing=null; message="Operation unverified. Check connection, storage and cleanup passphrase. Refresh before retrying." }
            finally {
                linked=Dropbox(ctx).linked
                busy=false
            }
        }
    }
    fun refresh()=task {
        listing=null
        listing=inventory()
        "Connected"
    }
    LaunchedEffect(Unit) {
        task {
            checkSaved()
            if(linked) listing=inventory()
            ""
        }
    }
    Text((if(linked) "Dropbox linked" else "Disconnected")+" · AES-256-GCM")
    if(message.isNotEmpty()) Text(message,color=Theme.accent)
    if(busy) return
    Text(when {
        unavailable -> "Saved passphrase unavailable · Manual entry required"
        saved -> "Passphrase saved on this device · Automatic unlock"
        else -> "No passphrase saved on this device"
    })
    if(saved || unavailable) TvCommand(onClick={
        password=""
        preview=null
        editing=false
        once=false
        task {
            try { vault.forget(); "Passphrase forgotten. Existing backups still need it." }
            catch(e:Exception) { "Could not confirm removal. Check device storage." }
            finally { checkSaved() }
        }
    }) { Text("Forget passphrase") }
    if(!linked) {
        val request=consent
        if(request==null) {
            RemoteButton(onClick={ consent=Consent() }) { Text("Connect Dropbox") }
        } else {
            Text("Scan with your phone or open Dropbox here. Sign in at www.dropbox.com and enter the one-time code below. Only use a code you requested.")
            val image=remember(request) { qr(request.url).asImageBitmap() }
            val openBrowser:()->Unit={
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(request.url))) }
                    .onFailure { message="Use the QR code on your phone." }
            }
            val finish:()->Unit={
                val entered=code
                code=""
                task {
                    connect(request,entered)
                    consent=null
                    listing=inventory()
                    "Connected"
                }
            }
            val cancel:()->Unit={ consent=null; code="" }
            if(isTelevision(ctx)) {
                val enterFocus=remember(request) { FocusRequester() }
                val finishFocus=remember(request) { FocusRequester() }
                val enterCode:()->Unit={
                    showTvEditor(ctx,code,"One-time code",password=true,uri=false) { code=it }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Image(image,"Dropbox authorisation",Modifier.size(218.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        RemoteButton(modifier=Modifier.focusRequester(enterFocus),onClick=enterCode) { Text(if(code.isBlank()) "Enter one-time code" else "Edit one-time code") }
                        RemoteButton(modifier=Modifier.focusRequester(finishFocus),onClick=if(code.isBlank()) enterCode else finish) { Text("Finish connecting") }
                        TvCommand(onClick=openBrowser) { Text("Open Dropbox in browser") }
                        TvCommand(onClick=cancel) { Text("Cancel") }
                    }
                }
                // Connect leaves composition when the QR appears. Keep focus in the TV pane.
                LaunchedEffect(request,code) {
                    if(code.isBlank()) enterFocus.requestFocus() else finishFocus.requestFocus()
                }
            } else {
                Image(image,"Dropbox authorisation",Modifier.size(218.dp))
                TvCommand(onClick=openBrowser) { Text("Open Dropbox in browser") }
                ProviderField(code,{code=it},"One-time code",password=true)
                RemoteButton(onClick=finish) { Text("Finish connecting") }
                TvCommand(onClick=cancel) { Text("Cancel") }
            }
        }
        return
    }

    val info=listing
    CloudSync.controls(saved)
    if(info!=null) {
        Text("Last backup · "+(info.files.firstOrNull()?.date ?: "None"))
        Text("%.2f / 50 MB · %d / 10 backups · Automatic cleanup".format(info.appBytes/1e6,info.files.size))
        Text("Dropbox %.2f / %.2f GB · %d%%  %s".format(info.used/1e9,info.allocated/1e9,info.percent,info.warning))
    }
    TvCommand(onClick={ refresh() }) { Text("Refresh storage and backups") }
    TvCommand(onClick={
        task {
            val revoked=disconnect()
            CloudSync.unlink()
            listing=null
            preview=null
            password=""
            editing=false
            once=false
            if(revoked) "Disconnected. Backups and restored data retained."
            else "Disconnected locally. Revoke access in Dropbox Connected apps."
        }
    }) { Text("Disconnect") }
    val archive=preview
    val manual=!saved || editing
    val ready=!manual || (password.length>=12 && password.isNotBlank())
    if(archive==null) {
        if(!manual) {
            TvCommand(onClick={ editing=true; once=false }) { Text("Change passphrase") }
            TvCommand(onClick={ editing=true; once=true }) { Text("Use another passphrase once") }
        } else {
            ProviderField(password,{password=it},"Backup passphrase · 12+ characters",password=true)
            Text(if(once) "One use only. Saved passphrase stays unchanged."
                else "Saved locally after a verified backup or successful unlock. Keep a separate copy. Older backups still need their original passphrase for restore and cleanup.")
            if(editing) TvCommand(onClick={ editing=false; once=false; password="" }) { Text("Cancel change") }
        }
        Text("Backup selection · Saved values only · Token-bearing links skipped")
    } else Text("Selective Restore · "+date)
    val choices=if(archive==null) backup else selected
    val available=archive?.entries?.map { it.part }?.toSet() ?: Part.manual
    if(archive!=null && Part.VPN !in available) Text("This backup contains no WireGuard profiles.")
    val all=available
    TvCommand(onClick={
        val next=all
        if(archive==null) options.edit().putBoolean("include_profiles",true).apply()
        if(archive==null) backup=next else selected=next
    },enabled=all.isNotEmpty()) { Text("Select All") }
    val counts=archive?.let { remember(it) { data.counts(it.entries) } }
    Part.values().filter { it in available }.forEach { part ->
        TvCommand(onClick={
            val next=if(part in choices) choices-part else choices+part
            if(archive==null && part==Part.VPN) options.edit().putBoolean("include_profiles",part in next).apply()
            if(archive==null) backup=next else selected=next
        },modifier=Modifier.fillMaxWidth()) {
            Text((if(part in choices) "✓  " else "○  ")+part.title+(counts?.get(part)?.let { " · "+it+" item(s)" } ?: ""))
        }
    }
    if(Part.VPN in choices) Text("Includes private keys. Disconnect the source VPN and disable its auto-connect before handover. Use separate identities for simultaneous connections.")
    if(archive==null) {
        TvCommand(onClick={
            val input=if(manual) password else null
            val parts=backup
            password=""
            task {
                val pass=unlock(input)
                val (captured,summary)=data.capture(parts)
                val bytes=Backup.seal(captured,pass)
                data.validate(Backup.open(bytes,pass))
                publish(bytes,pass)
                val status=rememberVerified(input)
                listing=runCatching { inventory() }.getOrNull()
                val warning=if(listing==null) "\nStorage refresh failed. Refresh before retrying." else ""
                "Verified backup"+status+warning+"\n"+summary+(if(Part.VPN !in parts) "\nWireGuard: 0 exported · sharing off" else "")
            }
        },enabled=ready && backup.isNotEmpty() && info!=null) { Text("Backup Now") }
        Text("Selective Restore · Choose a backup to validate.")
        info?.files?.forEach { file ->
            TvCommand(onClick={
                val input=if(manual) password else null
                password=""
                task {
                    val pass=unlock(input)
                    val bytes=download(file)
                    val decoded=try { data.validate(Backup.open(bytes,pass)) }
                        catch(e:Exception) { throw CloudFailure("Backup validation failed. Check the passphrase or choose another backup. No settings changed.") }
                    selected=decoded.defaultSelection()
                    date=file.date
                    preview=decoded
                    "Backup unlocked · Review categories below"+rememberVerified(input)
                }
            },enabled=ready) { Text(file.date+" · "+file.size/1000+" KB") }
        }
    } else {
        TvCommand(onClick={confirm=true},enabled=selected.isNotEmpty()) { Text("Review restore") }
        TvCommand(onClick={preview=null; message=""}) { Text("Cancel restore") }
        if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Confirm restore")},
            text={Text("Replace saved values for "+selected.joinToString { it.title }+"? Missing settings are kept. Automatic sync will stay off until you turn it back on."+
                (if(Part.ACCOUNT in selected) " A changed account clears the old catalogue. Refresh it after restore." else "")+
                (if(Part.VPN in selected) " VPN profiles are added inactive. Confirm the source VPN is disconnected and will stay off." else ""))},
            dismissButton={TvCommand(onClick={confirm=false}) { Text("Cancel") }},
            confirmButton={RemoteButton(onClick={
                confirm=false
                val parts=selected
                task {
                    CloudSync.pauseForRestore()
                    val summary=data.restore(archive,parts)
                    CloudSync.changed()
                    preview=null
                    "Restore complete\n"+summary+(if(Part.VPN in parts) "\nFind imported profiles in Settings → VPN. Connect manually." else "\nWireGuard: 0 restored · category not selected")
                }
            }) { Text("Confirm and restore") }})
    }
}
