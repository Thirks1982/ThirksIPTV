package com.thirks.iptv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** Only accepts signed APK releases from the project's own public GitHub repository. */
private object AppUpdates {
    private const val repo="Thirks1982/ThirksIPTV"
    private const val maxBytes=300L*1024*1024
    data class Release(val version:String,val code:Long,val url:String,val size:Long,val notes:String,val digest:String,val build:String,val published:String)
    fun installedCode(ctx:Context):Long {
        val p=ctx.packageManager.getPackageInfo(ctx.packageName,0)
        return if(Build.VERSION.SDK_INT>=28) p.longVersionCode else p.versionCode.toLong()
    }
    private fun connection(url:String):HttpExchange=HttpExchange(URL(url)).apply {
        connectTimeout=15000;readTimeout=25000
        header("User-Agent","ThirksIPTV-Updater")
    }
    suspend fun check():Release?=withContext(Dispatchers.IO) {
        val c=connection("https://api.github.com/repos/$repo/releases?per_page=30")
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { SharedHttp.cleanup.execute { c.close() } }
            Dispatchers.IO.asExecutor().execute {
                continuation.resumeWith(runCatching { readRelease(c) })
            }
        }
    }
    private fun readRelease(c:HttpExchange):Release? {
        return try {
            c.header("Accept","application/vnd.github+json")
            check(c.status==200){"GitHub returned HTTP ${c.status}. Try again later."}
            val rows=c.inputStream.bufferedReader().use{JsonParser.parseReader(it).asJsonArray}
            val titlePattern=Regex("""^ThirksIPTV v([0-9]+(?:\.[0-9]+)+) \(code ([0-9]+)\)$""")
            val tagPattern=Regex("""^build-[0-9]+-[0-9]+$""")
            rows.mapNotNull { element ->
                val item=element.asJsonObject
                if(item.get("draft")?.asBoolean==true || item.get("prerelease")?.asBoolean==true) return@mapNotNull null
                val title=titlePattern.matchEntire(item.get("name")?.asString.orEmpty()) ?: return@mapNotNull null
                val tag=item.get("tag_name")?.asString.orEmpty()
                if(!tagPattern.matches(tag)) return@mapNotNull null
                val code=title.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val asset=item.getAsJsonArray("assets")?.map{it.asJsonObject}?.firstOrNull{it.get("name")?.asString=="ThirksIPTV.apk" && it.get("state")?.asString=="uploaded"} ?: return@mapNotNull null
                val url="https://github.com/$repo/releases/download/$tag/ThirksIPTV.apk"
                if(asset.get("browser_download_url")?.asString!=url) return@mapNotNull null
                val size=asset.get("size")?.asLong ?: return@mapNotNull null
                if(size !in 1..maxBytes) return@mapNotNull null
                Release(title.groupValues[1],code,url,size,item.get("body")?.takeIf{!it.isJsonNull}?.asString.orEmpty().take(1200),asset.get("digest")?.takeIf{!it.isJsonNull}?.asString.orEmpty(),tag.removePrefix("build-"),item.get("published_at")?.takeIf{!it.isJsonNull}?.asString.orEmpty())
            }.maxByOrNull{it.code}
        } finally {c.close()}
    }
    private fun directory(ctx:Context)=File(ctx.cacheDir,"app_updates").apply{mkdirs()}
    @Suppress("DEPRECATION")
    private fun verify(ctx:Context,file:File,release:Release) {
        check(file.length()==release.size){"Download incomplete. Try again."}
        if(release.digest.startsWith("sha256:")) {
            val md=MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val bytes=ByteArray(65536);while(true){val n=input.read(bytes);if(n<0)break;md.update(bytes,0,n)} }
            val hash=md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            check(hash.equals(release.digest.substringAfter(":"),true)){"APK checksum did not match."}
        }
        val pm=ctx.packageManager
        val installed=pm.getPackageInfo(ctx.packageName,PackageManager.GET_SIGNATURES)
        val archive=pm.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNATURES) ?: error("Downloaded file is not a valid APK.")
        val code=if(Build.VERSION.SDK_INT>=28) archive.longVersionCode else archive.versionCode.toLong()
        check(archive.packageName==ctx.packageName && code==release.code && code>installedCode(ctx) && archive.versionName==release.version){"APK identity or version did not match the update."}
        val signers=installed.signatures?.map{it.toCharsString()}?.toSet().orEmpty()
        val downloaded=archive.signatures?.map{it.toCharsString()}?.toSet().orEmpty()
        check(signers.isNotEmpty() && signers==downloaded){"APK signing certificate did not match the installed app."}
    }
    suspend fun download(ctx:Context,release:Release,progress:(Float)->Unit):File=withContext(Dispatchers.IO) {
        val dir=directory(ctx)
        val temp=File(dir,"update.part")
        val apk=File(dir,"ThirksIPTV.apk")
        temp.delete();apk.delete()
        val c=connection(release.url)
        try {
            check(c.status==200){"Download returned HTTP ${c.status}."}
            check(c.url.protocol=="https"){"Insecure download redirect refused."}
            var count=0L;var last=0L
            c.inputStream.use { input -> temp.outputStream().use { output ->
                val buf=ByteArray(65536)
                while(true){
                    ensureActive()
                    val n=input.read(buf);if(n<0)break
                    count+=n
                    check(count<=release.size && count<=maxBytes){"APK exceeds expected size."}
                    output.write(buf,0,n)
                    if(count-last>=262144){last=count;withContext(Dispatchers.Main){progress(count.toFloat()/release.size)}}
                }
            } }
            check(temp.renameTo(apk)){"Could not save update."}
            verify(ctx,apk,release)
            withContext(Dispatchers.Main){progress(1f)}
            apk
        } catch(e:Exception){apk.delete();throw e}
        finally {c.close();temp.delete()}
    }
    fun install(ctx:Context,apk:File):String {
        if(!apk.isFile)return "Download the update again."
        if(Build.VERSION.SDK_INT>=26 && !ctx.packageManager.canRequestPackageInstalls()) {
            return try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Allow installs from ThirksIPTV, return here, then select Install update."
            } catch(_:Exception){"Enable installation from unknown apps for ThirksIPTV in Fire TV Developer Options, then retry."}
        }
        return try {
            val uri=FileProvider.getUriForFile(ctx,ctx.packageName+".updates",apk)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            "Confirm the update in the system installer."
        } catch(_:Exception){"Could not open the system installer. Check Fire TV installation permissions."}
    }
}

