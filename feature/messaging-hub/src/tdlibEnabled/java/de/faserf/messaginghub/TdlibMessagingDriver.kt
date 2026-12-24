// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingCapabilities
import de.faserf.messaginghub.core.MessagingCommandResult
import de.faserf.messaginghub.core.MessagingDeepLinkBuilder
import de.faserf.messaginghub.core.MessagingSource
import de.faserf.messaginghub.core.MessagingTransportDriver
import de.faserf.messaginghub.core.MessengerApp
import io.github.tdlib.ktx.TdClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional standalone Telegram TDLib transport driver backed by `io.github.tdlib-android`.
 * Credentials are supplied exclusively from the plugin secrets vault at runtime.
 */
class TdlibMessagingDriver(
    private val context: Context,
    private val credentials: TdlibCredentials,
) : MessagingTransportDriver {
    override val driverId: String = "tdlib_telegram"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val chatsById = ConcurrentHashMap<Long, ConversationThread>()

    private val _threadsFlow = MutableStateFlow<List<ConversationThread>>(emptyList())
    override val threadsFlow: StateFlow<List<ConversationThread>> = _threadsFlow.asStateFlow()

    private val _capabilities = MutableStateFlow(
        MessagingCapabilities(
            canReadNotifications = true,
            canInlineReply = true,
            canMarkRead = true,
            canOpenConversation = true,
            supportsTdlib = true,
        ),
    )
    override val capabilities: StateFlow<MessagingCapabilities> = _capabilities.asStateFlow()

    @Volatile
    private var tdClient: TdClient? = null

    init {
        start()
    }

    private fun start() {
        runCatching {
            val dir = File(credentials.databaseDir).apply { mkdirs() }
            val client = TdClient(
                filesDir = dir.absolutePath,
                apiId = credentials.apiId,
                apiHash = credentials.apiHash,
                verbosityLevel = 1,
            )
            client.init()
            tdClient = client
            scope.launch {
                client.updates.collect { update -> handleUpdate(update) }
            }
            FaserfLogger.i("MessagingHub", "TDLib standalone driver initialized.")
        }.onFailure { err ->
            FaserfLogger.w("MessagingHub", "TDLib init failed; falling back to OS/relay drivers", err)
            _capabilities.value = _capabilities.value.copy(supportsTdlib = false)
        }
    }

    private fun handleUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateNewChat -> {
                val chat = update.chat
                chatsById[chat.id] = ConversationThread(
                    threadId = "tdlib_${chat.id}",
                    app = MessengerApp.TELEGRAM,
                    packageName = MessengerApp.TELEGRAM.primaryPackage,
                    title = chat.title.orEmpty(),
                    sender = chat.title.orEmpty(),
                    telegramUserId = chat.id.takeIf { it > 0L },
                    unreadCount = chat.unreadCount,
                    hasInlineReply = true,
                    hasMarkRead = true,
                    lastTimestampMs = (chat.lastMessage?.date?.toLong() ?: 0L) * 1000L,
                    source = MessagingSource.TDLIB,
                )
                publishSnapshot()
            }
            is TdApi.UpdateNewMessage -> {
                val msg = update.message
                val existing = chatsById[msg.chatId] ?: return
                val text = (msg.content as? TdApi.MessageText)?.text?.text.orEmpty()
                if (text.isBlank()) return
                val ts = msg.date.toLong() * 1000L
                val entry = ChatMessage(
                    id = "tdlib_${msg.id}",
                    sender = if (msg.isOutgoing) "You" else existing.title,
                    text = text,
                    timestampMs = ts,
                    isOutgoing = msg.isOutgoing,
                )
                val updatedMessages = (existing.messages + entry).takeLast(30)
                chatsById[msg.chatId] = existing.copy(
                    messages = updatedMessages,
                    unreadCount = if (msg.isOutgoing) existing.unreadCount else existing.unreadCount + 1,
                    lastTimestampMs = maxOf(existing.lastTimestampMs, ts),
                )
                publishSnapshot()
            }
            else -> Unit
        }
    }

    private fun publishSnapshot() {
        _threadsFlow.value = chatsById.values.sortedByDescending { it.lastTimestampMs }
    }

    override suspend fun sendReply(threadId: String, text: String): MessagingCommandResult {
        val clean = text.trim()
        val chatId = parseChatId(threadId)
            ?: return MessagingCommandResult.fail("Invalid TDLib thread id", "invalid_thread")
        if (clean.isEmpty()) return MessagingCommandResult.fail("Reply text is empty", "empty_reply")
        val client = tdClient ?: return MessagingCommandResult.fail("TDLib client not ready", "not_ready")
        return runCatching {
            val content = TdApi.InputMessageText(TdApi.FormattedText(clean, emptyArray()), null, false)
            val request = TdApi.SendMessage(chatId, 0L, null, null, null, content)
            client.send(request)
            MessagingCommandResult.ok("Sent via TDLib")
        }.getOrElse { err ->
            FaserfLogger.w("MessagingHub", "TDLib sendReply failed for $threadId", err)
            MessagingCommandResult.fail(err.message ?: "TDLib send failed", "send_failed")
        }
    }

    override suspend fun markRead(threadId: String): MessagingCommandResult {
        val chatId = parseChatId(threadId)
            ?: return MessagingCommandResult.fail("Invalid TDLib thread id", "invalid_thread")
        val existing = chatsById[chatId] ?: return MessagingCommandResult.fail("Unknown chat", "not_found")
        chatsById[chatId] = existing.copy(unreadCount = 0)
        publishSnapshot()
        return MessagingCommandResult.ok("Marked read locally")
    }

    override suspend fun openConversation(threadId: String): MessagingCommandResult {
        val chatId = parseChatId(threadId)
            ?: return MessagingCommandResult.fail("Invalid TDLib thread id", "invalid_thread")
        val uri = if (chatId > 0L) MessagingDeepLinkBuilder.telegramOpenMessage(chatId) else "tg://resolve"
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            MessagingCommandResult.ok("Opened Telegram")
        }.getOrElse { err ->
            FaserfLogger.w("MessagingHub", "Failed to open TDLib conversation $threadId", err)
            MessagingCommandResult.fail(err.message ?: "Open failed", "open_failed")
        }
    }

    fun close() {
        scope.cancel()
        tdClient = null
    }

    private fun parseChatId(threadId: String): Long? =
        threadId.removePrefix("tdlib_").toLongOrNull()
}
