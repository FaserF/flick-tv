// SPDX-License-Identifier: MIT
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Pure JVM tests for [DeniedArtworkAuthorities] session caching and permission-denial handling. */
class DeniedArtworkAuthoritiesTest {
    @Before
    fun setUp() {
        DeniedArtworkAuthorities.clearForTesting()
    }

    @Test
    fun extractsContentAuthorityAcrossUriShapes() {
        assertEquals(
            "com.edde746.plezy.watchnext.SystemShelfArtworkProvider",
            DeniedArtworkAuthorities.extractContentAuthority("content://com.edde746.plezy.watchnext.SystemShelfArtworkProvider/item/42"),
        )
        assertEquals(
            "example.provider",
            DeniedArtworkAuthorities.extractContentAuthority("CONTENT://example.provider?size=lg"),
        )
        assertEquals("bare.provider", DeniedArtworkAuthorities.extractContentAuthority("content://bare.provider"))
        assertNull(DeniedArtworkAuthorities.extractContentAuthority("https://example.com/poster.jpg"))
        assertNull(DeniedArtworkAuthorities.extractContentAuthority("content:///no-authority"))
        assertNull(DeniedArtworkAuthorities.extractContentAuthority(null))
    }

    @Test
    fun recordsDeniedAuthorityOnceAndSuppressesRepeats() {
        val uri1 = "content://com.edde746.plezy.watchnext.SystemShelfArtworkProvider/a"
        val uri2 = "content://com.edde746.plezy.watchnext.SystemShelfArtworkProvider/b"
        val okUri = "https://image.tmdb.org/t/p/w500/poster.jpg"
        val seen = mutableListOf<String>()

        assertTrue(DeniedArtworkAuthorities.isAllowed(uri1))
        assertTrue(
            DeniedArtworkAuthorities.recordDeniedIfPermissionError(uri1, SecurityException("Permission Denial")) {
                seen.add(it)
            },
        )
        assertFalse(
            DeniedArtworkAuthorities.recordDeniedIfPermissionError(uri2, SecurityException("Permission Denial")) {
                seen.add(it)
            },
        )
        assertEquals(listOf("com.edde746.plezy.watchnext.SystemShelfArtworkProvider"), seen)
        assertTrue(DeniedArtworkAuthorities.isDenied(uri1))
        assertTrue(DeniedArtworkAuthorities.isDenied(uri2))
        assertFalse(DeniedArtworkAuthorities.isAllowed(uri2))
        assertEquals(listOf(okUri), DeniedArtworkAuthorities.filterAllowed(listOf(uri1, okUri, uri2)))
    }

    @Test
    fun ignoresNonPermissionErrorsAndMatchesWrappedCauses() {
        val uri = "content://com.example.art/1"
        val seen = mutableListOf<String>()
        assertFalse(DeniedArtworkAuthorities.recordDeniedIfPermissionError(uri, IllegalStateException("decode failed")) { seen.add(it) })
        assertTrue(DeniedArtworkAuthorities.isAllowed(uri))
        assertTrue(seen.isEmpty())

        val wrapped = RuntimeException("wrapper", SecurityException("denied"))
        assertTrue(DeniedArtworkAuthorities.recordDeniedIfPermissionError(uri, wrapped) { seen.add(it) })
        assertEquals(listOf("com.example.art"), seen)
        assertTrue(DeniedArtworkAuthorities.isDenied(uri))
    }
}
