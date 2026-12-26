// SPDX-License-Identifier: MIT
package de.faserf.common.news

/**
 * Supported Google News topic streams plus local/custom categories.
 */
enum class NewsTopic(
    val id: String,
    val googleTopicId: String?,
    val defaultAccentHex: String,
) {
    TOP("TOP", null, "#38BDF8"),
    TECHNOLOGY("TECHNOLOGY", "TECHNOLOGY", "#60A5FA"),
    WORLD("WORLD", "WORLD", "#A78BFA"),
    BUSINESS("BUSINESS", "BUSINESS", "#34D399"),
    SCIENCE("SCIENCE", "SCIENCE", "#22D3EE"),
    SPORTS("SPORTS", "SPORTS", "#F59E0B"),
    ENTERTAINMENT("ENTERTAINMENT", "ENTERTAINMENT", "#F472B6"),
    HEALTH("HEALTH", "HEALTH", "#4ADE80"),
    LOCAL("LOCAL", "NATION", "#FB923C");

    fun displayLabel(german: Boolean): String = when (this) {
        TOP -> if (german) "Top" else "Top"
        TECHNOLOGY -> if (german) "Tech" else "Tech"
        WORLD -> if (german) "Welt" else "World"
        BUSINESS -> if (german) "Wirtschaft" else "Business"
        SCIENCE -> if (german) "Wissenschaft" else "Science"
        SPORTS -> if (german) "Sport" else "Sports"
        ENTERTAINMENT -> if (german) "Unterhaltung" else "Entertainment"
        HEALTH -> if (german) "Gesundheit" else "Health"
        LOCAL -> if (german) "Lokal" else "Local"
    }

    companion object {
        fun fromId(raw: String?): NewsTopic? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class CustomRssFeed(
    val id: String,
    val name: String,
    val url: String,
    val accentHex: String = "#38BDF8",
    val enabled: Boolean = true,
)

data class NewsArticle(
    val id: String,
    val title: String,
    val summary: String,
    val url: String,
    val resolvedUrl: String = "",
    val imageUrl: String = "",
    val sourceName: String = "",
    val topicId: String = "TOP",
    val publishedAtMs: Long = 0L,
    val isBreaking: Boolean = false,
    val aiTldr: String = "",
)

data class ExtractedArticleContent(
    val title: String,
    val byline: String = "",
    val siteName: String = "",
    val heroImageUrl: String = "",
    val paragraphs: List<String> = emptyList(),
    val readingMinutes: Int = 1,
    val sourceUrl: String,
    val isFallbackOnly: Boolean = false,
    val failureReason: String = "",
    val extractedVia: String = "",
)
