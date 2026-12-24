// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class OsMessagingMessage(
    val sender: String,
    val text: String,
    val timestampMs: Long,
)

data class OsMessagingThread(
    val key: String,
    val packageName: String,
    val conversationTitle: String,
    val sender: String,
    val shortcutId: String?,
    val messages: List<OsMessagingMessage>,
    val hasInlineReply: Boolean,
    val hasMarkRead: Boolean,
    val postTimeMs: Long,
)

/**
 * Extracts active WhatsApp and Telegram messaging threads from OS notifications
 * and caches their PendingIntent / RemoteInput handles for inline reply and mark-read.
 */
object MessagingNotificationBridge {
    private const val TAG = "MessagingNotifBridge"
    private const val MAX_MESSAGES_PER_THREAD = 20

    val SUPPORTED_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "tw.nekomimi.nekogram",
    )

    private val MARK_READ_KEYWORDS = listOf(
        "mark as read",
        "mark read",
        "als gelesen",
        "gelesen",
    )

    private val REPLY_KEYWORDS = listOf(
        "reply",
        "antworten",
        "answer",
    )

    private data class CachedActionRefs(
        val contentIntent: PendingIntent?,
        val replyIntent: PendingIntent?,
        val remoteInputs: Array<RemoteInput>?,
        val markReadIntent: PendingIntent?,
    )

    private val stateLock = Any()
    private val threadsByKey = LinkedHashMap<String, OsMessagingThread>()
    private val actionRefs = ConcurrentHashMap<String, CachedActionRefs>()

    private val _threads = MutableStateFlow<List<OsMessagingThread>>(emptyList())
    val threads: StateFlow<List<OsMessagingThread>> = _threads.asStateFlow()

    fun isSupportedPackage(packageName: String?): Boolean =
        !packageName.isNullOrBlank() && packageName in SUPPORTED_PACKAGES

    fun isMarkReadLabel(label: String?): Boolean {
        val normalized = label?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return false
        return MARK_READ_KEYWORDS.any { normalized.contains(it) }
    }

    fun isReplyLabel(label: String?): Boolean {
        val normalized = label?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return false
        return REPLY_KEYWORDS.any { normalized.contains(it) }
    }

    fun filterAndNormalizeMessages(
        raw: List<OsMessagingMessage>,
        maxMessages: Int = MAX_MESSAGES_PER_THREAD,
    ): List<OsMessagingMessage> {
        val limit = maxMessages.coerceAtLeast(1)
        return raw.asSequence()
            .map { msg ->
                OsMessagingMessage(
                    sender = msg.sender.trim(),
                    text = msg.text.trim(),
                    timestampMs = msg.timestampMs,
                )
            }
            .filter { it.text.isNotEmpty() }
            .sortedBy { it.timestampMs }
            .toList()
            .takeLast(limit)
    }

    fun sortThreads(threads: Collection<OsMessagingThread>): List<OsMessagingThread> =
        threads.sortedWith(
            compareByDescending<OsMessagingThread> { thread ->
                thread.messages.maxOfOrNull { it.timestampMs } ?: thread.postTimeMs
            }.thenByDescending { it.postTimeMs }
                .thenBy { it.key },
        )

    fun extractMessagingThread(sbn: StatusBarNotification): OsMessagingThread? {
        val pkg = sbn.packageName ?: return null
        if (!isSupportedPackage(pkg)) return null
        val notification = sbn.notification ?: return null
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        if (notification.category == Notification.CATEGORY_CALL) return null

        val extras = notification.extras ?: Bundle.EMPTY
        val style = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Failed to extract MessagingStyle for $pkg: ${err.message}")
        }.getOrNull()

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString().orEmpty().trim()
            .ifEmpty { style?.conversationTitle?.toString().orEmpty().trim() }
            .ifEmpty { title }

        val rawMessages = extractMessages(style, extras, title, sbn.postTime)
        val messages = filterAndNormalizeMessages(rawMessages)
        if (messages.isEmpty()) return null

        val shortcutId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            notification.shortcutId?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val refs = extractActionRefs(notification)
        val latestSender = messages.lastOrNull { it.sender.isNotBlank() }?.sender
            ?: title.ifEmpty { conversationTitle }

        return OsMessagingThread(
            key = sbn.key,
            packageName = pkg,
            conversationTitle = conversationTitle.ifEmpty { latestSender },
            sender = latestSender,
            shortcutId = shortcutId,
            messages = messages,
            hasInlineReply = refs.replyIntent != null && !refs.remoteInputs.isNullOrEmpty(),
            hasMarkRead = refs.markReadIntent != null,
            postTimeMs = sbn.postTime,
        )
    }

    fun refreshFrom(service: NotificationListenerService?) {
        if (service == null) {
            synchronized(stateLock) {
                threadsByKey.clear()
                actionRefs.clear()
                _threads.value = emptyList()
            }
            return
        }
        val active = runCatching { service.activeNotifications }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to read activeNotifications: ${err.message}", err)
        }.getOrNull() ?: return

        val nextThreads = LinkedHashMap<String, OsMessagingThread>()
        val nextRefs = HashMap<String, CachedActionRefs>()
        for (sbn in active) {
            val thread = extractMessagingThread(sbn) ?: continue
            val notification = sbn.notification ?: continue
            nextThreads[thread.key] = thread
            nextRefs[thread.key] = extractActionRefs(notification)
        }
        synchronized(stateLock) {
            threadsByKey.clear()
            threadsByKey.putAll(nextThreads)
            actionRefs.clear()
            actionRefs.putAll(nextRefs)
            _threads.value = sortThreads(threadsByKey.values)
        }
    }

    fun onNotificationPosted(sbn: StatusBarNotification) {
        val thread = extractMessagingThread(sbn)
        if (thread == null) {
            if (isSupportedPackage(sbn.packageName)) {
                onNotificationRemoved(sbn.key)
            }
            return
        }
        val refs = sbn.notification?.let { extractActionRefs(it) }
        synchronized(stateLock) {
            threadsByKey[thread.key] = thread
            if (refs != null) {
                actionRefs[thread.key] = refs
            } else {
                actionRefs.remove(thread.key)
            }
            _threads.value = sortThreads(threadsByKey.values)
        }
    }

    fun onNotificationRemoved(key: String) {
        if (key.isBlank()) return
        synchronized(stateLock) {
            val removedThread = threadsByKey.remove(key)
            val removedRefs = actionRefs.remove(key)
            if (removedThread != null || removedRefs != null) {
                _threads.value = sortThreads(threadsByKey.values)
            }
        }
    }

    fun sendInlineReply(context: Context, key: String, replyText: String): Boolean {
        val trimmed = replyText.trim()
        if (key.isBlank() || trimmed.isEmpty()) return false
        val refs = actionRefs[key] ?: return false
        val replyIntent = refs.replyIntent ?: return false
        val remoteInputs = refs.remoteInputs?.takeIf { it.isNotEmpty() } ?: return false
        val results = Bundle()
        for (remoteInput in remoteInputs) {
            results.putCharSequence(remoteInput.resultKey, trimmed)
        }
        val fillInIntent = Intent()
        RemoteInput.addResultsToIntent(remoteInputs, fillInIntent, results)
        return runCatching {
            replyIntent.send(context, 0, fillInIntent)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Inline reply failed for key=$key: ${err.message}", err)
        }.getOrDefault(false)
    }

    fun markAsRead(context: Context, key: String): Boolean {
        if (key.isBlank()) return false
        val markReadIntent = actionRefs[key]?.markReadIntent ?: return false
        return runCatching {
            markReadIntent.send(context, 0, null)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Mark-as-read failed for key=$key: ${err.message}", err)
        }.getOrDefault(false)
    }

    /**
     * Launches the cached notification `contentIntent` to open the conversation directly in its messenger app.
     */
    fun openContentIntent(context: Context, key: String): Boolean {
        if (key.isBlank()) return false
        val contentIntent = actionRefs[key]?.contentIntent ?: return false
        return runCatching {
            contentIntent.send(context, 0, null)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "contentIntent launch failed for key=$key: ${err.message}", err)
        }.getOrDefault(false)
    }

    fun clearForTest() {
        synchronized(stateLock) {
            threadsByKey.clear()
            actionRefs.clear()
            _threads.value = emptyList()
        }
    }

    private fun extractMessages(
        style: NotificationCompat.MessagingStyle?,
        extras: Bundle,
        fallbackTitle: String,
        postTimeMs: Long,
    ): List<OsMessagingMessage> {
        if (style != null && style.messages.isNotEmpty()) {
            return style.messages.map { msg ->
                val sender = msg.person?.name?.toString().orEmpty().ifBlank { fallbackTitle }
                OsMessagingMessage(
                    sender = sender,
                    text = msg.text?.toString().orEmpty(),
                    timestampMs = if (msg.timestamp > 0L) msg.timestamp else postTimeMs,
                )
            }
        }
        val rawBundles = getMessageBundles(extras)
        if (rawBundles.isNotEmpty()) {
            val parsed = rawBundles.mapNotNull { entry ->
                val bundle = entry as? Bundle ?: return@mapNotNull null
                val sender = extractSenderFromBundle(bundle).ifBlank { fallbackTitle }
                val text = bundle.getCharSequence("text")?.toString().orEmpty()
                val time = bundle.getLong("time", postTimeMs).let { if (it > 0L) it else postTimeMs }
                OsMessagingMessage(sender = sender, text = text, timestampMs = time)
            }
            if (parsed.isNotEmpty()) return parsed
        }
        val fallbackText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        return if (fallbackText.isNotBlank()) {
            listOf(OsMessagingMessage(sender = fallbackTitle, text = fallbackText, timestampMs = postTimeMs))
        } else {
            emptyList()
        }
    }

    @Suppress("DEPRECATION")
    private fun getMessageBundles(extras: Bundle): Array<out android.os.Parcelable> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
                ?: emptyArray()
        } else {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: emptyArray()
        }

    @Suppress("DEPRECATION")
    private fun extractSenderFromBundle(bundle: Bundle): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getParcelable("sender_person", android.app.Person::class.java)
            } else {
                bundle.getParcelable("sender_person") as? android.app.Person
            }
            val personName = person?.name?.toString().orEmpty()
            if (personName.isNotBlank()) return personName
        }
        return bundle.getCharSequence("sender")?.toString().orEmpty()
    }

    private fun extractActionRefs(notification: Notification): CachedActionRefs {
        val actions = notification.actions ?: return CachedActionRefs(notification.contentIntent, null, null, null)
        var replyAction: Notification.Action? = null
        var fallbackReplyAction: Notification.Action? = null
        var markReadAction: Notification.Action? = null
        var fallbackMarkReadAction: Notification.Action? = null

        for (action in actions) {
            if (action.actionIntent == null) continue
            val semantic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                action.semanticAction
            } else {
                Notification.Action.SEMANTIC_ACTION_NONE
            }
            val remoteInputs = action.remoteInputs
            if (!remoteInputs.isNullOrEmpty()) {
                if (semantic == Notification.Action.SEMANTIC_ACTION_REPLY) {
                    replyAction = action
                } else if (fallbackReplyAction == null || isReplyLabel(action.title?.toString())) {
                    fallbackReplyAction = action
                }
            }
            if (semantic == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) {
                markReadAction = action
            } else if (fallbackMarkReadAction == null && isMarkReadLabel(action.title?.toString())) {
                fallbackMarkReadAction = action
            }
            if (replyAction != null && markReadAction != null) {
                // Stop scanning once both exact semantic actions are found.
                break
            }
        }

        val chosenReply = replyAction ?: fallbackReplyAction
        val chosenMarkRead = markReadAction ?: fallbackMarkReadAction
        return CachedActionRefs(
            contentIntent = notification.contentIntent,
            replyIntent = chosenReply?.actionIntent,
            remoteInputs = chosenReply?.remoteInputs,
            markReadIntent = chosenMarkRead?.actionIntent,
        )
    }
}
