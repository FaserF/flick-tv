// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.faserf.common.FaserfLogger

/** Pure JVM matcher for permanent notification hide rules. */
object NotificationMatcher {
    fun matches(rule: NotificationHideRule, snap: NotificationMatchSnapshot): Boolean {
        if (!rule.enabled) return false
        val hasAnyFilter = rule.packageName.isNotBlank() ||
            rule.channelId.isNotBlank() ||
            rule.titlePattern.isNotBlank() ||
            rule.textPattern.isNotBlank()
        if (!hasAnyFilter) return false

        if (rule.packageName.isNotBlank() &&
            !snap.packageName.equals(rule.packageName.trim(), ignoreCase = true)
        ) {
            return false
        }

        if (rule.channelId.isNotBlank() &&
            !matchesPattern(snap.channelId, rule.channelId, rule.matchMode, rule.ignoreCase)
        ) {
            return false
        }

        if (rule.titlePattern.isNotBlank() &&
            !matchesPattern(snap.title, rule.titlePattern, rule.matchMode, rule.ignoreCase)
        ) {
            return false
        }

        if (rule.textPattern.isNotBlank()) {
            val combinedText = "${snap.text}\n${snap.bigText}\n${snap.subText}"
            if (!matchesPattern(combinedText, rule.textPattern, rule.matchMode, rule.ignoreCase)) {
                return false
            }
        }

        return true
    }

    fun findFirstMatch(
        rules: List<NotificationHideRule>,
        snap: NotificationMatchSnapshot,
    ): NotificationHideRule? = rules.firstOrNull { matches(it, snap) }

    private fun matchesPattern(
        candidate: String,
        pattern: String,
        mode: NotificationMatchMode,
        ignoreCase: Boolean,
    ): Boolean {
        val cleanPattern = pattern.trim()
        if (cleanPattern.isEmpty()) return true
        return when (mode) {
            NotificationMatchMode.CONTAINS -> candidate.contains(cleanPattern, ignoreCase = ignoreCase)
            NotificationMatchMode.EXACT -> candidate.equals(cleanPattern, ignoreCase = ignoreCase)
            NotificationMatchMode.REGEX -> runCatching {
                val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                Regex(cleanPattern, options).containsMatchIn(candidate)
            }.getOrDefault(false)
        }
    }
}

/**
 * Runtime suppression engine invoked by [LauncherNotificationListenerService] to permanently
 * cancel or rolling-snooze matched notifications and keep them out of launcher badges.
 */
object NotificationHiderEngine {
    private const val TAG = "NotificationHider"
    const val ACTION_CANCEL = "cancel"
    const val ACTION_SNOOZE = "snooze"
    const val SNOOZE_DURATION_MS: Long = 24L * 60L * 60L * 1000L

    fun chooseSuppressionAction(
        strategy: NotificationHideStrategy,
        isOngoing: Boolean,
        isClearable: Boolean,
    ): String = when (strategy) {
        NotificationHideStrategy.CANCEL_ONLY -> ACTION_CANCEL
        NotificationHideStrategy.SNOOZE_ONLY -> ACTION_SNOOZE
        NotificationHideStrategy.AUTO -> if (isOngoing || !isClearable) ACTION_SNOOZE else ACTION_CANCEL
    }

    fun shouldHide(store: NotificationHiderStore, sbn: StatusBarNotification): Boolean {
        val rules = store.rules.value
        if (rules.isEmpty()) return false
        return NotificationMatcher.findFirstMatch(rules, snapshotFrom(sbn)) != null
    }

    fun evaluateAndSuppress(
        service: NotificationListenerService,
        sbn: StatusBarNotification,
    ): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg == service.packageName) return false
        val store = NotificationHiderStore.get(service)
        val rules = store.rules.value
        if (rules.isEmpty()) return false
        val snap = snapshotFrom(sbn)
        val matched = NotificationMatcher.findFirstMatch(rules, snap) ?: return false
        val action = chooseSuppressionAction(matched.strategy, snap.isOngoing, snap.isClearable)
        val suppressed = applySuppression(service, sbn.key, matched.strategy, snap.isOngoing, action)
        if (suppressed) {
            store.recordBlocked(matched, snap, action)
            FaserfLogger.d(TAG, "Suppressed ${snap.packageName} via rule '${matched.label}' ($action)")
        }
        return suppressed
    }

    fun sweepActiveNotifications(service: NotificationListenerService): Int {
        val active = runCatching { service.activeNotifications }.getOrNull() ?: return 0
        var count = 0
        for (sbn in active) {
            if (evaluateAndSuppress(service, sbn)) {
                count++
            }
        }
        return count
    }

    fun listActiveCandidates(service: NotificationListenerService): List<ActiveNotificationCandidate> {
        val active = runCatching { service.activeNotifications }.getOrNull() ?: return emptyList()
        val pm = service.packageManager
        val ownPkg = service.packageName
        return active.mapNotNull { sbn ->
            val pkg = sbn.packageName ?: return@mapNotNull null
            if (pkg == ownPkg) return@mapNotNull null
            val snap = snapshotFrom(sbn)
            if (snap.title.isBlank() && snap.text.isBlank() && snap.bigText.isBlank()) return@mapNotNull null
            val appLabel = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg.substringAfterLast('.'))
            ActiveNotificationCandidate(
                key = sbn.key,
                packageName = pkg,
                appLabel = appLabel,
                channelId = snap.channelId,
                title = snap.title,
                text = snap.text,
                bigText = snap.bigText,
                isOngoing = snap.isOngoing,
                isClearable = snap.isClearable,
            )
        }.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.title.lowercase() }))
    }

    private fun applySuppression(
        service: NotificationListenerService,
        key: String,
        strategy: NotificationHideStrategy,
        isOngoing: Boolean,
        action: String,
    ): Boolean = when (action) {
        ACTION_CANCEL -> runCatching {
            service.cancelNotification(key)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "cancelNotification failed for $key", err)
        }.getOrDefault(false)

        ACTION_SNOOZE -> {
            val snoozed = runCatching {
                service.snoozeNotification(key, SNOOZE_DURATION_MS)
                true
            }.onFailure { err ->
                FaserfLogger.w(TAG, "snoozeNotification failed for $key", err)
            }.getOrDefault(false)
            // On Android 14+ ongoing notifications may also be dismissible; attempt best-effort cancel.
            if (Build.VERSION.SDK_INT >= 34 && strategy == NotificationHideStrategy.AUTO && isOngoing) {
                runCatching { service.cancelNotification(key) }
            }
            snoozed
        }

        else -> false
    }

    fun snapshotFrom(sbn: StatusBarNotification): NotificationMatchSnapshot {
        val n = sbn.notification
        val extras = n?.extras
        val isOngoing = n != null && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
        return NotificationMatchSnapshot(
            packageName = sbn.packageName.orEmpty(),
            channelId = n?.channelId.orEmpty(),
            title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim(),
            text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim(),
            bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim(),
            subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().trim(),
            isOngoing = isOngoing,
            isClearable = sbn.isClearable,
        )
    }
}
