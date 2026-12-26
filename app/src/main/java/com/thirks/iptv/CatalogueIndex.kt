package com.thirks.iptv

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

// Keep coroutine count bounded as well as limiting the underlying network calls.
internal suspend fun <T> boundedForEach(items: List<T>, workers: Int, work: suspend (T) -> Unit) = coroutineScope {
    val next = java.util.concurrent.atomic.AtomicInteger()
    repeat(minOf(items.size, workers)) {
        launch {
            while (isActive) {
                val index = next.getAndIncrement()
                if (index >= items.size) break
                work(items[index])
            }
        }
    }
}

// Recheck on the caller's UI dispatcher after disk I/O. A live request owns
// its row until it completes, even if it has not published a first page yet.
internal fun canRestorePage(cat: StCat, visible: List<StCat>, loading: Set<StCat>, loaded: Set<StCat>) =
    cat !in loading && cat !in loaded && cat in visible

internal fun stale(timestamp:Long,now:Long,ttl:Long)=timestamp<=0 || now<timestamp || now-timestamp>=ttl

// Xtream rows live in Store's SQLite database. Add-on partitions are replaced
// atomically and only rejoined with currently configured, visible manifests.
internal class CatalogueIndex(ctx:Context,private val states:Map<String,CatalogueState>) {
    private val directory=File(ctx.noBackupFilesDir,"catalogue-index")
    private val times=ctx.getSharedPreferences("catalogue_times",0)
    private val gson=Gson()
    private val slots=Semaphore(minOf(2, DeviceMemory.budget.workers))
    private var maintenance=false
    private val ttl=6*3600000L
    var running by mutableStateOf(false)
    var completed by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var errors by mutableStateOf(listOf<String>())
    var revision by mutableIntStateOf(0)
    var request by mutableIntStateOf(0)
    private fun file(key:String)=AtomicFile(File(directory,streamKey(key)))
    private fun cachedManifest(url: String) = readCache(url) { gson.fromJson(it, Array<StCat>::class.java).toList() }
    private fun cachedPage(cat: StCat) = readCache(key(cat)) { gson.fromJson(it, CataloguePage::class.java) }
    private fun <T> readCache(key: String, decode: (java.io.Reader) -> T): T? =
        homeRow<T?>(Refresh.Catalogue, null) {
            try { file(key).openRead().bufferedReader().use(decode) }
            catch (_: java.io.FileNotFoundException) { null }
        }

    private fun save(key:String,value:Any) {
        val target=file(key)
        val output=target.startWrite()
        try {
            val writer=output.bufferedWriter()
            gson.toJson(value,writer)
            writer.flush()
            target.finishWrite(output)
        } catch(e:Exception) { target.failWrite(output); throw e }
    }
    private val mappings=ctx.getSharedPreferences("catalogue_external_ids",0)
    private fun mappingKey(type:String,id:Long)="$type/$id"
    fun resolve(row:Listing):Listing {
        val id=row.identity.tmdb ?: return row
        if(row.identity.imdb!=null) return row
        val imdb=mappings.getString(mappingKey(row.identity.type,id),null) ?: return row
        return Listing(row.channel.copy(imdbId=imdb),row.catalog,row.meta)
    }

    suspend fun enrich(rows:List<Listing>,query:String):Boolean=withContext(Dispatchers.IO) {
        if(query.length<4 || Ratings.tmdbKey.isBlank()) return@withContext false
        val candidates=rows.asSequence().filter { it.identity.imdb==null && it.identity.tmdb!=null &&
            it.identity.title.contains(query,true) }.distinctBy { it.identity.tmdb }.take(4)
        var changed=false
        for(row in candidates) {
            ensureActive()
            val id=row.identity.tmdb ?: continue
            val key=mappingKey(row.identity.type,id)
            if(mappings.contains(key) || !due("lookup$key")) continue
            val imdb=requestIO { Ratings.externalImdb(id,row.identity.type=="series") }
            stamp("lookup$key")
            if(imdb!=null) {
                mappings.edit().putString(key,imdb).apply()
                changed=true
            }
        }
        changed
    }

    private fun key(cat:StCat)="${cat.addonUrl}|${cat.type}|${cat.id}"
    private fun state(type:String)=states.getValue(if(type=="movie") "Movies" else "Series")
    private fun due(key:String)=stale(times.getLong(streamKey(key),0),System.currentTimeMillis(),ttl)
    private fun stamp(key:String)=times.edit().putLong(streamKey(key),System.currentTimeMillis()).apply()
    private fun install(url:String,cats:List<StCat>) {
        for(type in listOf("movie","series")) {
            val visible=cats.filter { it.type==type && !it.searchOnly && !Stremio.isHidden(it) }
            state(type).manifests[url]=visible
        }
    }
    suspend fun hasMore(cat:StCat,page:CataloguePage):Boolean? = slots.withPermit {
        val next=requestIO { page.next(cat) { Stremio.catalog(cat,skip=it) } }
        if(next.failed) null else next.titles.size>page.titles.size
    }

