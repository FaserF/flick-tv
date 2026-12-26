// SPDX-License-Identifier: MIT
package de.faserf.common

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemConfigBootstrapDeltaTest {
    private class FakeEditor : SharedPreferences.Editor {
        val values = linkedMapOf<String, Any?>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { values[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { this.values[key] = values }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { values[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { values[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { values[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { values[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { values.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { values.clear() }
        override fun commit(): Boolean = true
        override fun apply() = Unit
    }

    @Test
    fun noChangeProducesCleanEditor() {
        val base = FaserfRuntimeConfig()
        val editor = FakeEditor()
        assertFalse(EcosystemConfigBootstrap.writeDeltaToEditor(editor, base, base))
        assertTrue(editor.values.isEmpty())
    }

    @Test
    fun deltaWritesScreensaverBooleansAndTvStandaloneVirtualApps() {
        val prev = FaserfRuntimeConfig()
        val next = prev.copy(
            screensaverShowNotifications = !prev.screensaverShowNotifications,
            screensaverShowAiBriefing = !prev.screensaverShowAiBriefing,
            screensaverShowAppliances = !prev.screensaverShowAppliances,
            screensaverShowTransit = !prev.screensaverShowTransit,
            screensaverShowCalendar = !prev.screensaverShowCalendar,
            screensaverShowNews = !prev.screensaverShowNews,
            screensaverShowMediaPicks = !prev.screensaverShowMediaPicks,
            screensaverShowFleetPill = !prev.screensaverShowFleetPill,
            livingRoomChatPrivacy = !prev.livingRoomChatPrivacy,
            tvStandaloneVirtualAppsEnabled = !prev.tvStandaloneVirtualAppsEnabled,
        )
        val editor = FakeEditor()
        assertTrue(EcosystemConfigBootstrap.writeDeltaToEditor(editor, prev, next))
        val expectedKeys = setOf(
            "show_notifications",
            "show_ai_briefing",
            "show_appliances",
            "show_transit",
            "show_calendar",
            "show_news",
            "show_media_picks",
            "show_fleet_pill",
            "living_room_chat_privacy",
            "tv_standalone_virtual_apps_enabled",
        )
        assertEquals(expectedKeys, editor.values.keys)
        expectedKeys.forEach { key ->
            assertEquals("Expected flipped value for $key", false, editor.values[key])
        }
    }
}
