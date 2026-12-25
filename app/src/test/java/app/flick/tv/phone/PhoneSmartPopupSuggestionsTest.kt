// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSmartPopupSuggestionsTest {

    @Test
    fun pwaAppSurfacesUpdateManageAndClearCacheActions() {
        val result = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "pwa.home_wiki",
            appName = "Home Wiki",
            isPwa = true,
            hasUnreadNotifications = false,
            isPinnedHome = true,
            isPinnedDock = true,
        )
        assertEquals(
            listOf(
                PopupSuggestionActionKind.CHECK_PWA_UPDATE,
                PopupSuggestionActionKind.MANAGE_PWA,
                PopupSuggestionActionKind.CLEAR_PWA_CACHE,
            ),
            result.map { it.kind },
        )
        assertEquals("Check for update", result[0].label)
        assertEquals("Manage Web App", result[1].label)
        assertEquals("Clear web cache", result[2].label)
    }

    @Test
    fun activeNotificationPrioritizesMutePermanently() {
        val result = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "com.example.chat",
            appName = "Chat App",
            isPwa = false,
            hasUnreadNotifications = true,
            isPinnedHome = true,
            isPinnedDock = true,
            limit = 3,
        )
        assertEquals(PopupSuggestionActionKind.MUTE_APP_NOTIFS, result.first().kind)
        assertEquals("Mute permanently", result.first().label)
        assertTrue(result.any { it.kind == PopupSuggestionActionKind.OPEN_NOTIF_BLOCKER })
    }

    @Test
    fun mediaAndSmartHomeAppsExposeContextualHubSuggestions() {
        val media = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "com.spotify.music",
            appName = "Spotify",
            isMediaApp = true,
        )
        assertTrue(media.any { it.kind == PopupSuggestionActionKind.OPEN_MUSIC_HUB })

        val smartHome = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "io.homeassistant.companion.android",
            appName = "Home Assistant",
            isSmartHomeApp = true,
        )
        assertTrue(smartHome.any { it.kind == PopupSuggestionActionKind.OPEN_SMART_HOME })
    }

    @Test
    fun unpinnedAppsOfferPinToDockAndAddToHome() {
        val bothUnpinned = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "com.example.notes",
            appName = "Notes",
            isPinnedHome = false,
            isPinnedDock = false,
            limit = 3,
        )
        assertEquals(
            listOf(PopupSuggestionActionKind.PIN_DOCK, PopupSuggestionActionKind.PIN_HOME),
            bothUnpinned.map { it.kind },
        )

        val dockOnlyPinned = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "com.example.notes",
            appName = "Notes",
            isPinnedHome = false,
            isPinnedDock = true,
            limit = 3,
        )
        assertEquals(listOf(PopupSuggestionActionKind.PIN_HOME), dockOnlyPinned.map { it.kind })
    }

    @Test
    fun limitCapsReturnedSuggestionsAndHandlesZero() {
        val capped = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "pwa.media_hub",
            appName = "Media PWA",
            isPwa = true,
            hasUnreadNotifications = true,
            isPinnedHome = false,
            isPinnedDock = false,
            isMediaApp = true,
            isSmartHomeApp = true,
            limit = 2,
        )
        assertEquals(2, capped.size)
        assertEquals(PopupSuggestionActionKind.MUTE_APP_NOTIFS, capped.first().kind)
        assertFalse(capped.isEmpty())

        val empty = PhoneSmartPopupSuggestions.buildSuggestions(
            packageName = "pwa.media_hub",
            appName = "Media PWA",
            isPwa = true,
            limit = 0,
        )
        assertTrue(empty.isEmpty())
    }
}
