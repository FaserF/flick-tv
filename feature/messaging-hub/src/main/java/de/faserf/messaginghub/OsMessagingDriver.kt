// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.MessagingNotificationBridge
import de.faserf.hamqtt.OsMessagingThread
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingCapabilities
import de.faserf.messaginghub.core.MessagingCommandResult
import de.faserf.messaginghub.core.MessagingDeepLinkBuilder
import de.faserf.messaginghub.core.MessagingSource
import de.faserf.messaginghub.core.MessagingTransportDriver
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.messaginghub.core.TargetPlatform
import de.faserf.messaginghub.core.UnifiedInboxReducer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Contact deep-link entry discovered via `ContactsContract.Data`.
 */
data class MessengerContactEntry(
    val displayName: String,
    val app: MessengerApp,
    val mimeType: String,
    val data1: String,
)

/**
 * Android OS driver aggregating `MessagingNotificationBridge`, an encrypted 50-message
 * ring buffer, conversation shortcuts, contact WhatsApp/Telegram MIME entries, and
 * installed messaging `AppWidgetProvider`s.
 */
class OsMessagingDriver(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ringBuffer: EncryptedMessagingRingBuffer = EncryptedMessagingRingBuffer(context),
) : MessagingTransportDriver {
    override val driverId: String = "os_messaging"

    private val _shortcutThreads = MutableStateFlow<List<ConversationThread>>(emptyList())
    private val _contactsByKey = MutableStateFlow<Map<String, MessengerContactEntry>>(emptyMap())
    private val _widgetsFlow = MutableStateFlow<List<AppWidgetProviderInfo>>(emptyList())
    val widgetsFlow: StateFlow<List<AppWidgetProviderInfo>> = _widgetsFlow.asStateFlow()

    private val _threadsFlow = MutableStateFlow<List<ConversationThread>>(ringBuffer.snapshot())
    override val threadsFlow: StateFlow<List<ConversationThread>> = _threadsFlow.asStateFlow()

    private val _capabilities = MutableStateFlow(
        MessagingCapabilities(
            canReadNotifications = true,
            canInlineReply = true,
            canMarkRead = true,
            canOpenConversation = true,
            supportsShortcuts = true,
            supportsWidgets = true,
        ),
    )
    override val capabilities: StateFlow<MessagingCapabilities> = _capabilities.asStateFlow()

    init {
        scope.launch {
            MessagingNotificationBridge.threads.collectLatest { osThreads ->
                val converted = osThreads.mapNotNull(::convertOsThread)
                ringBuffer.recordAll(converted)
                rebuildMergedThreads(converted)
            }
        }
    }

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * Refreshes shortcuts, messaging widgets, and (when `READ_CONTACTS` is granted) contact MIME entries,
     * then enriches active threads with discovered contact data.
     */
    fun refreshDeviceContext() {
        refreshShortcuts()
        _widgetsFlow.value = discoverWidgets()
        if (hasContactsPermission()) {
            val contacts = queryMessengerContacts()
            _contactsByKey.value = contacts.associateBy { "${it.app.wireName}:${it.displayName.trim().lowercase()}" }
            rebuildMergedThreads(MessagingNotificationBridge.threads.value.mapNotNull(::convertOsThread))
        }
    }

    private fun rebuildMergedThreads(osConverted: List<ConversationThread>) {
        val buffered = ringBuffer.snapshot()
        val combinedOs = (osConverted + buffered).distinctBy { it.threadId }
        val merged = UnifiedInboxReducer.merge(
            osThreads = combinedOs,
            shortcutThreads = _shortcutThreads.value,
        )
        val contacts = _contactsByKey.value
        _threadsFlow.value = if (contacts.isEmpty()) merged else merged.map { thread ->
            val contact = contacts["${thread.app.wireName}:${thread.title.trim().lowercase()}"]
                ?: contacts["${thread.app.wireName}:${thread.sender.trim().lowercase()}"]
            if (contact != null && thread.phoneE164.isNullOrBlank()) {
                val digits = contact.data1.filter { it.isDigit() || it == '+' }
                thread.copy(phoneE164 = digits.ifBlank { null })
            } else thread
        }
    }

    fun refreshShortcuts() {
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return
        val collected = mutableListOf<ConversationThread>()
        for (pkg in MessengerApp.ALL_PACKAGES) {
            val app = MessengerApp.fromPackage(pkg) ?: continue
            runCatching {
                val query = LauncherApps.ShortcutQuery().apply {
                    setPackage(pkg)
                    setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED else 0),
                    )
                }
                val shortcuts = launcherApps.getShortcuts(query, Process.myUserHandle()).orEmpty()
                shortcuts.forEach { info ->
                    val label = info.shortLabel?.toString()?.trim().orEmpty()
                        .ifBlank { info.longLabel?.toString()?.trim().orEmpty() }
                    if (label.isBlank()) return@forEach
                    collected += ConversationThread(
                        threadId = "sc_${pkg}_${info.id}",
                        app = app,
                        packageName = pkg,
                        title = label,
                        sender = label,
                        shortcutId = info.id,
                        lastTimestampMs = info.lastChangedTimestamp,
                        source = MessagingSource.SHORTCUT,
                    )
                }
            }.onFailure { err ->
                FaserfLogger.d("MessagingHub", "Shortcut query unavailable for $pkg: ${err.message}")
            }
        }
        _shortcutThreads.value = collected
        rebuildMergedThreads(MessagingNotificationBridge.threads.value.mapNotNull(::convertOsThread))
    }

    fun discoverWidgets(): List<AppWidgetProviderInfo> = runCatching {
        val manager = AppWidgetManager.getInstance(context) ?: return@runCatching emptyList()
        manager.installedProviders.filter { info -> info.provider.packageName in MessengerApp.ALL_PACKAGES }
    }.getOrElse { err ->
        FaserfLogger.d("MessagingHub", "Widget discovery failed: ${err.message}")
        emptyList()
    }

    fun queryMessengerContacts(limit: Int = 50): List<MessengerContactEntry> {
        if (!hasContactsPermission()) return emptyList()
        val projection = arrayOf(
            ContactsContract.Data.DISPLAY_NAME_PRIMARY,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
        )
        val selection = "${ContactsContract.Data.MIMETYPE} IN (?, ?)"
        val args = arrayOf(MIME_WHATSAPP_PROFILE, MIME_TELEGRAM_PROFILE)
        return runCatching {
            val out = mutableListOf<MessengerContactEntry>()
            context.contentResolver.query(ContactsContract.Data.CONTENT_URI, projection, selection, args, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
                val mimeIdx = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
                val dataIdx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                while (cursor.moveToNext() && out.size < limit) {
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                    val app = appFromMimeType(mime) ?: continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val data1 = if (dataIdx >= 0) cursor.getString(dataIdx).orEmpty() else ""
                    if (name.isNotBlank() && data1.isNotBlank()) {
                        out += MessengerContactEntry(name, app, mime, data1)
                    }
                }
            }
            out
        }.getOrElse { err ->
            FaserfLogger.d("MessagingHub", "Contacts MIME query unavailable: ${err.message}")
            emptyList()
        }
    }

    override suspend fun sendReply(threadId: String, text: String): MessagingCommandResult {
        val thread = _threadsFlow.value.firstOrNull { it.threadId == threadId }
            ?: return MessagingCommandResult.fail("Thread not found", "not_found")
        val notifKey = thread.notificationKey
            ?: return MessagingCommandResult.fail("No active inline-reply notification", "no_notification")
        val ok = MessagingNotificationBridge.sendInlineReply(context, notifKey, text.trim())
        return if (ok) MessagingCommandResult.ok("Reply sent via notification action")
        else MessagingCommandResult.fail("Inline reply rejected by app notification", "reply_failed")
    }

    override suspend fun markRead(threadId: String): MessagingCommandResult {
        val thread = _threadsFlow.value.firstOrNull { it.threadId == threadId }
            ?: return MessagingCommandResult.fail("Thread not found", "not_found")
        val notifKey = thread.notificationKey
            ?: return MessagingCommandResult.fail("No active notification to mark read", "no_notification")
        val ok = MessagingNotificationBridge.markAsRead(context, notifKey)
        return if (ok) MessagingCommandResult.ok("Marked as read")
        else MessagingCommandResult.fail("Mark-as-read action unavailable", "mark_read_failed")
    }

    override suspend fun openConversation(threadId: String): MessagingCommandResult {
        val thread = _threadsFlow.value.firstOrNull { it.threadId == threadId }
            ?: return MessagingCommandResult.fail("Thread not found", "not_found")
        // 1. Prefer cached notification PendingIntent (exact conversation view).
        thread.notificationKey?.let { key ->
            if (MessagingNotificationBridge.openContentIntent(context, key)) {
                return MessagingCommandResult.ok("Opened conversation via PendingIntent")
            }
        }
        // 2. Try LauncherApps dynamic/pinned conversation shortcut.
        thread.shortcutId?.let { scId ->
            val started = runCatching {
                val la = context.getSystemService(LauncherApps::class.java) ?: return@runCatching false
                la.startShortcut(thread.packageName, scId, null, null, Process.myUserHandle())
                true
            }.onFailure { err ->
                FaserfLogger.d("MessagingHub", "startShortcut failed for $scId: ${err.message}")
            }.getOrDefault(false)
            if (started) return MessagingCommandResult.ok("Opened conversation via shortcut")
        }
        // 3. Fallback to deep links then package launcher intent.
        val links = MessagingDeepLinkBuilder.buildForThread(thread, platform = TargetPlatform.ANDROID)
        for (uri in links) {
            val started = runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                true
            }.getOrElse { err ->
                FaserfLogger.d("MessagingHub", "Deep link '$uri' failed: ${err.message}")
                false
            }
            if (started) return MessagingCommandResult.ok("Opened conversation")
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(thread.packageName)
            ?: return MessagingCommandResult.fail("App not installed: ${thread.packageName}", "not_installed")
        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            MessagingCommandResult.ok("Opened ${thread.app.displayName}")
        }.getOrElse { err ->
            FaserfLogger.w("MessagingHub", "Launch intent failed for ${thread.packageName}", err)
            MessagingCommandResult.fail(err.message ?: "Launch failed", "launch_failed")
        }
    }

    companion object {
        const val MIME_WHATSAPP_PROFILE = "vnd.android.cursor.item/vnd.com.whatsapp.profile"
        const val MIME_TELEGRAM_PROFILE = "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile"

        fun appFromMimeType(mimeType: String?): MessengerApp? = when (mimeType?.trim()) {
            MIME_WHATSAPP_PROFILE -> MessengerApp.WHATSAPP
            MIME_TELEGRAM_PROFILE -> MessengerApp.TELEGRAM
            else -> null
        }

        fun convertOsThread(os: OsMessagingThread): ConversationThread? {
            val app = MessengerApp.fromPackage(os.packageName) ?: return null
            val messages = os.messages.mapIndexed { idx, msg ->
                ChatMessage(id = "${os.key}_$idx", sender = msg.sender, text = msg.text, timestampMs = msg.timestampMs)
            }
            val title = os.conversationTitle.ifBlank { os.sender }.ifBlank { app.displayName }
            return ConversationThread(
                threadId = os.key,
                app = app,
                packageName = os.packageName,
                title = title,
                sender = os.sender.ifBlank { title },
                shortcutId = os.shortcutId,
                notificationKey = os.key,
                messages = messages,
                unreadCount = messages.size.coerceAtLeast(1),
                hasInlineReply = os.hasInlineReply,
                hasMarkRead = os.hasMarkRead,
                lastTimestampMs = maxOf(os.postTimeMs, messages.maxOfOrNull { it.timestampMs } ?: 0L),
                source = MessagingSource.OS_NOTIFICATION,
            )
        }
    }
}
