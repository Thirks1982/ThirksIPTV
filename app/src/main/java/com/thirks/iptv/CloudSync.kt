package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.util.AtomicFile
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

private class SyncJournal(ctx:Context) {
    private val file=AtomicFile(File(ctx.noBackupFilesDir,"sync-base-v1"))
    private val alias="thirks.sync.base.v1"
    fun read():SyncBase? {
        if(!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists()) return null
        val json=PassphraseCipher.open(deviceKey(alias,false),file.readFully())
        return Gson().fromJson(json,SyncBase::class.java)
    }
    fun write(base:SyncBase) {
        val bytes=PassphraseCipher.seal(deviceKey(alias,true),Gson().toJson(base))
        val stream=file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch(e:Exception) {
            file.failWrite(stream)
            throw e
        }
        check(file.readFully().contentEquals(bytes))
    }
    fun clear()=file.delete()
}

private class RetrySync:Exception()

internal object CloudSync {
    private lateinit var app:Context
    private lateinit var options:SharedPreferences
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var timer:Job?=null
    private var running by mutableStateOf(false)
    private var auto by mutableStateOf(false)
    private var pending by mutableStateOf(false)
    private var last by mutableStateOf(0L)
    private var status by mutableStateOf("")
    private var enabled by mutableStateOf(Part.values().toSet())
    var applied by mutableIntStateOf(0)
        private set
    private var playing=false
    private var generation=0L
    private var retry=15000L
    private val listeners=mutableListOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Synchronized fun start(ctx:Context) {
        if(!::app.isInitialized) {
            app=ctx.applicationContext
            options=app.getSharedPreferences("cloud_sync",0)
            auto=options.getBoolean("automatic",false)
            pending=options.getBoolean("pending",false)
            last=options.getLong("last",0)
            enabled=Part.values().filter { options.getBoolean(it.name,true) }.toSet()
            val data=BackupData(app)
            data.stores.forEach { store ->
                val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
                    if(key==null) changed() else data.category(store,key)?.let { changed(it) }
                }
                listeners.add(listener)
                app.getSharedPreferences(store,0).registerOnSharedPreferenceChangeListener(listener)
            }
            if(android.os.Build.VERSION.SDK_INT>=24) runCatching {
                (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .registerDefaultNetworkCallback(object:ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network:Network) { retryPending() }
                    })
            }
        }
        schedule(3000)
    }

    @Synchronized private fun retryPending() { if(pending) schedule(2000) }
    @Synchronized fun changed(part:Part?=null) {
        if(!::app.isInitialized || (part!=null && part !in enabled)) return
        generation++
        mark(true)
        schedule(12000)
    }
    private fun mark(value:Boolean) {
        if(pending==value) return
        pending=value
        options.edit().putBoolean("pending",value).apply()
    }
    @Synchronized fun playback(active:Boolean) {
        val stopped=playing && !active
        playing=active
        if(stopped) schedule(2000)
    }
    @Synchronized fun foreground() { schedule(3000) }
    @Synchronized fun exit() { playing=false; if(pending) schedule(0) }
    // Called under cloudLock before the first restore write. A queued sync
    // must not publish the restored settings without a new user action.
    @Synchronized fun pauseForRestore() {
        if(playing) throw CloudFailure("Stop playback before restoring settings.")
        timer?.cancel()
        generation++
        auto=false
        check(options.edit().putBoolean("automatic",false).commit())
        status="Review restored settings before syncing."
    }

    @Synchronized fun unlink() {
        timer?.cancel()
        auto=false
        last=0
        status=""
        options.edit().putBoolean("automatic",false).remove("last").apply()
        SyncJournal(app).clear()
    }

    // Only cancel a sleeping timer. A transfer always completes under the same
    // lock used by manual backup, unlink, restore and passphrase changes.
    @Synchronized private fun schedule(wait:Long,manual:Boolean=false) {
        if(!::app.isInitialized || running || (!auto && !manual)) return
        if(manual && playing) {
            status="Stop playback before syncing manually."
            return
        }
        timer?.cancel()
        timer=scope.launch {
            delay(wait)
            val token=synchronized(this@CloudSync) {
                if(!isActive || running || playing || (!manual && !auto)) return@launch
                timer=null
                running=true
                generation
            }
            var again=false
            try {
                synchronized(cloudLock) {
                    if(token!=synchronized(this@CloudSync) { generation } || (!manual && !auto)) return@synchronized
                    status=sync(manual,token)
                    last=System.currentTimeMillis()
                    options.edit().putLong("last",last).apply()
                    retry=15000
                    synchronized(this@CloudSync) { if(generation==token) mark(false) }
                }
            } catch(e:Exception) {
                synchronized(this@CloudSync) { mark(true) }
                again=e is IOException || e is RetrySync || e is SyncConflict
                status=when(e) {
                    is CloudFailure -> e.safe
                    is SyncConflict, is RetrySync -> "Changes detected during sync. Retry pending."
                    is IOException -> "Transfer interrupted or offline. Changes pending."
                    else -> "Sync stopped. Check local storage and encryption keys."
                }
            } finally {
                synchronized(this@CloudSync) {
                    running=false
                    if(generation!=token) schedule(12000)
                    else if(again) {
                        schedule(retry)
                        retry=minOf(900000L,retry*2)
                    }
                }
            }
        }
    }

    private fun sync(manual:Boolean,token:Long):String {
        if(Store.loadingCatalogue) throw RetrySync()
        val cloud=Dropbox(app)
        if(!cloud.linked) throw CloudFailure("Connect Dropbox to sync.")
        val saved=DevicePassphrase(app)
        val pass=runCatching { saved.read() }.getOrNull()
            ?: throw CloudFailure("Save a passphrase by backing up or unlocking a backup.")
        val journal=SyncJournal(app)
        val base=journal.read()
        val data=BackupData(app)
        val converter=SyncRows(data)
        val blocked=mutableSetOf<Part>()
        val selection=enabled
        if(selection.isEmpty()) throw CloudFailure("Choose at least one sync category.")
        val current=data.capture(selection,blocked).first.entries
        val parts=selection-blocked
        val local=converter.split(current)
        val clean=!manual && blocked.isEmpty() && base!=null &&
            base.saveId!=null && base.saveId==saved.saveId && base.matches(local,parts)
        val inventory=lazy { cloud.inventory() }
        val file=if(clean) cloud.syncMetadata() else inventory.value.sync
        if(clean && file!=null && file.rev==base?.revision) return "Sync up to date."
        if(file==null && !base?.revision.isNullOrEmpty()) throw CloudFailure("Sync file missing. Check Dropbox before reconnecting.")
        val remote=if(file==null) emptyMap() else {
            val encrypted=cloud.download(file)
            try {
                val items=decodeSync(Backup.open(encrypted,pass))
                val rows=converter.join(items)
                if(rows.isNotEmpty()) data.validate(Archive(rows))
                val checked=converter.split(rows)
                require(checked.keys==items.filterValues { it.row!=null }.keys)
                items
            } catch(e:Exception) {
                throw CloudFailure("Cannot unlock or validate sync data. Check the saved passphrase. Nothing applied.")
            }
        }
        val seen=base?.confirmed(remote).orEmpty()
        if(!remote.keys.containsAll(seen.keys)) throw CloudFailure("Sync history changed. Check Dropbox before reconnecting.")
        val merged=reconcile(local,remote,seen,parts)
        val conflicts=remote.count { (id,item) ->
            item.part in parts && seen[id]?.version!=item.version &&
                local[id]?.row?.fingerprint()!=seen[id]?.hash &&
                local[id]?.row?.fingerprint()!=item.row?.fingerprint() && merged[id]===item
        }
        val selected=merged.filterValues { it.part in parts }
        val (writes,removals)=converter.changes(current,selected)
        if(writes.isNotEmpty()) data.validate(Archive(writes))
        if(removals.any { it.part==Part.VPN && !Profiles.canRemove(it.key) })
            throw CloudFailure("A deleted VPN profile is active or set as default. Choose another location before syncing.")
        fun guard() {
            synchronized(this) {
                if(token!=generation || playing || (!manual && !auto)) throw RetrySync()
            }
        }
        guard()
        val rev=if(merged!=remote) {
            val info=inventory.value
            if(info.sync?.rev!=file?.rev) throw RetrySync()
            val bytes=Backup.seal(encodeSync(merged),pass)
            if((!manual && info.percent>=95) || info.allocated-info.used<bytes.size ||
                info.appBytes-(file?.size ?: 0)+bytes.size>50_000_000)
                throw CloudFailure("Storage limit reached. Changes pending. Check Dropbox storage.")
            guard()
            val attempts=selected.filter { (id,item) -> item.version!=remote[id]?.version }
                .mapValues { Seen(it.value.version,it.value.row?.fingerprint()) }
            journal.write(SyncBase(file?.rev.orEmpty(),seen,attempts))
            guard()
            cloud.writeSync(bytes,file).rev
        } else file?.rev ?: return "No data to sync."
        guard()
        synchronized(Store) {
            if(writes.isNotEmpty() || removals.isNotEmpty()) {
                if(!manual && HomeDiagnostics.navigating()) throw RetrySync()
                val fresh=data.capture(selection,mutableSetOf()).first.entries
                if(converter.split(fresh).mapValues { it.value.row!!.fingerprint() } !=
                    local.mapValues { it.value.row!!.fingerprint() }) throw RetrySync()
                guard()
                val touched=(writes+removals).map { it.part }.toSet()
                data.restore(Archive(writes),touched,removals)
                applied++
                if(Part.UI in touched) Theme.init(app)
                if(touched.any { it in setOf(Part.WATCH,Part.HISTORY,Part.PROGRESS) }) Library.progressRevision.intValue++
            }
        }
        // cloudLock still serialises transfers. Store readers can resume during disk IO.
        journal.write(SyncBase(rev,seen+selected.mapValues { Seen(it.value.version,it.value.row?.fingerprint()) },
            confirmedState=if(blocked.isEmpty()) stateFingerprint(selected,parts) else null,
            saveId=saved.saveId))
        return when {
            blocked.isNotEmpty() -> "Skipped categories containing session credentials."
            writes.any { it.part==Part.ACCOUNT } -> "Account synced. Refresh the catalogue."
            conflicts>0 -> "Sync complete. Kept Dropbox changes for $conflicts conflicting items."
            else -> "Sync complete."
        }
    }

    @Composable fun controls(saved:Boolean) {
        var expanded by remember { mutableStateOf(false) }
        Text("Encrypted sync · Last successful sync "+if(last==0L) "never" else DateFormat.getDateTimeInstance().format(Date(last)))
        Text(when {
            running -> "Syncing…"
            pending -> "Changes pending"+if(status.isEmpty() || status=="Sync complete.") "" else " · "+status
            else -> status
        })
        if(last==0L) Text("Review sync categories first. Dropbox wins conflicting settings. Replacing the IPTV account clears the local catalogue.")
        TvCommand(enabled=!running && (saved || auto),onClick={
            auto=!auto
            options.edit().putBoolean("automatic",auto).apply()
            if(auto) schedule(0)
        }) { Text("Automatic sync · "+if(auto) "On" else "Off") }
        TvCommand(enabled=saved && !running,onClick={ schedule(0,true) }) { Text("Sync now") }
        if(!saved) Text("First make or unlock a backup to save this device’s passphrase.")
        TvCommand(onClick={ expanded=!expanded }) { Text("Sync categories · "+enabled.size+" selected") }
        if(Part.VPN in enabled) Text("Synced profiles stay inactive. Never use the same WireGuard identity simultaneously on two devices.")
        if(expanded) {
            Text("Sync can replace settings and remove deleted items. On first sync, existing cloud settings take priority.")
            Part.values().forEach { part ->
                TvCommand(enabled=!running,onClick={
                    enabled=if(part in enabled) enabled-part else enabled+part
                    options.edit().putBoolean(part.name,part in enabled).apply()
                    changed()
                }) { Text((if(part in enabled) "✓ " else "○ ")+part.title) }
            }
        }
    }
}
