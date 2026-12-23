package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MediaRatingsEngineTest {
    @Test
    fun parsesOmdbImdbRottenTomatoesAndYear() {
        val sample = """
            {
              "Response": "True",
              "Year": "2022–",
              "imdbRating": "8.1",
              "Ratings": [
                {"Source": "Internet Movie Database", "Value": "8.1/10"},
                {"Source": "Rotten Tomatoes", "Value": "73%"}
              ]
            }
        """.trimIndent()
        val parsed = MediaRatingsEngine.parseOmdbResponse(sample)
        assertNotNull(parsed)
        assertEquals("8.1", parsed!!.imdb)
        assertEquals("73%", parsed.rottenTomatoes)
        assertEquals("2022", parsed.year)
    }

    @Test
    fun ignoresNotAvailableAndFalseResponses() {
        assertNull(MediaRatingsEngine.parseOmdbResponse("""{"Response":"False","Error":"Movie not found!"}"""))
        val na = MediaRatingsEngine.parseOmdbResponse("""{"Response":"True","Year":"N/A","imdbRating":"N/A","Ratings":[]}""")
        assertNull(na)
    }

    @Test
    fun parsesMdblistSearchPayload() {
        val sample = """
            {
              "search": [
                {
                  "year": 2024,
                  "ratings": [
                    {"source": "imdb", "value": 7.9},
                    {"source": "tomatoes", "value": 88}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = MediaRatingsEngine.parseMdblistResponse(sample)
        assertNotNull(parsed)
        assertEquals("7.9", parsed!!.imdb)
        assertEquals("88%", parsed.rottenTomatoes)
        assertEquals("2024", parsed.year)
    }

    @Test
    fun parsesJellyfinItemsWith4kHdrAndRatings() {
        val sample = """
            {
              "Items": [
                {
                  "Name": "Wednesday",
                  "CommunityRating": 8.1,
                  "CriticRating": 73,
                  "ProductionYear": 2022,
                  "RunTimeTicks": 30000000000,
                  "MediaStreams": [
                    {"Type": "Video", "Width": 3840, "VideoRange": "HDR"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = MediaRatingsEngine.parseJellyfinItemsResponse(sample, "Wednesday")
        assertNotNull(parsed)
        assertEquals("8.1", parsed!!.imdb)
        assertEquals("73%", parsed.rottenTomatoes)
        assertEquals("2022", parsed.year)
        assertEquals(50, parsed.runtimeMin)
        assertEquals("4K HDR", parsed.qualityTag)
    }

    @Test
    fun parsesSeerrCombinedRatingsPayload() {
        val item = JSONObject(
            """{"id":42,"mediaType":"movie","releaseDate":"2024-03-01","voteAverage":8.3}""",
        )
        val ratings = """
            {
              "rt": {"criticsScore": 92, "audienceScore": 95},
              "imdb": {"rating": 8.5}
            }
        """.trimIndent()
        val parsed = MediaRatingsEngine.parseSeerrRatingsResponse(item, ratings)
        assertNotNull(parsed)
        assertEquals("8.5", parsed!!.imdb)
        assertEquals("92%", parsed.rottenTomatoes)
        assertEquals("95%", parsed.rtAudience)
        assertEquals("8.3", parsed.tmdb)
        assertEquals("2024", parsed.year)
    }

    @Test
    fun cleansTruncatedMediaTitlesForLookup() {
        assertEquals("MASHLE: MAGIC", SeerrWallpaperEngine.cleanMediaTitle("MASHLE: MAGIC A..."))
        assertEquals("Teach You a", SeerrWallpaperEngine.cleanMediaTitle("Teach You a Les…"))
        assertEquals("Saga of Tanya the Evil", SeerrWallpaperEngine.cleanMediaTitle("Saga of Tanya the Evil S01E03"))
    }
}
