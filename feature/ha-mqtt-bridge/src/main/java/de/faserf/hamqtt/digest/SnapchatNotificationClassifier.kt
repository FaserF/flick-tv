// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

/**
 * Pure JVM classifier for Snapchat notifications (`com.snapchat.android`).
 *
 * Detects German and English notification strings so ungrouped Snapchat bursts can be:
 * - dropped immediately (`TYPING`)
 * - silently routed into the digest (`STORY`, `MEMORY`, `STREAK`, `FRIEND_SUGGESTION`, `PROMO`)
 * - grouped by contact into a single updatable notification (`SNAP`, `CHAT`)
 */
object SnapchatNotificationClassifier {
    const val PACKAGE_NAME = NotificationDigestConfig.SNAPCHAT_PACKAGE

    private val TYPING_PATTERNS = listOf(
        Regex("""\b(is typing|typing\.\.\.|schreibt gerade|schreibt|tippt gerade|tippt)\b""", RegexOption.IGNORE_CASE),
    )

    private val SNAP_PATTERNS = listOf(
        Regex("""\b(sent you a snap|new snap|snap from|hat dir einen snap|neuer snap|snap von|opened your snap|hat deinen snap)\b""", RegexOption.IGNORE_CASE),
        Regex("""\breplayed your snap|snap erneut angesehen\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(snap|foto-snap|video-snap)\b""", RegexOption.IGNORE_CASE),
    )

    private val CHAT_PATTERNS = listOf(
        Regex("""\b(sent you a chat|new chat|chat from|hat dir eine nachricht|neue nachricht|replied to you|hat geantwortet|antwortet)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(sent you a voice note|audio note|sprachnachricht|sent a photo|sent a video|hat ein foto gesendet|hat ein video gesendet)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(saved in chat|im chat gespeichert|took a screenshot|hat einen screenshot)\b""", RegexOption.IGNORE_CASE),
    )

    private val STORY_PATTERNS = listOf(
        Regex("""\b(added to their story|new story|hat ihrer story|hat seiner story|story hinzugefügt|posted a story|spotlight|trending)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(our story|snap map|public story|öffentliche story)\b""", RegexOption.IGNORE_CASE),
    )

    private val MEMORY_PATTERNS = listOf(
        Regex("""\b(memories|erinnerung|erinnerungen|on this day|an diesem tag|vor einem jahr|year ago|flashback|rückblick)\b""", RegexOption.IGNORE_CASE),
    )

    private val STREAK_PATTERNS = listOf(
        Regex("""\b(streak|snapstreak|flamme|flammen|hourglass|sanduhr|ending soon|läuft bald ab)\b""", RegexOption.IGNORE_CASE),
    )

    private val FRIEND_SUGGESTION_PATTERNS = listOf(
        Regex("""\b(quick add|schnell hinzufügen|added you|hat dich hinzugefügt|you may know|kennt ihr euch|friend suggestion|freundesvorschlag|new contact|neuer kontakt)\b""", RegexOption.IGNORE_CASE),
    )

    private val PROMO_PATTERNS = listOf(
        Regex("""\b(snapchat\+|snapchat plus|discover|entdecken|lens|filter|new lens|neue linse|special offer|angebot)\b""", RegexOption.IGNORE_CASE),
    )

    private val SENDER_PREFIX_PATTERNS = listOf(
        Regex("""^([^:\-\n]{1,42}?)\s+(?:sent you|hat dir|is typing|schreibt|tippt|added to|hat ihrer|hat seiner|replied|hat geantwortet|opened|hat deinen|took a screenshot|hat einen screenshot|added you|hat dich|saved in chat)\b""", RegexOption.IGNORE_CASE),
        Regex("""^(?:from|von)\s+([^:\-\n]{1,42})$""", RegexOption.IGNORE_CASE),
        Regex("""^([^:\n]{1,42}):\s+.+$"""),
    )

    private val GENERIC_TITLES = setOf(
        "snapchat",
        "memories",
        "erinnerungen",
        "spotlight",
        "discover",
        "entdecken",
        "quick add",
        "schnell hinzufügen",
        "new notification",
        "neue benachrichtigung",
        "team snapchat",
    )

    fun isSnapchat(packageName: String?): Boolean =
        packageName?.trim()?.equals(PACKAGE_NAME, ignoreCase = true) == true

    fun classify(title: String, text: String, channelId: String = ""): SnapchatEventType {
        val combined = listOf(title, text, channelId).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return SnapchatEventType.OTHER
        return when {
            TYPING_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.TYPING
            STREAK_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.STREAK
            MEMORY_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.MEMORY
            FRIEND_SUGGESTION_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.FRIEND_SUGGESTION
            STORY_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.STORY
            PROMO_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.PROMO
            CHAT_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.CHAT
            SNAP_PATTERNS.any { it.containsMatchIn(combined) } -> SnapchatEventType.SNAP
            else -> SnapchatEventType.OTHER
        }
    }

    fun antiSpamActionFor(eventType: SnapchatEventType): SnapchatAntiSpamAction = when {
        eventType == SnapchatEventType.TYPING -> SnapchatAntiSpamAction.DROP_IMMEDIATELY
        eventType.isDirectMessage -> SnapchatAntiSpamAction.GROUP_BY_CONTACT_SILENT_UPDATE
        eventType.isLowValueNoise -> SnapchatAntiSpamAction.SILENT_DIGEST_ONLY
        else -> SnapchatAntiSpamAction.GROUP_BY_CONTACT_SILENT_UPDATE
    }

    fun extractSender(title: String, text: String): String {
        val cleanTitle = title.trim()
        val cleanText = text.trim()
        if (cleanTitle.isNotEmpty() && cleanTitle.lowercase() !in GENERIC_TITLES) {
            for (pattern in SENDER_PREFIX_PATTERNS) {
                pattern.find(cleanTitle)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length in 1..40 }?.let {
                    if (it.lowercase() !in GENERIC_TITLES) return it
                }
            }
            // Snapchat commonly puts the friend's display name alone as notification title.
            if (cleanTitle.length in 1..38 && !cleanTitle.contains("snap", ignoreCase = true) && !cleanTitle.contains("story", ignoreCase = true)) {
                return cleanTitle
            }
        }
        for (pattern in SENDER_PREFIX_PATTERNS) {
            pattern.find(cleanText)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length in 1..40 }?.let {
                if (it.lowercase() !in GENERIC_TITLES) return it
            }
        }
        return "Snapchat"
    }
}
