package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinRecommendationEngineTest {
    private fun item(id: String, genre: String, imdb: String = "7.5", rt: String = "80%", isNew: Boolean = false) =
        JellyfinRecItem(
            id = id,
            title = "Title $id",
            subtitle = "Desc",
            imdb = imdb,
            rottenTomatoes = rt,
            isNew = isNew,
            genres = listOf(genre),
        )

    @Test
    fun blends40PercentNewAnd60PercentTasteMatchedCatalog() {
        val latest = (1..6).map { item("n$it", "Drama", isNew = true) }
        val catalog = listOf(
            item("c_sci1", "Sci-Fi", imdb = "8.8", rt = "94%"),
            item("c_sci2", "Sci-Fi", imdb = "8.2", rt = "88%"),
            item("c_sci3", "Sci-Fi", imdb = "8.1", rt = "84%"),
            item("c_com1", "Comedy", imdb = "7.0", rt = "72%"),
            item("c_hor1", "Horror", imdb = "6.5", rt = "60%"),
            item("n1", "Drama"), // duplicate should be skipped
            item("c_act1", "Action", imdb = "8.0", rt = "85%"),
            item("c_ani1", "Anime", imdb = "8.9", rt = "96%"),
        )
        val watched = mapOf("sci-fi" to 10, "anime" to 8, "drama" to 2)
        val out = JellyfinRecommendationEngine.scoreAndBlend(latest, catalog, watched, limit = 10)
        assertEquals(10, out.size)
        assertEquals(4, out.count { it.isNew })
        assertEquals(6, out.count { !it.isNew })
        assertTrue(out.none { it.id == "c_hor1" || it.reasonTag.isBlank() })
        assertEquals("c_sci1", out.first { !it.isNew }.id)
    }

    @Test
    fun resolvesDefaultAndCustomClientPackage() {
        val def = FaserfRuntimeConfig()
        assertEquals("org.jellyfin.androidtv", JellyfinRecommendationEngine.resolveClientPackage(def, isPhone = false))
        assertEquals("org.jellyfin.mobile", JellyfinRecommendationEngine.resolveClientPackage(def, isPhone = true))
        val custom = def.copy(jellyfinClientPackage = "tv.emby.embyatv")
        assertEquals("tv.emby.embyatv", JellyfinRecommendationEngine.resolveClientPackage(custom, isPhone = false))
    }
}
