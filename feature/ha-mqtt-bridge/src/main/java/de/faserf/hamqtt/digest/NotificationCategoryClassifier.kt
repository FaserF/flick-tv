// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

/**
 * Pure JVM multi-category classifier for on-device notification routing.
 *
 * Ensures VIP/calls/alarms/Smart Home alerts always bypass suppression while grouping
 * messengers, social noise, and promo/shopping/news notifications cleanly.
 */
object NotificationCategoryClassifier {
    private const val CAT_CALL = "call"
    private const val CAT_ALARM = "alarm"
    private const val CAT_EVENT = "event"
    private const val CAT_REMINDER = "reminder"
    private const val CAT_MSG = "msg"
    private const val CAT_EMAIL = "email"
    private const val CAT_SOCIAL = "social"
    private const val CAT_PROMO = "promo"
    private const val CAT_RECOMMENDATION = "recommendation"

    private val VIP_PACKAGES = setOf(
        "io.homeassistant.companion.android",
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.google.android.calendar",
        "com.google.android.apps.safetyhub",
    )

    private val MESSAGING_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "tw.nekomimi.nekogram",
        "org.thoughtcrime.securesms",
        "com.facebook.orca",
        "com.discord",
        "com.microsoft.teams",
        "com.slack",
        "com.google.android.apps.messaging",
        "com.android.mms",
    )

    private val SOCIAL_PACKAGES = setOf(
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.twitter.android",
        "com.x.android",
        "com.reddit.frontpage",
        "com.facebook.katana",
        "com.threads.android",
        "com.instagram.barcelona",
        "com.pinterest",
        "com.google.android.youtube",
        "com.beReal.ft",
    )

    private val PROMO_SHOPPING_NEWS_PACKAGES = setOf(
        "com.amazon.mShop.android.shopping",
        "com.ebay.kleinanzeigen",
        "com.ebay.mobile",
        "com.yazio.android",
        "com.yourcompany.lieferando",
        "de.zalando.mobile",
        "com.einnovation.temu",
        "com.alibaba.aliexpresshd",
        "de.mydealz",
        "de.paypal.android.p2pmobile",
        "com.google.android.apps.magazines",
        "com.upday.android",
        "de.spiegel.android.app.spon",
        "de.zeit.online",
        "de.tagesschau.app",
    )

    private val URGENT_KEYWORDS = listOf(
        "eingehender anruf", "incoming call", "verpasster anruf", "missed call",
        "alarm", "rauchmelder", "wasseralarm", "türklingel", "doorbell",
        "security alert", "sicherheitswarnung", "2fa", "verification code",
        "bestätigungscode", "einmalcode", "otp",
    )

    private val PROMO_KEYWORDS = listOf(
        "rabatt", "sale", "deal", "angebot", "gutschein", "coupon",
        "% off", "sparen", "flash sale", "newsletter", "jetzt entdecken",
        "nur heute", "limited time", "eilmeldung", "breaking news",
    )

    private val SOCIAL_NOISE_KEYWORDS = listOf(
        "liked your", "gefällt dein", "started following", "folgt dir",
        "mentioned you", "hat dich erwähnt", "new reel", "neues reel",
        "is live", "ist live", "recommended for you", "empfohlen für dich",
    )

    private val DM_KEYWORDS = listOf(
        "sent you a message", "hat dir eine nachricht", "direktnachricht", "direct message",
        "new message", "neue nachricht", "replied", "geantwortet",
    )

    fun classify(
        packageName: String,
        androidCategory: String?,
        title: String,
        text: String,
        snapchatType: SnapchatEventType? = null,
        vipPackages: Set<String> = emptySet(),
        vipKeywords: Set<String> = emptySet(),
    ): NotificationDigestCategory {
        val pkg = packageName.trim().lowercase()
        val cat = androidCategory?.trim()?.lowercase().orEmpty()
        val combined = "$title $text".lowercase()

        // 1. User-configured VIP always wins.
        if (vipPackages.any { it.equals(pkg, ignoreCase = true) }) {
            return NotificationDigestCategory.PRIORITY_VIP
        }
        if (vipKeywords.any { kw -> kw.isNotBlank() && combined.contains(kw.lowercase()) }) {
            return NotificationDigestCategory.PRIORITY_VIP
        }

        // 2. Snapchat special routing.
        if (snapchatType != null) {
            return when {
                snapchatType.isLowValueNoise -> NotificationDigestCategory.SOCIAL_NOISE
                snapchatType.isDirectMessage -> NotificationDigestCategory.MESSAGING
                snapchatType == SnapchatEventType.TYPING -> NotificationDigestCategory.SOCIAL_NOISE
                else -> NotificationDigestCategory.MESSAGING
            }
        }

        // 3. Critical OS / Smart Home / Alarm / 2FA alerts.
        if (cat == CAT_CALL || cat == CAT_ALARM || cat == CAT_EVENT || cat == CAT_REMINDER ||
            pkg in VIP_PACKAGES || URGENT_KEYWORDS.any { combined.contains(it) }
        ) {
            return NotificationDigestCategory.PRIORITY_VIP
        }

        // 4. Direct messaging & email.
        if (cat == CAT_MSG || pkg in MESSAGING_PACKAGES || (pkg == "com.instagram.android" && DM_KEYWORDS.any { combined.contains(it) })) {
            return NotificationDigestCategory.MESSAGING
        }

        // 5. Promo / shopping / news.
        if (cat == CAT_PROMO || cat == CAT_RECOMMENDATION || pkg in PROMO_SHOPPING_NEWS_PACKAGES ||
            PROMO_KEYWORDS.any { combined.contains(it) }
        ) {
            return NotificationDigestCategory.PROMO_SHOPPING_NEWS
        }

        // 6. Social noise.
        if (cat == CAT_SOCIAL || pkg in SOCIAL_PACKAGES || SOCIAL_NOISE_KEYWORDS.any { combined.contains(it) }) {
            return NotificationDigestCategory.SOCIAL_NOISE
        }

        // 7. Emails default to promo/news unless matched as VIP above.
        if (cat == CAT_EMAIL) {
            return NotificationDigestCategory.PROMO_SHOPPING_NEWS
        }

        return NotificationDigestCategory.SYSTEM_OTHER
    }

    /** Compute stable cluster key for grouping & updating silent digest notifications. */
    fun clusterKeyFor(item: CapturedNotificationItem): String = when {
        SnapchatNotificationClassifier.isSnapchat(item.packageName) && item.snapchatType?.isLowValueNoise == true ->
            "snapchat:noise"
        SnapchatNotificationClassifier.isSnapchat(item.packageName) ->
            "snapchat:direct"
        else -> "${item.packageName}:${item.category.name.lowercase()}"
    }
}
