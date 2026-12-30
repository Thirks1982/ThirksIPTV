package com.thirks.iptv

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private inline fun SQLiteDatabase.atomicHub(write:()->Unit) {
    beginTransactionNonExclusive()
    try { write();setTransactionSuccessful() } finally { endTransaction() }
}

internal data class HubStatus(val success:Long=0,val count:Int=0,val unknown:Int=0,val week:String="",val staged:Int=0)
internal data class HubSnapshot(val index:HubIndex,val chart:List<HubRank>)

// Only one writer, including across Activity recreation. Never hold a SQLite transaction during HTTP.
internal class HubFlights {
    private val current=java.util.concurrent.ConcurrentHashMap<String,CompletableDeferred<Unit>>()
    suspend fun join(key:String,work:suspend ()->Unit) {
        val task=CompletableDeferred<Unit>()
        current.putIfAbsent(key,task)?.let { it.await();return }
        try {
            work()
            task.complete(Unit)
        } catch(e:Throwable) {
            task.completeExceptionally(e)
            throw e
        } finally { current.remove(key,task) }
    }
}

internal data class HubCheckpoint(val page:Int,val pages:Int,val total:Int,val started:Long) {
    fun usable(now:Long)=now-started in 0 until DAY_MS && page in 1..pages &&
        completeHubPart(total,total,pages)
}

