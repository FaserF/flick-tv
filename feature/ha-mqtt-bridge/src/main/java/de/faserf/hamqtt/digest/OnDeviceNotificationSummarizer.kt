// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.withTimeoutOrNull

/** Contract for 100% on-device notification cluster summarization. */
interface OnDeviceSummarizer {
    suspend fun summarize(clusterKey: String, items: List<CapturedNotificationItem>): DigestClusterSummary
}

/** Optional AI backend abstraction (Gemini Nano via ML Kit GenAI / AICore on Pixel 10). */
interface OnDeviceAiTextSummarizer {
    val engineId: String
    suspend fun isAvailable(): Boolean
    suspend fun summarizeBullets(promptText: String): String?
}

/**
 * Deterministic, zero-latency Kotlin summarizer used everywhere (unit tests, non-Pixel devices,
 * small clusters, or whenever AICore/Gemini Nano is unavailable).
 */
class HeuristicDigestSummarizer : OnDeviceSummarizer {
    override suspend fun summarize(
        clusterKey: String,
        items: List<CapturedNotificationItem>,
    ): DigestClusterSummary {
        require(items.isNotEmpty()) { "items must not be empty" }
        val sorted = items.sortedByDescending { it.timestampMs }
        val latest = sorted.first()
        val totalCount = sorted.sumOf { it.count.coerceAtLeast(1) }
        val isSnapchat = SnapchatNotificationClassifier.isSnapchat(latest.packageName)
        val senderCounts = LinkedHashMap<String, Int>()
        for (it in sorted) {
            val sender = it.sender.ifBlank { it.title.ifBlank { it.appLabel } }
            senderCounts[sender] = (senderCounts[sender] ?: 0) + it.count.coerceAtLeast(1)
        }

        val noiseCount = sorted.filter { it.snapchatType?.isLowValueNoise == true }.sumOf { it.count.coerceAtLeast(1) }
        val headline = buildHeadline(latest, clusterKey, totalCount, senderCounts.size, isSnapchat)
        val summaryText = buildSummaryText(sorted, totalCount, senderCounts, isSnapchat, clusterKey)
        val previewLines = buildPreviewLines(sorted, isSnapchat)

        return DigestClusterSummary(
            clusterKey = clusterKey,
            packageName = latest.packageName,
            appLabel = if (isSnapchat) "Snapchat" else latest.appLabel,
            category = latest.category,
            headline = headline,
            summaryText = summaryText,
            itemCount = totalCount,
            noiseCount = noiseCount,
            senderBreakdown = senderCounts,
            previewLines = previewLines,
            latestTimestampMs = latest.timestampMs,
            latestKey = latest.key,
            isSilenced = sorted.any { it.isSilenced },
            usedAiEngine = DigestClusterSummary.ENGINE_HEURISTIC,
        )
    }

    private fun buildHeadline(
        latest: CapturedNotificationItem,
        clusterKey: String,
        totalCount: Int,
        senderCount: Int,
        isSnapchat: Boolean,
    ): String = when {
        clusterKey == "snapchat:noise" -> "Snapchat · $totalCount Hinweise gebündelt"
        clusterKey == "snapchat:direct" -> "Snapchat · $totalCount von $senderCount ${if (senderCount == 1) "Kontakt" else "Kontakten"}"
        isSnapchat -> "Snapchat · $totalCount"
        totalCount > 1 -> "${latest.appLabel} · $totalCount"
        else -> latest.appLabel
    }

