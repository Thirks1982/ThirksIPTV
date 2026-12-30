package com.thirks.iptv

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import org.junit.Assert.*
import org.junit.Test

class ReleasePersistenceTest {
    private val gson = Gson()

    @Test fun legacyCatalogueAndHistory() {
        val page = gson.fromJson("""{"titles":[{"id":"show","videos":[{"episode":9,"season":3}]}]}""",
            CataloguePage::class.java)
        assertEquals(9, page.titles.single().videos.single().episode)
        val history = gson.fromJson("""{"item":{"name":"Film","url":"local","streamId":"17","type":"movie"},"pos":85000,"dur":900000,"ts":1}""",
            WatchProgress::class.java)
        val json = gson.toJsonTree(history).asJsonObject
        assertEquals("17", json.getAsJsonObject("item")["streamId"].asString)
        assertEquals(85000L, json["pos"].asLong)
        val state = gson.fromJson("""{"profiles":[{"name":"TV","rules":[{"field":"group","pattern":"News"}]}]}""",State::class.java)
        assertEquals("News", state.profiles.single().rules.single().pattern)
        assertTrue(state.channels.isEmpty())
    }

    @Test fun encryptedPayloadSchemas() {
        val json = """{"entries":[{"part":"UI","store":"theme","key":"cinematic","values":["true"]}]}"""
        val archive = gson.fromJson(json,Archive::class.java)
        assertEquals("cinematic", archive.select(setOf(Part.UI)).single().key)
        assertEquals(JsonParser.parseString(json), gson.toJsonTree(archive))
        val book = gson.fromJson("""{"holds":{"x":{"id":"x","task":"BOXING","model":"LIGHT","estimate":230}}}""",
            AiBook::class.java)
        assertEquals(230L, book.held())
        assertTrue(book.ledger.isEmpty())
        assertEquals(AiTask.BOXING,book.holds.getValue("x").task)
        assertEquals("LIGHT",gson.toJsonTree(book).asJsonObject.getAsJsonObject("holds")
            .getAsJsonObject("x")["model"].asString)
        val options = gson.fromJson("""{"channels":[{"id":"1","group":"Combat"}]}""",VideoOptions::class.java)
        assertEquals(VideoGroup.Combat,options.channels.single().group)
        assertTrue(options.protect)
    }

    @Test fun standingTableHasGenericElementTypes() {
        val type = object : TypeToken<Map<String,List<Standing>>>() {}.type
        val table: Map<String,List<Standing>> = gson.fromJson("""{"cup":[{}]}""",type)
        assertEquals(Standing::class.java,table.getValue("cup").single().javaClass)
    }

    // Force a review when a new object or enum becomes reachable from an existing JSON schema.
    @Test fun nestedFieldsHaveTargetedRules() {
        val rules = File("proguard-rules.pro").readText()
        val kept = Regex("""com\.thirks\.iptv\.[\w$]+""").findAll(rules).map { it.value }.toSet()
        val visited = mutableSetOf<Class<*>>()
        fun visit(type: Type) {
            when (type) {
                is ParameterizedType -> {
                    visit(type.rawType)
                    type.actualTypeArguments.forEach(::visit)
                }
                is WildcardType -> type.upperBounds.forEach(::visit)
                is Class<*> -> {
                    type.componentType?.let { return visit(it) }
                    if (!type.name.startsWith("com.thirks.iptv.") || !visited.add(type)) return
                    assertTrue("Missing Gson rule for ${type.name}",type.name in kept)
                    if (!type.isEnum) type.declaredFields.filterNot {
                        Modifier.isStatic(it.modifiers) || Modifier.isTransient(it.modifiers) || it.isSynthetic
                    }.forEach { visit(it.genericType) }
                }
            }
        }
        for (root in """State Prog WatchProgress HomePin Archive SyncBase SyncItem StCat CataloguePage
            LiveQuality${'$'}Result Observation Rating Ratings${'$'}TrendingTitle HomeArtworkCache${'$'}Entry FeaturedLineup${'$'}Entry
            AlertState SavedFocus SportEvent Sports${'$'}MatchDetails Standing FeaturedStandings${'$'}Snapshot ReleaseBatch
            ReleaseOptions VideoOptions YouTubeVideo AiBook AiActivity""".split(Regex("\\s+"))) {
            visit(Class.forName("com.thirks.iptv.$root",false,javaClass.classLoader))
        }
        assertEquals(kept,visited.map { it.name }.toSet())
    }
}
