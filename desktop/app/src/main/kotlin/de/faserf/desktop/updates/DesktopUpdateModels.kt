// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

enum class DesktopUpdateChannel(val wire: String, val label: String) {
    STABLE("stable", "Stable"),
    BETA("beta", "Beta"),
    DEV("dev", "Dev");

    companion object {
        fun fromWire(value: String?): DesktopUpdateChannel = when (value?.trim()?.lowercase()) {
            "beta", "rc", "prerelease" -> BETA
            "dev", "nightly", "alpha" -> DEV
            else -> STABLE
        }
    }
}

enum class DesktopAutoUpdatePolicy(val wire: String, val label: String, val description: String) {
    CHECK_NOTIFY("check_notify", "Check & Notify", "Check periodically and show a notification."),
    BACKGROUND_DOWNLOAD("background_download", "Background Download", "Download & verify in background, then prompt."),
    AUTO_INSTALL("auto_install", "Full Auto-Update", "Stage & silently install when idle or on exit.");

    companion object {
        fun fromWire(value: String?): DesktopAutoUpdatePolicy =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: CHECK_NOTIFY
    }
}

enum class DesktopUpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY,
    COUNTDOWN_INSTALL,
    INSTALLING,
    ERROR,
}

data class DesktopChangelogSection(
    val category: String,
    val items: List<String>,
)

data class DesktopReleaseNotesEntry(
    val tag: String,
    val version: String,
    val publishedAt: String,
    val sections: List<DesktopChangelogSection>,
    val rawMarkdown: String,
)

data class DesktopAvailableUpdate(
    val version: String,
    val tag: String,
    val publishedAt: String,
    val downloadUrl: String,
    val assetName: String,
    val sizeBytes: Long,
    val sha256: String?,
    val checksumsUrl: String?,
    val channel: DesktopUpdateChannel,
    val changelogMarkdown: String,
    val changelogEntries: List<DesktopReleaseNotesEntry>,
    val releaseUrl: String,
    val appcastItem: AppcastItem? = null,
)

data class DesktopUpdateState(
    val currentVersion: String = "0.5.0",
    val channel: DesktopUpdateChannel = DesktopUpdateChannel.STABLE,
    val checkIntervalHours: Int = 24,
    val autoPolicy: DesktopAutoUpdatePolicy = DesktopAutoUpdatePolicy.CHECK_NOTIFY,
    val phase: DesktopUpdatePhase = DesktopUpdatePhase.IDLE,
    val available: DesktopAvailableUpdate? = null,
    val whatsNewRelease: DesktopReleaseNotesEntry? = null,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val countdownSeconds: Int = 0,
    val lastCheckedAtMs: Long = 0L,
    val pendingInstallOnExit: Boolean = false,
    val bannerDismissedForVersion: String? = null,
    val message: String? = null,
)

/** Pure-Kotlin SemVer comparison, channel filtering, and multi-version changelog parsing. */
object DesktopUpdateLogic {
    val ALLOWED_INTERVAL_HOURS = listOf(0, 4, 6, 12, 24)
    const val DEFAULT_INTERVAL_HOURS = 24
    const val DEV_DEFAULT_INTERVAL_HOURS = 4
    val SILENT_INSTALLER_ARGS = listOf("/VERYSILENT", "/SP-", "/CLOSEAPPLICATIONS", "/RESTARTAPPLICATIONS", "/NORESTART")

    fun effectiveIntervalForChannelChange(
        previous: DesktopUpdateChannel,
        next: DesktopUpdateChannel,
        currentIntervalHours: Int,
        explicitIntervalHours: Int? = null,
    ): Int {
        if (explicitIntervalHours != null) {
            return if (explicitIntervalHours in ALLOWED_INTERVAL_HOURS) explicitIntervalHours else DEFAULT_INTERVAL_HOURS
        }
        if (next == DesktopUpdateChannel.DEV && previous != DesktopUpdateChannel.DEV) return DEV_DEFAULT_INTERVAL_HOURS
        return if (currentIntervalHours in ALLOWED_INTERVAL_HOURS) currentIntervalHours else DEFAULT_INTERVAL_HOURS
    }

    private data class SemVer(val core: List<Int>, val pre: String)

    private fun parseVersion(raw: String): SemVer {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val coreStr = clean.substringBefore('-')
        val preStr = if ('-' in clean) clean.substringAfter('-') else ""
        val core = coreStr.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        return SemVer(core, preStr)
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val c = parseVersion(candidate)
        val k = parseVersion(current)
        val len = maxOf(c.core.size, k.core.size)
        for (i in 0 until len) {
            val cv = c.core.getOrElse(i) { 0 }
            val kv = k.core.getOrElse(i) { 0 }
            if (cv != kv) return cv > kv
        }
        if (c.pre == k.pre) return false
        if (c.pre.isEmpty()) return true
        if (k.pre.isEmpty()) return false
        val cParts = c.pre.split('.')
        val kParts = k.pre.split('.')
        for (i in 0 until minOf(cParts.size, kParts.size)) {
            val cn = cParts[i].toIntOrNull()
            val kn = kParts[i].toIntOrNull()
            val cmp = if (cn != null && kn != null) cn.compareTo(kn) else cParts[i].compareTo(kParts[i])
            if (cmp != 0) return cmp > 0
        }
        return cParts.size > kParts.size
    }

    fun matchesChannel(tag: String, prerelease: Boolean, channel: DesktopUpdateChannel): Boolean {
        val lower = tag.lowercase()
        val isDevTag = lower.contains("-dev") || lower.contains("nightly") || lower.contains("-alpha")
        val isBetaTag = lower.contains("-beta") || lower.contains("-rc")
        return when (channel) {
            DesktopUpdateChannel.STABLE -> !prerelease && !isDevTag && !isBetaTag
            DesktopUpdateChannel.BETA -> !isDevTag
            DesktopUpdateChannel.DEV -> true
        }
    }

    fun isSnoozed(snoozedUntilMs: Long, nowMs: Long): Boolean = snoozedUntilMs > 0L && nowMs < snoozedUntilMs

    fun parseChangelogSections(markdown: String): List<DesktopChangelogSection> {
        val breaking = mutableListOf<String>()
        val highlights = mutableListOf<String>()
        val features = mutableListOf<String>()
        val fixes = mutableListOf<String>()
        val other = mutableListOf<String>()

        var currentHeading = ""
        for (rawLine in markdown.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#")) {
                currentHeading = line.trimStart('#').trim().lowercase()
                continue
            }
            val isBullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")
            if (!isBullet) continue
            val item = line.drop(2).trim()
            val lower = item.lowercase()
            when {
                currentHeading.contains("breaking") || lower.startsWith("breaking") || lower.contains("breaking change") -> breaking += item
                currentHeading.contains("highlight") -> highlights += item
                currentHeading.contains("fix") || currentHeading.contains("bug") || lower.startsWith("fix") -> fixes += item
                currentHeading.contains("feat") || currentHeading.contains("added") || currentHeading.contains("new") || lower.startsWith("feat") -> features += item
                else -> other += item
            }
        }
        return buildList {
            if (breaking.isNotEmpty()) add(DesktopChangelogSection("Breaking", breaking))
            if (highlights.isNotEmpty()) add(DesktopChangelogSection("Highlights", highlights))
            if (features.isNotEmpty()) add(DesktopChangelogSection("Features", features))
            if (fixes.isNotEmpty()) add(DesktopChangelogSection("Fixes", fixes))
            if (other.isNotEmpty()) add(DesktopChangelogSection("Other", other))
        }
    }
}