    private fun buildSummaryText(
        sorted: List<CapturedNotificationItem>,
        totalCount: Int,
        senderCounts: Map<String, Int>,
        isSnapchat: Boolean,
        clusterKey: String,
    ): String {
        if (clusterKey == "snapchat:noise") {
            val typeCounts = sorted.groupingBy { it.snapchatType ?: SnapchatEventType.OTHER }
                .fold(0) { acc, item -> acc + item.count.coerceAtLeast(1) }
            return typeCounts.entries.joinToString(" · ") { (type, c) -> "${snapLabel(type, c)}" }
        }
        if (isSnapchat) {
            val bySender = sorted.groupBy { it.sender.ifBlank { "Snapchat" } }
            val parts = bySender.entries.take(3).map { (sender, list) ->
                val snaps = list.filter { it.snapchatType == SnapchatEventType.SNAP }.sumOf { it.count.coerceAtLeast(1) }
                val chats = list.filter { it.snapchatType == SnapchatEventType.CHAT }.sumOf { it.count.coerceAtLeast(1) }
                val detail = buildList {
                    if (snaps > 0) add("$snaps ${if (snaps == 1) "Snap" else "Snaps"}")
                    if (chats > 0) add("$chats ${if (chats == 1) "Chat" else "Chats"}")
                }.joinToString(", ").ifBlank { "${list.sumOf { it.count.coerceAtLeast(1) }} neu" }
                "$sender ($detail)"
            }
            val extra = if (bySender.size > 3) " +${bySender.size - 3} weitere" else ""
            return parts.joinToString(", ") + extra
        }
        if (senderCounts.size > 1) {
            val top = senderCounts.entries.take(3).joinToString(", ") { (k, v) ->
                if (v > 1) "$k ($v)" else k
            }
            val extra = if (senderCounts.size > 3) " +${senderCounts.size - 3}" else ""
            return "$totalCount Nachrichten: $top$extra"
        }
        val latest = sorted.first()
        val preview = latest.text.ifBlank { latest.title }.trim()
        return if (totalCount > 1 && preview.isNotBlank()) "×$totalCount · $preview" else preview.ifBlank { latest.appLabel }
    }

    private fun buildPreviewLines(
        sorted: List<CapturedNotificationItem>,
        isSnapchat: Boolean,
    ): List<String> = sorted.take(MAX_PREVIEW_LINES).map { item ->
        val prefix = if (isSnapchat && item.snapchatType != null) {
            "${item.sender.ifBlank { "Snapchat" }} (${snapShortType(item.snapchatType)})"
        } else {
            item.sender.ifBlank { item.title.ifBlank { item.appLabel } }
        }
        val body = item.text.trim()
        val suffix = if (item.count > 1) " ×${item.count}" else ""
        if (body.isNotBlank() && !body.equals(prefix, ignoreCase = true)) {
            "$prefix: ${body.take(80)}$suffix"
        } else {
            "$prefix$suffix"
        }
    }

    private fun snapLabel(type: SnapchatEventType, count: Int): String = when (type) {
        SnapchatEventType.STORY -> "$count ${if (count == 1) "Story" else "Stories"}"
        SnapchatEventType.MEMORY -> "$count ${if (count == 1) "Erinnerung" else "Erinnerungen"}"
        SnapchatEventType.STREAK -> "$count ${if (count == 1) "Streak" else "Streaks"}"
        SnapchatEventType.FRIEND_SUGGESTION -> "$count ${if (count == 1) "Vorschlag" else "Vorschläge"}"
        SnapchatEventType.PROMO -> "$count Promo"
        SnapchatEventType.SNAP -> "$count ${if (count == 1) "Snap" else "Snaps"}"
        SnapchatEventType.CHAT -> "$count ${if (count == 1) "Chat" else "Chats"}"
        else -> "$count Hinweise"
    }

    private fun snapShortType(type: SnapchatEventType): String = when (type) {
        SnapchatEventType.SNAP -> "Snap"
        SnapchatEventType.CHAT -> "Chat"
        SnapchatEventType.STORY -> "Story"
        SnapchatEventType.MEMORY -> "Erinnerung"
        SnapchatEventType.STREAK -> "Streak"
        SnapchatEventType.FRIEND_SUGGESTION -> "Vorschlag"
        SnapchatEventType.PROMO -> "Promo"
        SnapchatEventType.TYPING -> "Tippt"
        SnapchatEventType.OTHER -> "Info"
    }

    companion object {
        const val MAX_PREVIEW_LINES = 6
    }
}

/**
 * Reflection-safe adapter for Google ML Kit GenAI Summarization / AICore (Gemini Nano) on Pixel 10.
 *
 * Compiles and runs cleanly on every Android device & JVM test host without making AICore a hard
 * build dependency. Returns `null` whenever Gemini Nano is absent or unavailable.
 */