@Composable fun AppUpdatesScreen() { UpdateScreen(null) }

@Composable private fun UpdateScreen(initialRelease:AppUpdates.Release?) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val current=remember(ctx){installedVersion(ctx)}
    val currentCode=remember(ctx){AppUpdates.installedCode(ctx)}
    var release by remember{mutableStateOf(initialRelease)}
    var file by remember{mutableStateOf<File?>(null)}
    var busy by remember{mutableStateOf(false)}
    var progress by remember{mutableStateOf<Float?>(null)}
    var message by remember{mutableStateOf(if(initialRelease!=null) "A newer build is available." else "Check for a newer signed release. Your existing library and settings are retained when updating.")}
    var job by remember{mutableStateOf<Job?>(null)}
    val installedBuild=if(currentCode>=100000) ((currentCode-100000)/1000).toString()+"-"+((currentCode-100000)%1000) else "legacy code $currentCode"
    Text("Installed version: v$current · Build $installedBuild",color=Theme.accent,style=MaterialTheme.typography.titleMedium)
    RemoteButton(onClick={
        if(!busy){
            busy=true;message="Checking GitHub releases…";release=null;file=null;progress=null
            job=scope.launch {
                try {
                    val next=AppUpdates.check()
                    if(next==null)message="No versioned releases available yet."
                    else if(next.code<=currentCode)message="You're on the latest available version."
                    else {release=next;message="A newer build is available."}
                } catch(e:CancellationException){throw e}
                catch(e:Exception){message=e.message ?: "Could not check for updates."}
                finally{busy=false}
            }
        }
    }){Text("Check for updates")}
    Text(message,color=Color.LightGray,style=MaterialTheme.typography.bodyMedium)
    if(busy && progress==null) LinearProgressIndicator(Modifier.fillMaxWidth())
    release?.let { next ->
        Text("Available: v${next.version} · ${"%.1f".format(java.util.Locale.UK,next.size/1000000.0)} MB",style=MaterialTheme.typography.titleMedium)
        Text("Build "+next.build+" · Released "+next.published.replace("T"," ").removeSuffix("Z")+" UTC",color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
        if(next.notes.isNotBlank())Text(next.notes,color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
        if(!busy && file==null) RemoteButton(onClick={
            busy=true;progress=0f;message="Downloading signed update…"
            job=scope.launch {
                try {
                    file=AppUpdates.download(ctx,next){progress=it}
                    message="Download verified. Select Install update."
                }catch(e:CancellationException){throw e}
                catch(e:Exception){message=e.message ?: "Download failed."}
                finally{busy=false;progress=null}
            }
        }){Text("Download update")}
        file?.let{apk->RemoteButton(onClick={message=AppUpdates.install(ctx,apk)}){Text("Install update")}}
    }
    progress?.let{p->LinearProgressIndicator(progress={p.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth());Text("${(p*100).toInt()}%")}
    if(busy)RemoteButton(onClick={job?.cancel();message="Update cancelled."}){Text("Cancel")}
    Text("Updates are installed by Fire OS or Android. You may need to allow ThirksIPTV to install unknown apps once. No browser or ADB is needed.",color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
}


// Only the automatic lookup has a deadline. Reviewing or installing is user paced.
internal suspend fun <T> startupRelease(timeoutMs:Long=1500L, lookup:suspend ()->T?):T? =
    try { withTimeoutOrNull(timeoutMs) { lookup() } }
    catch (cancel:CancellationException) { throw cancel }
    catch (_:Exception) { null }

internal enum class StartupStep { Check, Offer, Review, Library }
internal fun initialStartupStep(cold:Boolean,recoverySettings:Boolean) =
    if(cold && !recoverySettings) StartupStep.Check else StartupStep.Library

internal fun StartupStep.advance(affirmative:Boolean)=when(this) {
    StartupStep.Check -> if(affirmative) StartupStep.Offer else StartupStep.Library
    StartupStep.Offer -> if(affirmative) StartupStep.Review else StartupStep.Library
    StartupStep.Review, StartupStep.Library -> StartupStep.Library
}

@Composable internal fun StartupUpdatePrompt(step:StartupStep,change:(StartupStep)->Unit) {
    val ctx=LocalContext.current
    var pending by remember { mutableStateOf<AppUpdates.Release?>(null) }
    val onContinue:()->Unit={ change(step.advance(false)) }
    LaunchedEffect(Unit) {
        val release=startupRelease {
            withContext(Dispatchers.IO) {
                if(ctx.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork==null) null
                else AppUpdates.check()?.takeIf { it.code>AppUpdates.installedCode(ctx) }
            }
        }
        pending=release
        change(step.advance(release!=null))
    }
    val next=pending
    if(next!=null) {
        if(step==StartupStep.Review) AlertDialog(onDismissRequest=onContinue,title={Text("App update")},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                UpdateScreen(next)
            }
        },confirmButton={TextButton(onClick=onContinue){Text("Close")}})
        else AlertDialog(onDismissRequest=onContinue,title={Text("Update available")},text={
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("ThirksIPTV v${next.version} · Build ${next.build}")
                Text("${"%.1f".format(java.util.Locale.UK,next.size/1000000.0)} MB")
                Text("Your library and settings are retained.")
            }
        },confirmButton={RemoteButton(onClick={change(step.advance(true))}){Text("View update")}},dismissButton={RemoteButton(onClick=onContinue){Text("Later")}})
    }
}
