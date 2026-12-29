package com.thirks.iptv

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private inline fun SQLiteDatabase.atomicHub(write:()->Unit) {
    beginTransactionNonExclusive()
    try { write();setTransactionSuccessful() } finally { endTransaction() }
}

internal data class HubStatus(val success:Long=0,val count:Int=0,val unknown:Int=0,val week:String="")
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

internal object HubStore {
    private val flights=HubFlights()
    private val writer=Mutex()
    private const val retention=175*DAY_MS
    private fun database():SQLiteDatabase {
        val db=Store.hubDatabase()
        db.execSQL("CREATE TABLE IF NOT EXISTS hubTitle(id TEXT PRIMARY KEY,name TEXT,day TEXT,poster TEXT,art TEXT,genres TEXT,popularity REAL,overview TEXT,updated INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubMember(service TEXT,id TEXT,added INTEGER,seen INTEGER,uncertain INTEGER,PRIMARY KEY(service,id))")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubSync(service TEXT PRIMARY KEY,success INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubRank(service TEXT,week TEXT,movie INTEGER,position INTEGER,name TEXT,edition TEXT,PRIMARY KEY(service,movie,position))")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubStage AS SELECT * FROM hubTitle WHERE 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS hubCursor(service TEXT,media TEXT,page INTEGER,pages INTEGER,total INTEGER,started INTEGER,PRIMARY KEY(service,media))")
        return db
    }
    fun status(service:HubService):HubStatus {
        val db=database()
        val args=arrayOf(service.key)
        val time=db.rawQuery("SELECT success FROM hubSync WHERE service=?",args).use { if(it.moveToFirst()) it.getLong(0) else 0L }
        val week=db.rawQuery("SELECT week FROM hubRank WHERE service=? LIMIT 1",args).use { if(it.moveToFirst()) it.getString(0) else "" }
        return db.rawQuery("SELECT count(*),sum(uncertain) FROM hubMember WHERE service=?",args).use {
            it.moveToFirst();HubStatus(time,it.getInt(0),it.getInt(1),week)
        }
    }
    fun load(service:HubService):HubSnapshot {
        val db=database()
        val titles=ArrayList<HubTitle>()
        val chart=mutableListOf<HubRank>()
        val args=arrayOf(service.key)
        db.rawQuery("SELECT t.id,name,day,poster,art,genres,popularity,added,uncertain,overview FROM hubMember m JOIN hubTitle t ON t.id=m.id WHERE service=? AND seen>? ORDER BY popularity DESC,t.id",
            arrayOf(service.key,(System.currentTimeMillis()-retention).toString())).use { c ->
            while(c.moveToNext()) titles.add(HubTitle(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getDouble(6),c.getLong(7),c.getInt(8)!=0,c.getString(9)))
        }
        // First installation only. Never mix staged rows into a published catalogue.
        if(titles.isEmpty()) for(media in listOf("movie","tv")) {
            db.rawQuery("SELECT id,name,day,poster,art,genres,popularity,overview FROM hubStage WHERE id LIKE ? AND EXISTS (SELECT 1 FROM hubCursor WHERE service=? AND media=? AND started>?) ORDER BY rowid LIMIT 80",
                arrayOf("$media/%",service.key,media,(System.currentTimeMillis()-DAY_MS).toString())).use { c ->
                while(c.moveToNext()) titles.add(HubTitle(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getDouble(6),overview=c.getString(7)))
            }
        }
        db.rawQuery("SELECT week,movie,position,name,edition FROM hubRank WHERE service=? ORDER BY position",args).use { c ->
            while(c.moveToNext()) chart.add(HubRank(c.getString(0),c.getInt(1)!=0,c.getInt(2),c.getString(3),c.getString(4)))
        }
        return HubSnapshot(HubIndex(titles),chart)
    }
    suspend fun importChart(service:HubService,chart:List<HubRank>)=writer.withLock {
        val db=database()
        require(chart.size==20 && chart.first().week>=status(service).week)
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
        }
    }

    suspend fun refresh(service:HubService,force:Boolean,progress:(String,Boolean)->Unit) {
        flights.join(service.key) { writer.withLock { refreshLocked(service,force,progress) } }
    }

    private suspend fun refreshLocked(service:HubService,force:Boolean,progress:(String,Boolean)->Unit) {
        val db=database()
        val prior=status(service)
        val now=System.currentTimeMillis()
        if(!force && !stale(prior.success,now,DAY_MS)) return
        val key=Ratings.tmdbKey
        check(key.isNotBlank())
        fun clearStage() {
            db.execSQL("DELETE FROM hubStage")
            db.execSQL("DELETE FROM hubCursor")
        }
        val saved=mutableMapOf<String,HubCheckpoint>()
        db.rawQuery("SELECT media,page,pages,total,started FROM hubCursor WHERE service=?",arrayOf(service.key)).use {
            while(it.moveToNext()) saved[it.getString(0)]=HubCheckpoint(it.getInt(1),it.getInt(2),it.getInt(3),it.getLong(4))
        }
        if(saved.isEmpty() || saved.values.any { !it.usable(now) }) {
            db.atomicHub { clearStage() }
            saved.clear()
        }
        val started=saved.values.minOfOrNull { it.started } ?: now
        try {
            for(media in listOf("movie","tv")) {
                val stage=mutableSetOf<String>()
                db.rawQuery("SELECT id FROM hubStage WHERE id LIKE ?",arrayOf("$media/%")).use {
                    while(it.moveToNext()) stage.add(it.getString(0))
                }
                val cursor=saved[media]
                var page=(cursor?.page ?: 0)+1
                var pages=cursor?.pages ?: 1
                var total=cursor?.total ?: 0
                while(page<=pages) {
                    progress("${if(media=="tv") "TV shows" else "Movies"} · page $page"+if(page>1) " of $pages" else "",false)
                    val data=WorkloadCoordinator.deferred {
                        ensureHubActive(key)
                        Ratings.releaseQuery("discover/$media",service.discover(page),key)
                    }
                    require(data.number("page")==page)
                    if(page==1) {
                        pages=data.number("total_pages")
                        total=data.number("total_results")
                        require(pages in 1..500 && total in 1..10000)
                    }
                    require(pages==data.number("total_pages") && total==data.number("total_results"))
                    val rows=data.getAsJsonArray("results").map { hubTitle(media,it.asJsonObject) }
                    require(rows.isNotEmpty() && rows.size<=20)
                    db.atomicHub {
                        for(t in rows) if(stage.add(t.key)) db.execSQL("INSERT INTO hubStage VALUES(?,?,?,?,?,?,?,?,?)",
                            arrayOf(t.key,t.name,t.day,t.poster,t.backdrop,t.genres,t.popularity,t.overview,now))
                        db.execSQL("INSERT OR REPLACE INTO hubCursor VALUES(?,?,?,?,?,?)",arrayOf(service.key,media,page,pages,total,started))
                    }
                    if(prior.success==0L && page in listOf(1,4)) progress("Initial catalogue · $media $page/$pages",true)
                    page++
                }
                require(completeHubPart(total,stage.size,pages))
            }
            val missing=mutableListOf<String>()
            db.rawQuery("SELECT id FROM hubMember WHERE service=? AND id NOT IN (SELECT id FROM hubStage) ORDER BY seen LIMIT 15",arrayOf(service.key)).use {
                while(it.moveToNext()) missing.add(it.getString(0))
            }
            val removed=mutableListOf<String>()
            for(id in missing) {
                val offers=WorkloadCoordinator.deferred {
                    ensureHubActive(key)
                    Ratings.releaseQuery("$id/watch/providers","",key)
                }
                if(service.subscription(offers)==false) removed.add(id)
            }
            ensureHubActive(key)
            val added=hubAdded(null,prior.success==0L,now)
            db.atomicHub {
                db.execSQL("INSERT OR REPLACE INTO hubTitle SELECT * FROM hubStage")
                db.execSQL("UPDATE hubMember SET uncertain=1 WHERE service=? AND id NOT IN (SELECT id FROM hubStage)",arrayOf(service.key))
                for(id in removed) db.execSQL("DELETE FROM hubMember WHERE service=? AND id=?",arrayOf(service.key,id))
                db.execSQL("INSERT OR IGNORE INTO hubMember SELECT ?,id,?,?,0 FROM hubStage",arrayOf(service.key,added,now))
                db.execSQL("UPDATE hubMember SET uncertain=0,seen=? WHERE service=? AND id IN (SELECT id FROM hubStage)",arrayOf(now,service.key))
                db.execSQL("DELETE FROM hubMember WHERE seen<?",arrayOf(now-retention))
                db.execSQL("DELETE FROM hubTitle WHERE updated<?",arrayOf(now-retention))
                db.execSQL("INSERT OR REPLACE INTO hubSync VALUES(?,?)",arrayOf(service.key,System.currentTimeMillis()))
                clearStage()
            }
        } catch(e:IllegalArgumentException) {
            // A shifted page count or duplicate invalidates the scan, never the published baseline.
            db.atomicHub { clearStage() }
            throw e
        }
    }

    private suspend fun ensureHubActive(key:String) {
        currentCoroutineContext().ensureActive()
        check(Theme.hub.enabled && Ratings.tmdbKey==key && !WorkloadCoordinator.playing)
    }
}
