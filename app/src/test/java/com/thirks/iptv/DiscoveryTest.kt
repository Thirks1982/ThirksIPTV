package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    private fun parse(input: String, kind: String = "movie") =
        parseDiscovery(JsonParser.parseString(input).asJsonObject, kind)

    @Test fun videosKeepDistinctCutsAndExtras() {
        val data = parse("""{"videos":{"results":[
            {"site":"YouTube","key":"abcdefghijk","type":"Trailer","name":"Trailer 1"},
            {"site":"YouTube","key":"abcdefghijk","type":"Trailer","name":"Duplicate"},
            {"site":"YouTube","key":"ABCDEFGHIJK","type":"Trailer","name":"Trailer 2"},
            {"site":"YouTube","key":"123456789_0","type":"Behind the Scenes","name":"On set"},
            {"site":"YouTube","key":"bad?key","type":"Clip"},
            {"site":"Vimeo","key":"12345678901","type":"Clip"}
        ]}}""")
        assertEquals(listOf("Trailer 1", "Trailer 2", "On set"), data.videos.map { it.title })
    }

    @Test fun castAndRecommendationsHandleMissingArtworkAndDuplicates() {
        val data = parse("""{"id":1,"credits":{"cast":[
            {"id":4,"name":"Sam","character":"Jo","profile_path":null},
            {"id":4,"name":"Sam"},null,{}
        ]},"recommendations":{"results":[
            {"id":1,"name":"Current"},{"id":2,"name":"Another","first_air_date":"2024-01-01"},
            {"id":3,"name":"Filtered","adult":true}
        ]}}""", "tv")
        assertEquals(Performer(4, "Sam", "Jo", ""), data.cast.single())
        assertEquals("2024", data.titles.single().year)
        assertTrue(data.titles.single().series)
    }

    @Test fun seriesCastUsesRolesAcrossSeasons() {
        val data = parse("""{"aggregate_credits":{"cast":[
            {"id":5,"name":"Lee","roles":[{"character":"Morgan"}],"profile_path":"/face.jpg"}
        ]}}""", "tv")
        assertEquals("Morgan", data.cast.single().role)
        assertTrue(data.cast.single().photo.endsWith("/face.jpg"))
    }

    @Test fun providerVideosAcceptOnlyYoutubeIdsOrRecognisedLinks() {
        assertEquals("abcdefghijk", extractYoutubeId("https://youtu.be/abcdefghijk"))
        assertEquals("12345678901", extractYoutubeId("12345678901"))
        assertEquals("", extractYoutubeId("https://example.org/random"))
    }

    @Test fun mixedCreditsResolveWithinTypeAndYear() {
        val profile = parse("""{"biography":"Actor","combined_credits":{"cast":[
            {"id":1,"media_type":"movie","title":"Dune","release_date":"2021-10-01"},
            {"id":1,"media_type":"tv","name":"Dune","first_air_date":"2000-11-01"}
        ]}}""", "person")
        assertEquals("Actor", profile.biography)
        val matches = matchLibrary(profile.titles) { type ->
            if (type == "movie") listOf(Channel("Dune (1984)", "", type = type))
            else listOf(Channel("EN - Dune (2000) HD", "", type = type))
        }
        assertNull(matches.single { !it.series }.local)
        assertEquals("series", matches.single { it.series }.local?.type)
    }

    @Test fun ambiguousUndatedLibraryItemDoesNotMatchTwoRemakes() {
        val films = listOf("1984", "2021").mapIndexed { i, year ->
            Suggestion(i, false, "Dune", year, "", "")
        }
        assertTrue(matchLibrary(films) { listOf(Channel("Dune", "", type = it)) }.all { it.local == null })
    }
}
