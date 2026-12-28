package com.thirks.iptv

import android.content.Context
import kotlinx.coroutines.*

internal fun scheduledEvents(events:List<SportEvent>,teams:List<String>,layout:HomeLayout,task:AiTask,now:Long,skip:(SportEvent)->Boolean={false}):List<SportEvent> {
    val favourites=teams.map(SportIdentity::team).toSet()
    fun favourite(e:SportEvent)=e.kind=="football" && layout.visible(HomeRow.Teams) &&
        (SportIdentity.team(e.home) in favourites || SportIdentity.team(e.away) in favourites)
    val featured=layout.visible(HomeRow.Sport)
    val combat=featured && layout.featuredFightsEnabled
    return events.filter { e ->
        e.start in now..(now+30*DAY_MS) && e.phase!="post" && when(e.kind) {
            "boxing" -> combat
            "ufc" -> combat || layout.visible(HomeRow.Ufc)
            "football" -> favourite(e) || (featured && layout.includes(e.leagueSlug))
            else -> false
        } && when(task) {
            AiTask.BOXING,AiTask.UFC -> e.kind==task.name.lowercase() &&
                listOf(e.thumbnail,e.banner).all { it.isNullOrBlank() }
            AiTask.CHANNEL -> e.broadcasts.isNullOrEmpty()
            AiTask.VENUE -> e.venue.isNullOrBlank()
            else -> false
        }
    }.sortedWith(compareBy<SportEvent> { !favourite(it) }.thenBy { it.kind=="football" }.thenBy { it.start })
        .distinctBy { it.id }.filterNot(skip).take(2)
}

internal object AiIdle {
    private var worker:Job?=null
    fun stop() { worker?.cancel(); worker=null }
    fun start(ctx:Context) {
        stop()
        worker=CoroutineScope(Dispatchers.IO).launch {
            while(isActive) {
                delay(120000)
                if(!quiet() || !aiKey(ctx).enabled) continue
                try {
                    coroutineScope {
                        val batch=launch { checkDue(ctx) }
                        while(batch.isActive) {
                            delay(350)
                            if(!quiet()) batch.cancel()
                        }
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { delay(600000) }
            }
        }
    }
    private fun quiet()=WorkloadCoordinator.mode()==WorkMode.IdleForeground && !CloudSync.playing && HomeDiagnostics.sportsReady() && HomeDiagnostics.aiQuiet()
    private suspend fun checkDue(ctx:Context) {
        val prefs=aiPrefs(ctx)
        val local=AiLocal(ctx)
        val book=local.book()
        val now=System.currentTimeMillis()
        val task=AiTask.values().firstOrNull { task ->
            val last=prefs.getLong("last_$task",now-DAY_MS)
            local.enabled(task) && (book.slots[task]?.next(last) ?: Long.MAX_VALUE)<=now
        } ?: return
        val layout=HomeLayout.load(ctx)
        val free=local.freeBook()
        fun resolved(key:String)=free.fresh(key,now)!=null || book.fresh(key,now)!=null
        val combat=task==AiTask.UFC || task==AiTask.BOXING
        val scanned=if(combat) prefs.getStringSet("scanned_$task",emptySet()).orEmpty().toMutableSet() else mutableSetOf()
        val lookups=if(task==AiTask.MOVIE || task==AiTask.TV) {
            val tv=task==AiTask.TV
            if(!layout.visible(if(tv) HomeRow.Shows else HomeRow.Movies)) emptyList()
            else Store.visible(if(tv) "series" else "movie").asSequence().filter { it.logo.isBlank() }
                .take(20).mapNotNull {
                    runCatching { movieLookup(it.name,it.releaseYear.orEmpty(),tv) }.getOrNull()
                }.filterNot { resolved(it.key) }.take(2).toList()
        } else {
            val boxing=if(layout.visible(HomeRow.Sport) && layout.featuredFightsEnabled) readHomeBoxingCache(ctx) else emptyList()
            scheduledEvents(Sports.cachedCentre(ctx)+boxing,Sports.myTeams,layout,task,now) { aiEventKey(it,task) in scanned || resolved(aiEventKey(it,task)) }.mapNotNull {
                runCatching { eventLookup(ctx,it,task) }.getOrNull()
            }
        }
        for(q in lookups) {
            currentCoroutineContext().ensureActive()
            if(!quiet()) return
            AiEngine.resolve(ctx,q,manual=false)
            if(combat) {
                scanned.add(q.key)
                prefs.edit().putStringSet("scanned_$task",scanned.toSet()).apply()
            }
        }
        if(!combat || lookups.size<2)
            prefs.edit().remove("scanned_$task").putLong("last_$task",now).apply()
    }
}