    suspend fun page(cat:StCat,reset:Boolean=false) {
        val owner=state(cat.type)
        if(maintenance || cat in owner.loading) return
        owner.loading[cat]=true
        try {
            val previous=owner.pages[cat]
            val old=previous ?: CataloguePage()
            val next=slots.withPermit { requestIO {
                val start=if(reset) CataloguePage() else old
                val fresh=start.next(cat) { Stremio.catalog(cat,skip=it) }
                check(!fresh.failed && !(reset && fresh.titles.isEmpty() && old.titles.isNotEmpty()))
                val merged=if(reset && cat.pagination && fresh.titles.isNotEmpty())
                    fresh.copy(titles=(fresh.titles+old.titles).distinctBy { it.id },skip=maxOf(fresh.skip,old.skip)) else fresh
                if(merged.titles.size<=1500) save(key(cat),merged)
                if(reset) stamp(key(cat))
                merged
            } }
            if (owner.pages[cat] === previous) owner.pages[cat]=next
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            owner.pages[cat]=(owner.pages[cat] ?: CataloguePage()).copy(failed=true)
            errors=errors+"${cat.addon} · ${cat.name}"
        } finally { owner.loading.remove(cat) }
    }

    suspend fun clear(rebuild:Boolean) {
        if(running || maintenance || states.values.any { it.loading.isNotEmpty() }) return
        maintenance=true
        running=true
        try {
            withContext(Dispatchers.IO) {
                clearCatalogueFiles(directory)
                times.edit().clear().apply()
                mappings.edit().clear().apply()
                Stremio.clearIndexCaches()
                TitleStreams.clear()
            }
            states.values.forEach {
                it.pages.clear()
                it.manifests.clear()
                it.knownGroups=emptyList()
                it.byId=emptyMap()
                it.homeRows=emptyList()
                it.selected=null
                it.mappingRevision++
            }
            errors=emptyList()
            revision++
            if(rebuild) request++
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { errors=listOf("Catalogue cache maintenance failed") }
        finally { maintenance=false; running=false }
    }

    // Read only Home's configured cached partitions before general refresh.
    suspend fun restoreHome(ctx:Context) {
        val urls=Addons.saved()
        val layout=HomeLayout.load(ctx)
        val pins=layout.pins.filter { it.kind=="addon" && it.id !in layout.hiddenPins }.map { it.id }
        val featured=layout.visible(HomeRow.Featured) && layout.carousel==HomeCarousel.Featured
        if(!featured && pins.isEmpty()) return
        for(url in urls) {
            val saved=withContext(Dispatchers.IO) {
                cachedManifest(url)
            } ?: continue
            if(maintenance || running || url !in Addons.saved()) return
            val cats=saved.filter { it.addonUrl==url && !it.searchOnly && it.type in listOf("movie","series") && !Stremio.isHidden(it) }
            val targets=cats.filter {
                val id=homeCataloguePin(it).id
                id in pins || featured && it.type=="movie" && (id==layout.carouselCatalogue ||
                    layout.carouselCatalogue.isEmpty() && (it.name.contains("featured",true) || url==Stremio.CINEMETA && it.id=="top"))
            }
            for(cat in targets) {
                val page=withContext(Dispatchers.IO) {
                    cachedPage(cat)
                } ?: continue
                if(maintenance || running || url !in Addons.saved() || Stremio.isHidden(cat)) return
                val owner=state(cat.type)
                if(url !in owner.manifests) install(url,cats)
                if (canRestorePage(cat, owner.manifests[url].orEmpty(), owner.loading.keys, owner.pages.keys)) {
                    owner.pages[cat]=page
                    HomeDiagnostics.hit()
                }
            }
        }
    }

    suspend fun refresh(force:Boolean) = coroutineScope {
        if(running || maintenance) return@coroutineScope
        CrashDiagnostics.indexStage="Refreshing"
        running=true
        try {
            refreshing(Refresh.Catalogue) { refreshSources(force) }
        } finally { running=false; CrashDiagnostics.indexStage="Idle" }
    }

    private suspend fun refreshSources(force: Boolean) = coroutineScope {
        completed=0
        errors=emptyList()
        val urls=Addons.saved()
        val login=Store.state.xtream?.takeIf { it.host.isNotBlank() }
        val playlist=Store.state.playlistUrl
        total=urls.size+if(login!=null) 2 else if(playlist.isNotBlank()) 1 else 0
        states.values.forEach { owner ->
            owner.manifests.keys.toList().filter { it !in urls }.forEach { owner.manifests.remove(it) }
            owner.pages.keys.toList().filter { it.addonUrl !in urls || Stremio.isHidden(it) }.forEach { owner.pages.remove(it) }
        }
        // Count actual independent children, not the parent waiting for them.
        suspend fun admitted(block: suspend () -> Unit) {
            if (force) block() else WorkloadCoordinator.ordinary(block)
        }
        if(force) Stremio.clearCatalogues()
        launch {
            val types=if(login!=null) listOf("movie","series") else if(playlist.isNotBlank()) listOf("playlist") else emptyList()
            for(type in types) {
                val token="iptv|$login|$playlist|$type"
                try {
                    if(force || due(token)) {
                        admitted {
                            val job = currentCoroutineContext()
                            requestIO {
                                if(login!=null) Store.refreshVod(login,type) { job.ensureActive() }
                                else if(Store.state.playlistUrl==playlist) Store.importPlaylist(playlist)
                                job.ensureActive()
                                stamp(token)
                            }
                        }
                        revision++
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { errors=errors+"IPTV $type" }
                finally { completed++ }
            }
        }
        boundedForEach(urls.indices.toList(), DeviceMemory.budget.workers) { index ->
            admitted { homeRow(Refresh.Catalogue, Unit) { refreshAddon(urls[index], force, index) } }
        }
    }

    private suspend fun refreshAddon(url: String, force: Boolean, index: Int) {
        val cached=withContext(Dispatchers.IO) {
            cachedManifest(url)
        }
        if(cached!=null) {
            install(url,cached)
            for(cat in cached.filter { !it.searchOnly && it.type in listOf("movie","series") && !Stremio.isHidden(it) }) {
                val owner=state(cat.type)
                if(cat !in owner.pages && cat !in owner.loading) withContext(Dispatchers.IO) {
                    cachedPage(cat)
                }?.let { page ->
                    if (canRestorePage(cat, owner.manifests[url].orEmpty(), owner.loading.keys, owner.pages.keys))
                        owner.pages[cat] = page
                }
            }
        }
        try {
            if(force || cached==null || due(url)) {
                val cats=slots.withPermit { requestIO {
                    Stremio.cats(Stremio.load(url,true)).distinct().also { save(url,it.toTypedArray()); stamp(url) }
                } }
                install(url,cats)
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { errors=errors+(cached?.firstOrNull()?.addon ?: "Add on ${index+1}") }
        finally { completed++ }
        val cats=states.values.flatMap { it.manifests[url].orEmpty() }
        total+=cats.size
        for (cat in cats) {
            currentCoroutineContext().ensureActive()
            val old=state(cat.type).pages[cat]
            try {
                if(force || old==null || due(key(cat))) page(cat,true)
                val current=state(cat.type).pages[cat]
                if(current!=null && !current.failed && !current.ended && current.titles.size<DeviceMemory.budget.prefetch && due("next"+key(cat))) {
                    page(cat)
                    stamp("next"+key(cat))
                }
            } finally { completed++ }
        }
    }
}

internal fun clearCatalogueFiles(directory:File) {
    require(directory.name=="catalogue-index")
    directory.listFiles()?.filter { it.isFile && it.name.matches(Regex("[0-9a-f]{64}([.](bak|new))?")) }
        ?.forEach { check(it.delete()) }
}

@Composable internal fun CatalogueMaintenance(index:CatalogueIndex) {
    val scope=rememberCoroutineScope()
    androidx.compose.material3.Text("Catalogue maintenance")
    SettingsButton(enabled=!index.running,onClick={index.request++}) { androidx.compose.material3.Text("Refresh catalogues") }
    SettingsButton(enabled=!index.running,onClick={scope.launch { index.clear(true) }}) { androidx.compose.material3.Text("Rebuild unified catalogue index") }
    SettingsButton(enabled=!index.running,onClick={scope.launch { index.clear(false) }}) { androidx.compose.material3.Text("Clear catalogue and matching cache") }
    if(index.running) androidx.compose.material3.Text("${index.completed} of ${index.total} complete")
    if(index.errors.isNotEmpty()) androidx.compose.material3.Text(index.errors.distinct().joinToString(" · "))
}
