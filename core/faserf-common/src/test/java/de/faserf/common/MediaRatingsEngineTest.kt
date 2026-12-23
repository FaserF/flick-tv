package de.faserf.common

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
}