class MlKitGenAiSummarizerAdapter : OnDeviceAiTextSummarizer {
    override val engineId: String = DigestClusterSummary.ENGINE_GEMINI_NANO

    private val summarizationClass: Class<*>? by lazy {
        runCatching { Class.forName("com.google.mlkit.genai.summarization.Summarization") }.getOrNull()
    }

    override suspend fun isAvailable(): Boolean = summarizationClass != null

    override suspend fun summarizeBullets(promptText: String): String? {
        val clazz = summarizationClass ?: return null
        return runCatching {
            // Dynamically check feature status and invoke summarization when the optional ML Kit
            // GenAI artifact is bundled on supported Pixel 10 / AICore devices.
            val optionsBuilderClass = Class.forName("com.google.mlkit.genai.summarization.SummarizerOptions\$Builder")
            val optionsBuilder = optionsBuilderClass.getDeclaredConstructor().newInstance()
            val options = optionsBuilderClass.getMethod("build").invoke(optionsBuilder)
            val getClient = clazz.getMethod(
                "getClient",
                Class.forName("com.google.mlkit.genai.summarization.SummarizerOptions"),
            )
            val client = getClient.invoke(null, options) ?: return null
            val requestClass = Class.forName("com.google.mlkit.genai.summarization.SummarizationRequest")
            val reqBuilder = requestClass.getMethod("builder", String::class.java).invoke(null, promptText)
            val req = reqBuilder.javaClass.getMethod("build").invoke(reqBuilder)
            val future = client.javaClass.getMethod("runInference", requestClass).invoke(client, req)
            val result = future?.javaClass?.getMethod("get")?.invoke(future)
            result?.javaClass?.getMethod("getSummary")?.invoke(result)?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "ML Kit GenAI unavailable, falling back to heuristic: ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "MlKitGenAiAdapter"
    }
}

/**
 * Staged 100% on-device summarizer: uses [OnDeviceAiTextSummarizer] (Gemini Nano / AICore) when
 * enabled, available, and the cluster has enough text to benefit, else falls back immediately to
 * [HeuristicDigestSummarizer].
 */
class TieredOnDeviceSummarizer(
    private val aiSummarizer: OnDeviceAiTextSummarizer = MlKitGenAiSummarizerAdapter(),
    private val heuristic: HeuristicDigestSummarizer = HeuristicDigestSummarizer(),
    private val aiEnabledProvider: () -> Boolean = { true },
    private val aiTimeoutMs: Long = DEFAULT_AI_TIMEOUT_MS,
) : OnDeviceSummarizer {
    override suspend fun summarize(
        clusterKey: String,
        items: List<CapturedNotificationItem>,
    ): DigestClusterSummary {
        val base = heuristic.summarize(clusterKey, items)
        if (!aiEnabledProvider()) return base
        val totalTextChars = items.sumOf { it.title.length + it.text.length }
        if (items.size < MIN_ITEMS_FOR_AI || totalTextChars < MIN_CHARS_FOR_AI) return base
        if (!aiSummarizer.isAvailable()) return base

        val prompt = buildString {
            appendLine("Fasse diese Benachrichtigungen kurz auf Deutsch in 1-2 prägnanten Sätzen zusammen:")
            items.sortedByDescending { it.timestampMs }.take(MAX_AI_INPUT_ITEMS).forEach { it ->
                append("- ").append(it.sender.ifBlank { it.appLabel }).append(": ").append(it.text.ifBlank { it.title }).appendLine()
            }
        }
        val aiSummary = withTimeoutOrNull(aiTimeoutMs) {
            runCatching { aiSummarizer.summarizeBullets(prompt) }.getOrNull()
        }?.trim()?.takeIf { it.isNotBlank() } ?: return base

        return base.copy(
            summaryText = aiSummary,
            usedAiEngine = aiSummarizer.engineId,
        )
    }

    companion object {
        const val MIN_ITEMS_FOR_AI = 3
        const val MIN_CHARS_FOR_AI = 120
        const val MAX_AI_INPUT_ITEMS = 12
        const val DEFAULT_AI_TIMEOUT_MS = 1_500L
    }
}
