// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceNotificationSummarizerTest {
    @Test
    fun summarizesSnapchatContactBurstDeterministically() = runTest {
        val items = listOf(
            CapturedNotificationItem(
                id = "1", key = "k1", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Anna", title = "Anna", text = "Hat dir einen Snap gesendet",
                timestampMs = 3_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.SNAP, count = 3, isSilenced = true,
            ),
            CapturedNotificationItem(
                id = "2", key = "k2", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Anna", title = "Anna", text = "Hat dir eine Nachricht gesendet",
                timestampMs = 2_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.CHAT, count = 1, isSilenced = true,
            ),
            CapturedNotificationItem(
                id = "3", key = "k3", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Max", title = "Max", text = "New Snap",
                timestampMs = 1_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.SNAP, count = 2, isSilenced = true,
            ),
        )
        val summary = HeuristicDigestSummarizer().summarize("snapchat:direct", items)
        assertEquals(6, summary.itemCount)
        assertEquals("Snapchat · 6 von 2 Kontakten", summary.headline)
        assertTrue(summary.summaryText.contains("Anna (3 Snaps, 1 Chat)"))
        assertTrue(summary.summaryText.contains("Max (2 Snaps)"))
        assertEquals(DigestClusterSummary.ENGINE_HEURISTIC, summary.usedAiEngine)
    }

    @Test
    fun usesAiBackendWhenAvailableAndFallsBackWhenUnavailable() = runTest {
        val items = (1..3).map { i ->
            CapturedNotificationItem(
                id = "$i", key = "k$i", packageName = "com.whatsapp", appLabel = "WhatsApp",
                sender = "Team", title = "Team",
                text = "Dies ist eine etwas längere Nachricht Nummer $i für den On-Device Zusammenfassungstest.",
                timestampMs = i * 1_000L, category = NotificationDigestCategory.MESSAGING,
            )
        }
        val fakeAi = object : OnDeviceAiTextSummarizer {
            override val engineId = DigestClusterSummary.ENGINE_GEMINI_NANO
            override suspend fun isAvailable() = true
            override suspend fun summarizeBullets(promptText: String) = "Team hat 3 Status-Updates geteilt."
        }
        val aiSummary = TieredOnDeviceSummarizer(aiSummarizer = fakeAi).summarize("com.whatsapp:messaging", items)
        assertEquals(DigestClusterSummary.ENGINE_GEMINI_NANO, aiSummary.usedAiEngine)
        assertEquals("Team hat 3 Status-Updates geteilt.", aiSummary.summaryText)

        val unavailableAi = object : OnDeviceAiTextSummarizer {
            override val engineId = DigestClusterSummary.ENGINE_GEMINI_NANO
            override suspend fun isAvailable() = false
            override suspend fun summarizeBullets(promptText: String): String? = null
        }
        val fallbackSummary = TieredOnDeviceSummarizer(aiSummarizer = unavailableAi).summarize("com.whatsapp:messaging", items)
        assertEquals(DigestClusterSummary.ENGINE_HEURISTIC, fallbackSummary.usedAiEngine)
    }
}
