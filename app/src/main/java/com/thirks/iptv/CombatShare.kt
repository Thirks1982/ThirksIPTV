package com.thirks.iptv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

internal const val ART_PREFIX="/thirks-approved-art-v1-"
internal class MissingArtFile:Exception()
internal fun artPath(task:AiTask):String {
    require(task.combatArt)
    return ART_PREFIX+task.name.lowercase()+".tip"
}
internal fun posterId(e:SportEvent)=aiDigest(combatKey(e)+"|"+combatSearchTitle(e).lowercase())

// Strip EXIF and bound both decode memory and the size of the encrypted document.
internal fun posterBitmap(data:ByteArray):Bitmap {
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    BitmapFactory.decodeByteArray(data,0,data.size,opts)
    require(combatShape(opts.outWidth,opts.outHeight))
    opts.inJustDecodeBounds=false
    while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize.coerceAtLeast(1)>2000)
        opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
    return requireNotNull(BitmapFactory.decodeByteArray(data,0,data.size,opts))
}
private fun encodePoster(data:ByteArray):String {
    val original=posterBitmap(data)
    val scale=minOf(1.0,1280.0/maxOf(original.width,original.height))
    val bitmap=Bitmap.createScaledBitmap(original,(original.width*scale).toInt(),(original.height*scale).toInt(),true)
    if(original!==bitmap) original.recycle()
    try {
        require(combatShape(bitmap.width,bitmap.height))
        for(q in listOf(90,78,62,48)) {
            val out=ByteArrayOutputStream()
            if(bitmap.compress(Bitmap.CompressFormat.JPEG,q,out) && out.size()<=160000)
                return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
        }
        throw AiBlocked("Poster too large to share · choose a smaller image")
    } finally { bitmap.recycle() }
}

internal fun approvedEntries(archive:Archive,task:AiTask):Map<String,Entry> {
    require(archive.entries.size in 1..24)
    return archive.entries.associateBy {
        require(it.store==artPath(task) && it.key.matches(Regex("[0-9a-f]{64}")) && it.values.single().length in 1..214000)
        it.key
    }.also { require(it.size==archive.entries.size) }
}

internal suspend fun transferPosters(ctx:Context,task:AiTask,events:List<SportEvent>,share:SportEvent?=null):String =
    withContext(Dispatchers.IO) {
        AiEngine.lock.withLock {
            fun ready() {
                if(CloudSync.playing || !aiKey(ctx).enabled || !AiLocal(ctx).enabled(task))
                    throw AiBlocked("Stopped · playback or feature disabled")
            }
            ready()
            val db=Dropbox(ctx)
            val pass=aiPass(db.linked) { DevicePassphrase(ctx).read() }
            val rev=db.artMetadata(task)
            val entries=rev?.let { approvedEntries(Backup.open(db.download(it),pass),task) }.orEmpty()
            if(share!=null) {
                require(share in events && share.kind==task.name.lowercase())
                val file=ownedFile(ctx,combatKey(share))
                if(!file.isFile) throw AiBlocked("Select artwork before sharing")
                val entry=Entry(Part.UI,artPath(task),posterId(share),listOf(encodePoster(file.inputStream().limited(4000000))))
                val next=listOf(entry)+entries.values.filter { it.key!=entry.key }.take(23)
                val bytes=Backup.seal(Archive(next),pass)
                ensureActive()
                ready()
                db.writeArt(task,bytes,rev)
                "Shared · ${share.title}"
            } else {
                var applied=0
                for(event in events) {
                    ensureActive()
                    ready()
                    val entry=entries[posterId(event)] ?: continue
                    val bytes=Base64.decode(entry.values.single(),Base64.NO_WRAP)
                    posterBitmap(bytes).recycle()
                    val key=combatKey(event)
                    if(!ownedFile(ctx,key).exists()) {
                        saveChoice(ctx,key,bytes,manual=false,shared=true)
                        applied++
                    }
                }
                "Dropbox · $applied applied · local selections kept"
            }
        }
    }
