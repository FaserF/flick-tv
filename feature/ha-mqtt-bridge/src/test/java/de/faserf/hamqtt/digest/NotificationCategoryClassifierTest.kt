// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationCategoryClassifierTest {
    @Test
    fun prioritizesVipAndSmartHome() {
        assertEquals(
            NotificationDigestCategory.PRIORITY_VIP,
            NotificationCategoryClassifier.classify(
                packageName = "io.homeassistant.companion.android",
                androidCategory = null,
                title = "Haustür",
                text = "Bewegung erkannt",
            ),
        )
        assertEquals(
            NotificationDigestCategory.PRIORITY_VIP,
            NotificationCategoryClassifier.classify(
                packageName = "com.whatsapp",
                androidCategory = "call",
                title = "Anna",
                text = "Eingehender Anruf",
            ),
        )
        assertEquals(
            NotificationDigestCategory.PRIORITY_VIP,
            NotificationCategoryClassifier.classify(
                packageName = "com.example.bank",
                androidCategory = null,
                title = "Sicherheit",
                text = "Dein Bestätigungscode lautet 123456",
            ),
        )
    }

    @Test
    fun classifiesMessagingSocialAndPromo() {
        assertEquals(
            NotificationDigestCategory.MESSAGING,
            NotificationCategoryClassifier.classify("com.whatsapp", "msg", "Max", "Hallo!"),
        )
        assertEquals(
            NotificationDigestCategory.MESSAGING,
            NotificationCategoryClassifier.classify(
                packageName = SnapchatNotificationClassifier.PACKAGE_NAME,
                androidCategory = null,
                title = "Lisa",
                text = "Hat dir einen Snap gesendet",
                snapchatType = SnapchatEventType.SNAP,
            ),
        )
        assertEquals(
            NotificationDigestCategory.SOCIAL_NOISE,
            NotificationCategoryClassifier.classify(
                packageName = SnapchatNotificationClassifier.PACKAGE_NAME,
                androidCategory = null,
                title = "Memories",
                text = "Vor einem Jahr",
                snapchatType = SnapchatEventType.MEMORY,
            ),
        )
        assertEquals(
            NotificationDigestCategory.PROMO_SHOPPING_NEWS,
            NotificationCategoryClassifier.classify(
                packageName = "com.amazon.mShop.android.shopping",
                androidCategory = "promo",
                title = "Blitzangebot",
                text = "50% Rabatt nur heute!",
            ),
        )
    }

    @Test
    fun splitsSnapchatDirectAndNoiseClusterKeys() {
        val snapItem = CapturedNotificationItem(
            id = "1", key = "k1", packageName = SnapchatNotificationClassifier.PACKAGE_NAME,
            appLabel = "Snapchat", sender = "Anna", title = "Anna", text = "Snap",
            timestampMs = 1_000L, category = NotificationDigestCategory.MESSAGING, snapchatType = SnapchatEventType.SNAP,
        )
        val streakItem = snapItem.copy(
            id = "2", key = "k2", category = NotificationDigestCategory.SOCIAL_NOISE, snapchatType = SnapchatEventType.STREAK,
        )
        assertEquals("snapchat:direct", NotificationCategoryClassifier.clusterKeyFor(snapItem))
        assertEquals("snapchat:noise", NotificationCategoryClassifier.clusterKeyFor(streakItem))
    }
}