// Keep successful checkpoints even when the sibling request fails. Parent cancellation
// (playback, lost foreground or disabled hub) still cancels both children.
internal suspend fun scanHubMedia(scan:suspend (String)->Boolean):Boolean=coroutineScope {
    val results=listOf("movie","tv").map { media ->
        async {
            try { Result.success(scan(media)) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { Result.failure<Boolean>(e) }
        }
    }.awaitAll()
    results.map { it.getOrThrow() }.all { it }
}

internal class HubScanFailure(val step:String,val error:Exception):Exception()

internal object HubStore {
    private val flights=HubFlights()
    private val writer=Mutex()
    private const val retention=175*DAY_MS
    @Volatile private var prepared:SQLiteDatabase?=null
    @Synchronized private fun database():SQLiteDatabase {
        val db=Store.hubDatabase()
        if(prepared===db) return db
        db.execSQL("CREATE TABLE IF NOT EXISTS hubTitle(id TEXT PRIMARY KEY,name TEXT,day TEXT,poster TEXT,art TEXT,genres TEXT,popularity REAL,overview TEXT,updated INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubMember(service TEXT,id TEXT,added INTEGER,seen INTEGER,uncertain INTEGER,PRIMARY KEY(service,id))")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubSync(service TEXT PRIMARY KEY,success INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubRank(service TEXT,week TEXT,movie INTEGER,position INTEGER,name TEXT,edition TEXT,PRIMARY KEY(service,movie,position))")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubStage AS SELECT * FROM hubTitle WHERE 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubCursor(service TEXT,media TEXT,page INTEGER,pages INTEGER,total INTEGER,started INTEGER,PRIMARY KEY(service,media))")
        // Preserve any Netflix download in progress during the upgrade.
        if(!db.rawQuery("SELECT * FROM hubStage LIMIT 0",null).use { it.getColumnIndex("service")>=0 })
            db.execSQL("ALTER TABLE hubStage ADD COLUMN service TEXT NOT NULL DEFAULT 'Netflix/GB'")
        db.execSQL("CREATE INDEX IF NOT EXISTS hubStageService ON hubStage(service,id)")
        for(table in listOf("hubTitle","hubStage")) {
            if(!db.rawQuery("SELECT * FROM $table LIMIT 0",null).use { it.getColumnIndex("score")>=0 })
                db.execSQL("ALTER TABLE $table ADD COLUMN score TEXT NOT NULL DEFAULT ''")
        }
        prepared=db
        return db
    }
    fun status(service:HubService):HubStatus {
        val db=database()
        val args=arrayOf(service.key)
        val time=db.rawQuery("SELECT success FROM hubSync WHERE service=?",args).use { if(it.moveToFirst()) it.getLong(0) else 0L }
        val week=db.rawQuery("SELECT week FROM hubRank WHERE service=? LIMIT 1",args).use { if(it.moveToFirst()) it.getString(0) else "" }
        val staged=db.rawQuery("SELECT count(*) FROM hubStage WHERE service=? AND updated>?",
            arrayOf(service.key,(System.currentTimeMillis()-DAY_MS).toString())).use { it.moveToFirst();it.getInt(0) }
        return db.rawQuery("SELECT count(*),sum(uncertain) FROM hubMember WHERE service=?",args).use {
            it.moveToFirst();HubStatus(time,it.getInt(0),it.getInt(1),week,staged)
        }
    }
    fun load(service:HubService):HubSnapshot {
        val db=database()
        val titles=ArrayList<HubTitle>()
        val chart=mutableListOf<HubRank>()
        val args=arrayOf(service.key)
        db.rawQuery("SELECT t.id,name,day,poster,art,genres,popularity,added,uncertain,overview,score FROM hubMember m JOIN hubTitle t ON t.id=m.id WHERE service=? AND seen>? ORDER BY popularity DESC,t.id",
            arrayOf(service.key,(System.currentTimeMillis()-retention).toString())).use { c ->
            while(c.moveToNext()) titles.add(HubTitle(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getDouble(6),c.getLong(7),c.getInt(8)!=0,c.getString(9),c.getString(10)))
        }
        // First installation only. Never mix staged rows into a published catalogue.
        if(titles.isEmpty()) for(media in listOf("movie","tv")) {
            val complete=db.rawQuery("SELECT abs(page)=pages FROM hubCursor WHERE service=? AND media=?",arrayOf(service.key,media))
                .use { it.moveToFirst() && it.getInt(0)==1 }
            db.rawQuery("SELECT id,name,day,poster,art,genres,popularity,overview,score FROM hubStage WHERE service=? AND id LIKE ? AND EXISTS (SELECT 1 FROM hubCursor WHERE service=? AND media=? AND started>?) ORDER BY rowid LIMIT ?",
                arrayOf(service.key,"$media/%",service.key,media,(System.currentTimeMillis()-DAY_MS).toString(),if(complete) "10000" else "80")).use { c ->
                while(c.moveToNext()) titles.add(HubTitle(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getDouble(6),overview=c.getString(7),score=c.getString(8)))
            }
        }
        db.rawQuery("SELECT week,movie,position,name,edition FROM hubRank WHERE service=? ORDER BY position",args).use { c ->
            while(c.moveToNext()) chart.add(HubRank(c.getString(0),c.getInt(1)!=0,c.getInt(2),c.getString(3),c.getString(4)))
        }
        return HubSnapshot(HubIndex(titles),chart)
    }
    suspend fun importChart(service:HubService,chart:List<HubRank>)=writer.withLock {
        val db=database()
        require(service==netflix && chart.size==20 && chart.first().week>=status(service).week)
        db.atomicHub {
            for(r in chart) db.execSQL("INSERT OR REPLACE INTO hubRank VALUES(?,?,?,?,?,?)",
                arrayOf(service.key,r.week,if(r.movie) 1 else 0,r.rank,r.name,r.edition))
        }
    }

    fun expire() {
        val db=database()
        val before=System.currentTimeMillis()-retention
        db.atomicHub {
            db.execSQL("DELETE FROM hubMember WHERE seen<?",arrayOf(before))
            db.execSQL("DELETE FROM hubTitle WHERE updated<?",arrayOf(before))
            db.execSQL("DELETE FROM hubSync WHERE success<?",arrayOf(before))
            db.execSQL("DELETE FROM hubStage WHERE updated<?",arrayOf(before))
            db.execSQL("DELETE FROM hubCursor WHERE started<?",arrayOf(before))
        }
    }

    suspend fun refresh(service:HubService,force:Boolean,progress:suspend (String,Boolean)->Unit) {
        flights.join(service.key) { writer.withLock { refreshLocked(service,force,progress) } }
    }

    // The writer serialises catalogue scans. All services share two daily directories.
    private val directories=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,com.google.gson.JsonObject>>()
    private suspend fun verified(service:HubService,media:String,key:String,now:Long):HubService {
        val path="watch/providers/$media"
        val data=directories[path]?.takeUnless { stale(it.first,now,DAY_MS) }?.second ?:
            WorkloadCoordinator.deferred {
                ensureHubActive(service,key)
                Ratings.releaseQuery(path,"watch_region=GB",key)
            }.also { directories[path]=now to it }
        val ids=service.directoryIds(data)
        if(ids.isEmpty()) throw MissingProvider(media)
        return service.copy(providers=ids)
    }
    internal class MissingProvider(val media:String):Exception()

    private suspend fun refreshLocked(service:HubService,force:Boolean,progress:suspend (String,Boolean)->Unit) {
        val db=database()
        val prior=status(service)
        val now=System.currentTimeMillis()
        if(!force && !stale(prior.success,now,HUB_INTERVAL)) return
        val key=Ratings.tmdbKey
        check(key.isNotBlank())
        fun clearStage() {
            db.execSQL("DELETE FROM hubStage WHERE service=?",arrayOf(service.key))
            db.execSQL("DELETE FROM hubCursor WHERE service=?",arrayOf(service.key))
        }
        val saved=mutableMapOf<String,HubCheckpoint>()
        db.rawQuery("SELECT media,page,pages,total,started FROM hubCursor WHERE service=?",arrayOf(service.key)).use {
            while(it.moveToNext()) saved[it.getString(0)]=HubCheckpoint(it.getInt(1),it.getInt(2),it.getInt(3),it.getLong(4))
        }
        val updates=Mutex()
        val labels=linkedMapOf<String,String>()
        val exact=scanHubMedia { media ->
            val label=if(media=="tv") "TV shows" else "Movies"
            var step=label
            suspend fun report(text:String,preview:Boolean=false) {
                step="$label · $text"
                updates.withLock {
                    labels[media]=step
                    progress(labels.values.joinToString("   /   "),preview)
                }
            }
            try {
                report("checking UK provider")
                val provider=verified(service,media,key,now)
                val cursor=saved[media]?.takeIf { it.usable(now) }
                val started=cursor?.started ?: now
                val stage=mutableSetOf<String>()
                if(cursor!=null) db.rawQuery("SELECT id FROM hubStage WHERE service=? AND id LIKE ?",arrayOf(service.key,"$media/%")).use {
                    while(it.moveToNext()) stage.add(it.getString(0))
                }
                var page=(cursor?.page ?: 0)+1
                var pages=cursor?.pages ?: 1
                var total=cursor?.total ?: 0
                while(page<=pages) {
                    report("page $page"+if(page>1) " of $pages" else "")
                    val data=WorkloadCoordinator.deferred {
                        ensureHubActive(service,key)
                        Ratings.releaseQuery("discover/$media",provider.discover(page),key)
                    }
                    require(data.number("page")==page)
                    if(page==1) {
                        pages=data.number("total_pages")
                        total=data.number("total_results")
                        require(pages in 1..500 && total in 1..10000)
                    }
                    val reported=data.number("total_results")
                    require(pages==data.number("total_pages") && completeHubPart(reported,reported,pages))
                    total=reported
                    val rows=data.getAsJsonArray("results").map { hubTitle(media,it.asJsonObject) }
                    require(rows.isNotEmpty() && rows.size<=20)
                    require(page==pages || rows.any { it.key !in stage })
                    db.atomicHub {
                        // Replace a rejected or expired stage only once new data is available.
                        if(page==1) db.execSQL("DELETE FROM hubStage WHERE service=? AND id LIKE ?",arrayOf(service.key,"$media/%"))
                        for(t in rows) if(stage.add(t.key)) db.execSQL("INSERT INTO hubStage(id,name,day,poster,art,genres,popularity,overview,updated,service,score) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                            arrayOf(t.key,t.name,t.day,t.poster,t.backdrop,t.genres,t.popularity,t.overview,now,service.key,t.score))
                        db.execSQL("INSERT OR REPLACE INTO hubCursor VALUES(?,?,?,?,?,?)",arrayOf(service.key,media,page,pages,total,started))
                    }
                    if(prior.success==0L && page<pages && page in listOf(1,4)) report("$page/$pages",true)
                    page++
                }
                report("${stage.size} unique of $total",prior.success==0L && cursor?.page!=pages)
                require(usableHubScan(total,stage.size,pages))
                stage.size==total
            } catch(e:CancellationException) { throw e }
            catch(e:MissingProvider) { throw e }
            catch(e:Exception) {
                if(e is IllegalArgumentException) {
                    // A negative checkpoint stays readable but cannot be resumed as a valid scan.
                    db.execSQL("UPDATE hubCursor SET page=-abs(page) WHERE service=? AND media=?",arrayOf(service.key,media))
                }
                throw HubScanFailure(step,e)
            }
        }
        progress("Checking service membership",false)
        val missing=mutableListOf<String>()
        db.rawQuery("SELECT id FROM hubMember WHERE service=? AND id NOT IN (SELECT id FROM hubStage WHERE service=?) ORDER BY seen LIMIT 15",arrayOf(service.key,service.key)).use {
            while(it.moveToNext()) missing.add(it.getString(0))
        }
        val removed=mutableListOf<String>()
        if(exact) for(id in missing) {
            val offers=WorkloadCoordinator.deferred {
                ensureHubActive(service,key)
                Ratings.releaseQuery("$id/watch/providers","",key)
            }
            if(verified(service,id.substringBefore('/'),key,now).subscription(offers)==false) removed.add(id)
        }
        ensureHubActive(service,key)
        progress("Saving catalogue",false)
        val added=hubAdded(null,prior.success==0L,now)
        db.atomicHub {
            db.execSQL("INSERT OR REPLACE INTO hubTitle SELECT id,name,day,poster,art,genres,popularity,overview,updated,score FROM hubStage WHERE service=?",arrayOf(service.key))
            db.execSQL("UPDATE hubMember SET uncertain=1 WHERE service=? AND id NOT IN (SELECT id FROM hubStage WHERE service=?)",arrayOf(service.key,service.key))
            for(id in removed) db.execSQL("DELETE FROM hubMember WHERE service=? AND id=?",arrayOf(service.key,id))
            db.execSQL("INSERT OR IGNORE INTO hubMember SELECT ?,id,?,?,0 FROM hubStage WHERE service=?",arrayOf(service.key,added,now,service.key))
            db.execSQL("UPDATE hubMember SET uncertain=0,seen=? WHERE service=? AND id IN (SELECT id FROM hubStage WHERE service=?)",arrayOf(now,service.key,service.key))
            db.execSQL("DELETE FROM hubMember WHERE seen<?",arrayOf(now-retention))
            db.execSQL("DELETE FROM hubTitle WHERE updated<?",arrayOf(now-retention))
            db.execSQL("INSERT OR REPLACE INTO hubSync VALUES(?,?)",arrayOf(service.key,System.currentTimeMillis()))
            clearStage()
        }
    }

    private suspend fun ensureHubActive(service:HubService,key:String) {
        currentCoroutineContext().ensureActive()
        check(Theme.prefs(service).enabled && Ratings.tmdbKey==key && !WorkloadCoordinator.playing)
    }
}
