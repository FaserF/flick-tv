// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationHiderEngineTest {
    @Test
    fun matchesHomeAssistantLocationWarningPreset() {
        val rule = BuiltInHidePresets.homeAssistantLocationWarning
        val snap = NotificationMatchSnapshot(
            packageName = "io.homeassistant.companion.android",
            channelId = "Location disabled",
            title = "Location is disabled",
            text = "Enable location services for zone tracking",
            isOngoing = true,
            isClearable = false,
        )
        assertTrue(NotificationMatcher.matches(rule, snap))
        assertEquals(
            NotificationHiderEngine.ACTION_SNOOZE,
            NotificationHiderEngine.chooseSuppressionAction(rule.strategy, snap.isOngoing, snap.isClearable),
        )
    }

    @Test
    fun matchesPersonalSafetyCarCrashPreset() {
        val rule = BuiltInHidePresets.personalSafetyCarCrash
        val snap = NotificationMatchSnapshot(
            packageName = "com.google.android.apps.safetyhub",
            channelId = "CarCrashFeatureStateUpdatesChannel",
            title = "Can't detect car crashes",
            text = "Location permission is required",
            isOngoing = false,
            isClearable = true,
        )
        assertTrue(NotificationMatcher.matches(rule, snap))
        assertEquals(
            NotificationHiderEngine.ACTION_CANCEL,
            NotificationHiderEngine.chooseSuppressionAction(rule.strategy, snap.isOngoing, snap.isClearable),
        )
    }

    @Test
    fun disabledRuleAndEmptyFilterGuardNeverMatch() {
        val disabled = BuiltInHidePresets.homeAssistantLocationWarning.copy(enabled = false)
        val snap = NotificationMatchSnapshot(
            packageName = "io.homeassistant.companion.android",
            channelId = "Location disabled",
            title = "Location is disabled",
        )
        assertFalse(NotificationMatcher.matches(disabled, snap))

        val emptyRule = NotificationHideRule(id = "empty", label = "Empty")
        assertFalse(NotificationMatcher.matches(emptyRule, snap))
    }

    @Test
    fun supportsExactContainsAndSafeRegexModes() {
        val snap = NotificationMatchSnapshot(
            packageName = "com.example.app",
            channelId = "alerts_v2",
            title = "Sync Warning #42",
            text = "Retrying shortly",
            bigText = "Detailed error code: E_TIMEOUT",
            subText = "Background",
        )

        val exactRule = NotificationHideRule(
            id = "exact",
            label = "Exact",
            titlePattern = "sync warning #42",
            matchMode = NotificationMatchMode.EXACT,
            ignoreCase = true,
        )
        assertTrue(NotificationMatcher.matches(exactRule, snap))
        assertFalse(NotificationMatcher.matches(exactRule.copy(ignoreCase = false), snap))

        val regexTextRule = NotificationHideRule(
            id = "regex",
            label = "Regex",
            textPattern = "E_[A-Z]+",
            matchMode = NotificationMatchMode.REGEX,
        )
        assertTrue(NotificationMatcher.matches(regexTextRule, snap))

        val invalidRegexRule = regexTextRule.copy(textPattern = "[unclosed(")
        assertFalse(NotificationMatcher.matches(invalidRegexRule, snap))
    }

    @Test
    fun chooseSuppressionActionRespectsStrategies() {
        assertEquals(
            NotificationHiderEngine.ACTION_CANCEL,
            NotificationHiderEngine.chooseSuppressionAction(NotificationHideStrategy.CANCEL_ONLY, isOngoing = true, isClearable = false),
        )
        assertEquals(
            NotificationHiderEngine.ACTION_SNOOZE,
            NotificationHiderEngine.chooseSuppressionAction(NotificationHideStrategy.SNOOZE_ONLY, isOngoing = false, isClearable = true),
        )
        assertEquals(
            NotificationHiderEngine.ACTION_SNOOZE,
            NotificationHiderEngine.chooseSuppressionAction(NotificationHideStrategy.AUTO, isOngoing = true, isClearable = true),
        )
        assertEquals(
            NotificationHiderEngine.ACTION_SNOOZE,
            NotificationHiderEngine.chooseSuppressionAction(NotificationHideStrategy.AUTO, isOngoing = false, isClearable = false),
        )
        assertEquals(
            NotificationHiderEngine.ACTION_CANCEL,
            NotificationHiderEngine.chooseSuppressionAction(NotificationHideStrategy.AUTO, isOngoing = false, isClearable = true),
        )
    }

    @Test
    fun storeCrudBlockedCountAndHistoryCap() {
        val prefs = InMemoryNotificationHiderPrefs()
        val store = NotificationHiderStore(prefs)
        val rule = BuiltInHidePresets.homeAssistantLocationWarning
        store.upsertRule(rule)
        assertEquals(1, store.rules.value.size)

        store.setRuleEnabled(rule.id, false)
        assertFalse(store.rules.value.first().enabled)
        store.setRuleEnabled(rule.id, true)
        assertTrue(store.rules.value.first().enabled)

        val snap = NotificationMatchSnapshot(
            packageName = rule.packageName,
            channelId = rule.channelId,
            title = rule.titlePattern,
            text = "body",
        )
        for (i in 1..35) {
            store.recordBlocked(rule, snap, NotificationHiderEngine.ACTION_SNOOZE, timestampMs = i.toLong())
        }
        assertEquals(35L, store.rules.value.first().blockedCount)
        assertEquals(35L, store.rules.value.first().lastBlockedAtMs)
        assertEquals(NotificationHiderStore.MAX_HISTORY_SIZE, store.history.value.size)
        assertEquals(35L, store.history.value.first().timestampMs)

        val reloaded = NotificationHiderStore(prefs)
        assertEquals(1, reloaded.loadRules().size)
        assertEquals(35L, reloaded.rules.value.first().blockedCount)
        assertNotNull(NotificationMatcher.findFirstMatch(reloaded.rules.value, snap))

        store.clearHistory()
        assertTrue(store.history.value.isEmpty())

        store.removeRule(rule.id)
        assertTrue(store.rules.value.isEmpty())
        assertNull(NotificationMatcher.findFirstMatch(store.rules.value, snap))
    }
}
