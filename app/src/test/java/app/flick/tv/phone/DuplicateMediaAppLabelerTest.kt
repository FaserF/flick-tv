// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateMediaAppLabelerTest {
    @Test
    fun leavesOriginalUnchangedWhenNoPatchedVariantExists() {
        val apps = listOf(
            AppEntry("com.google.android.youtube", "YouTube"),
            AppEntry("com.google.android.apps.youtube.music", "YT Music"),
        )
        val out = DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps)
        assertEquals("YouTube", out[0].name)
        assertEquals("YT Music", out[1].name)
    }

    @Test
    fun marksOriginalYouTubeAndMusicWhenRevancedOrMorpheInstalled() {
        val apps = listOf(
            AppEntry("com.google.android.youtube", "YouTube"),
            AppEntry("app.revanced.android.youtube", "YouTube"),
            AppEntry("com.google.android.apps.youtube.music", "YT Music"),
            AppEntry("app.morphe.android.apps.youtube.music", "YT Music Morphe"),
        )
        val out = DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps)
        assertEquals("YouTube (Orig)", out[0].name)
        assertEquals("YouTube", out[1].name)
        assertEquals("YT Music (Orig)", out[2].name)
        assertEquals("YT Music Morphe", out[3].name)
        assertTrue(DuplicateMediaAppLabeler.isOriginalDisambiguatedLabel(out[0].name))
    }

    @Test
    fun doesNotCrossTriggerMusicPatchOnMainYouTube() {
        val apps = listOf(
            AppEntry("com.google.android.youtube", "YouTube"),
            AppEntry("app.revanced.android.apps.youtube.music", "YT Music"),
        )
        val out = DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps)
        assertEquals("YouTube", out[0].name)
    }
}
