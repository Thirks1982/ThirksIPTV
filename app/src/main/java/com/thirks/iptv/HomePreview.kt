package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Persist pointers into the existing catalogue. Every launch reads current
// Channel objects and applies the normal group, profile and quality filters.
internal object HomePreview {
    private const val LIMIT=120
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("home_preview_v1",0)
    fun ordinals(encoded:String):List<Int> = encoded.split(',').mapNotNull { it.toIntOrNull() }
        .filter { it>=0 }.distinct().take(LIMIT)
    fun read(ctx:Context)=ordinals(prefs(ctx).getString("rows","").orEmpty())

    fun locate(source:List<Channel>,cards:List<Channel>):List<Int> {
        val wanted=cards.asSequence().map(Library::id).distinct().take(LIMIT).toList()
        if(wanted.isEmpty()) return emptyList()
        val pending=wanted.toMutableSet()
        val found=mutableMapOf<String,Int>()
        for((i,c) in source.withIndex()) {
            val id=Library.id(c)
            if(pending.remove(id)) found[id]=i
            if(pending.isEmpty()) break
        }
        return wanted.mapNotNull(found::get)
    }

    @Composable fun RememberRows(ready:Boolean,featured:List<Channel>,rows:Map<String,List<Channel>>,slots:List<String>) {
        val app=LocalContext.current.applicationContext
        LaunchedEffect(ready,featured,rows,slots) {
            if(!ready || Store.loadingCatalogue) return@LaunchedEffect
            delay(1200)
            val source=Store.state.channels
            val cards=featured.take(8)+slots.flatMap { rows[it].orEmpty().take(10) }
            WorkloadCoordinator.ordinary {
                withContext(Dispatchers.Default) {
                    val encoded=locate(source,cards).joinToString(",")
                    val storage=prefs(app)
                    if(source===Store.state.channels && encoded.isNotEmpty() && storage.getString("rows",null)!=encoded)
                        storage.edit().putString("rows",encoded).apply()
                }
            }
        }
    }
}
