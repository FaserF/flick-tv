// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapchatNotificationClassifierTest {
    @Test
    fun detectsTypingGermanAndEnglish() {
        assertEquals(SnapchatEventType.TYPING, SnapchatNotificationClassifier.classify("Anna", "schreibt gerade..."))
        assertEquals(SnapchatEventType.TYPING, SnapchatNotificationClassifier.classify("Anna", "is typing..."))
        assertEquals(
            SnapchatAntiSpamAction.DROP_IMMEDIATELY,
            SnapchatNotificationClassifier.antiSpamActionFor(SnapchatEventType.TYPING),
        )
    }

    @Test
    fun detectsSnapsAndChats() {
        assertEquals(SnapchatEventType.SNAP, SnapchatNotificationClassifier.classify("Max", "Hat dir einen Snap gesendet"))
        assertEquals(SnapchatEventType.SNAP, SnapchatNotificationClassifier.classify("Max", "sent you a Snap"))
        assertEquals(SnapchatEventType.CHAT, SnapchatNotificationClassifier.classify("Lisa", "Hat dir eine Nachricht gesendet"))
        assertEquals(SnapchatEventType.CHAT, SnapchatNotificationClassifier.classify("Lisa", "replied to you"))
        assertEquals(
            SnapchatAntiSpamAction.GROUP_BY_CONTACT_SILENT_UPDATE,
            SnapchatNotificationClassifier.antiSpamActionFor(SnapchatEventType.SNAP),
        )
    }

    @Test
    fun detectsNoiseTypes() {
        assertEquals(SnapchatEventType.STORY, SnapchatNotificationClassifier.classify("Mia", "Hat ihrer Story etwas hinzugefügt"))
        assertEquals(SnapchatEventType.MEMORY, SnapchatNotificationClassifier.classify("Memories", "Vor einem Jahr heute"))
        assertEquals(SnapchatEventType.STREAK, SnapchatNotificationClassifier.classify("Snapchat", "Euer Streak läuft bald ab"))
        assertEquals(SnapchatEventType.FRIEND_SUGGESTION, SnapchatNotificationClassifier.classify("Quick Add", "Kennt ihr euch?"))
        assertTrue(SnapchatEventType.STORY.isLowValueNoise)
        assertTrue(SnapchatEventType.STREAK.isLowValueNoise)
        assertFalse(SnapchatEventType.SNAP.isLowValueNoise)
        assertEquals(
            SnapchatAntiSpamAction.SILENT_DIGEST_ONLY,
            SnapchatNotificationClassifier.antiSpamActionFor(SnapchatEventType.STREAK),
        )
    }

    @Test
    fun extractsSenderCleanly() {
        assertEquals("Anna", SnapchatNotificationClassifier.extractSender("Anna", "Hat dir einen Snap gesendet"))
        assertEquals("Ben", SnapchatNotificationClassifier.extractSender("Ben sent you a Chat", ""))
        assertEquals("Snapchat", SnapchatNotificationClassifier.extractSender("Memories", "Vor einem Jahr heute"))
    }
}
