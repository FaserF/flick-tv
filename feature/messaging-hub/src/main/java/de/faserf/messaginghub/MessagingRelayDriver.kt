// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.PluginRelayRouter
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MarkReadCommand
import de.faserf.messaginghub.core.MessagingCapabilities
import de.faserf.messaginghub.core.MessagingCommandResult
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessagingRelayProtocol
import de.faserf.messaginghub.core.MessagingTransportDriver
import de.faserf.messaginghub.core.ReplyAck
import de.faserf.messaginghub.core.ReplyCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Cross-device MQTT relay driver using `PluginRelayRouter` namespace `"messaging"`.
 * Enforces [MessagingPrivacyPolicy] (TV Privacy Blur, Kids-profile blocking, device & app allowlists).
 */
class MessagingRelayDriver(
    private val localDeviceId: String,
    private val policyProvider: () -> MessagingPrivacyPolicy,
    private val localCommandDelegate: MessagingTransportDriver? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ackTimeoutMs: Long = 8_000L,
) : MessagingTransportDriver {
    override val driverId: String = "relay_messaging"

    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<ReplyAck>>()
    private val _rawThreads = MutableStateFlow<List<ConversationThread>>(emptyList())
    private val _revealedThreadIds = MutableStateFlow<Set<String>>(emptySet())
    private val _threadsFlow = MutableStateFlow<List<ConversationThread>>(emptyList())
    override val threadsFlow: StateFlow<List<ConversationThread>> = _threadsFlow.asStateFlow()

    private val _capabilities = MutableStateFlow(
        MessagingCapabilities(
            canReadNotifications = true,
            canInlineReply = true,
            canMarkRead = true,
            canOpenConversation = false,
            supportsRelay = true,
        ),
    )
    override val capabilities: StateFlow<MessagingCapabilities> = _capabilities.asStateFlow()

    @Volatile
    private var started: Boolean = false

    fun start() {
        if (started) return
        started = true
        PluginRelayRouter.registerHandler(MessagingRelayProtocol.RELAY_NAMESPACE) { topic, payload ->
            handleIncoming(topic, payload)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        PluginRelayRouter.unregisterHandler(MessagingRelayProtocol.RELAY_NAMESPACE)
        pendingAcks.values.forEach { it.cancel() }
        pendingAcks.clear()
    }

    /**
     * Unlocks TV privacy blur for a specific thread after explicit D-Pad focus + confirmation.
     */
    fun revealThread(threadId: String) {
        val policy = policyProvider()
        if (policy.isAccessBlocked()) return
        _revealedThreadIds.value = _revealedThreadIds.value + threadId
        recomputeVisibleThreads()
    }

    fun hideAllRevealed() {
        _revealedThreadIds.value = emptySet()
        recomputeVisibleThreads()
    }

    /**
     * Publishes the Phone's current thread snapshot to paired TV/Desktop receivers.
     */
    fun publishInboxSync(threads: List<ConversationThread>): Boolean {
        val policy = policyProvider()
        if (policy.isAccessBlocked()) {
            FaserfLogger.d("MessagingHub", "Skipping relay publish while Kids profile is active.")
            return false
        }
        val payload = MessagingRelayProtocol.encodeInboxSync(
            threads = threads,
            sourceDeviceId = localDeviceId,
            policy = policy,
        )
        return PluginRelayRouter.publish(
            namespace = MessagingRelayProtocol.RELAY_NAMESPACE,
            subtopic = MessagingRelayProtocol.SUBTOPIC_INBOX_SYNC,
            payload = payload,
        )
    }

    internal fun handleIncoming(topic: String, payload: String) {
        val subtopic = topic.substringAfterLast('/').trim().lowercase()
        val policy = policyProvider()
        when (subtopic) {
            MessagingRelayProtocol.SUBTOPIC_INBOX_SYNC -> {
                // Enforce device, package, and Kids-profile gates at decode time while deferring
                // TV privacy redaction to recomputeVisibleThreads() so explicit revealThread() works.
                val decodePolicy = policy.copy(tvPrivacyBlur = false)
                val decoded = MessagingRelayProtocol.decodeInboxSync(payload, decodePolicy)
                if (decoded == null) {
                    FaserfLogger.d("MessagingHub", "Rejected inbox_sync packet by policy or malformed JSON.")
                    return
                }
                if (decoded.blockedByPolicy) {
                    _rawThreads.value = emptyList()
                    _threadsFlow.value = emptyList()
                    return
                }
                _rawThreads.value = decoded.threads
                recomputeVisibleThreads()
            }

            MessagingRelayProtocol.SUBTOPIC_REPLY_CMD -> {
                val cmd = MessagingRelayProtocol.decodeReplyCommand(payload, policy)
                if (cmd == null) {
                    FaserfLogger.d("MessagingHub", "Rejected reply_cmd packet by policy.")
                    return
                }
                val delegate = localCommandDelegate ?: return
                scope.launch {
                    val res = delegate.sendReply(cmd.threadId, cmd.replyText)
                    publishAck(cmd.commandId, cmd.threadId, res)
                }
            }

            MessagingRelayProtocol.SUBTOPIC_MARK_READ_CMD -> {
                val cmd = MessagingRelayProtocol.decodeMarkReadCommand(payload, policy)
                if (cmd == null) {
                    FaserfLogger.d("MessagingHub", "Rejected mark_read_cmd packet by policy.")
                    return
                }
                val delegate = localCommandDelegate ?: return
                scope.launch {
                    val res = delegate.markRead(cmd.threadId)
                    publishAck(cmd.commandId, cmd.threadId, res)
                }
            }

            MessagingRelayProtocol.SUBTOPIC_REPLY_ACK -> {
                val ack = MessagingRelayProtocol.decodeReplyAck(payload) ?: return
                pendingAcks.remove(ack.commandId)?.complete(ack)
            }

            else -> FaserfLogger.d("MessagingHub", "Ignored unknown messaging relay subtopic: $subtopic")
        }
    }

    override suspend fun sendReply(threadId: String, text: String): MessagingCommandResult {
        val policy = policyProvider()
        if (policy.isAccessBlocked()) {
            return MessagingCommandResult.fail("Messaging is blocked in Kids profile", "kids_blocked")
        }
        val thread = _rawThreads.value.firstOrNull { it.threadId == threadId }
            ?: return MessagingCommandResult.fail("Relayed thread not found", "not_found")
        if (!policy.isPackageAllowed(thread.packageName)) {
            return MessagingCommandResult.fail("App disabled by policy", "app_blocked")
        }
        val commandId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<ReplyAck>()
        pendingAcks[commandId] = deferred
        val cmd = ReplyCommand(
            commandId = commandId,
            sourceDeviceId = localDeviceId,
            threadId = threadId,
            app = thread.app,
            replyText = text.trim(),
            timestampMs = System.currentTimeMillis(),
        )
        val published = PluginRelayRouter.publish(
            namespace = MessagingRelayProtocol.RELAY_NAMESPACE,
            subtopic = MessagingRelayProtocol.SUBTOPIC_REPLY_CMD,
            payload = MessagingRelayProtocol.encodeReplyCommand(cmd),
        )
        if (!published) {
            pendingAcks.remove(commandId)
            return MessagingCommandResult.fail("Relay publisher unavailable", "relay_unavailable")
        }
        return awaitAck(commandId, deferred)
    }

    override suspend fun markRead(threadId: String): MessagingCommandResult {
        val policy = policyProvider()
        if (policy.isAccessBlocked()) {
            return MessagingCommandResult.fail("Messaging is blocked in Kids profile", "kids_blocked")
        }
        val thread = _rawThreads.value.firstOrNull { it.threadId == threadId }
            ?: return MessagingCommandResult.fail("Relayed thread not found", "not_found")
        val commandId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<ReplyAck>()
        pendingAcks[commandId] = deferred
        val cmd = MarkReadCommand(
            commandId = commandId,
            sourceDeviceId = localDeviceId,
            threadId = threadId,
            app = thread.app,
            timestampMs = System.currentTimeMillis(),
        )
        val published = PluginRelayRouter.publish(
            namespace = MessagingRelayProtocol.RELAY_NAMESPACE,
            subtopic = MessagingRelayProtocol.SUBTOPIC_MARK_READ_CMD,
            payload = MessagingRelayProtocol.encodeMarkReadCommand(cmd),
        )
        if (!published) {
            pendingAcks.remove(commandId)
            return MessagingCommandResult.fail("Relay publisher unavailable", "relay_unavailable")
        }
        return awaitAck(commandId, deferred)
    }

    override suspend fun openConversation(threadId: String): MessagingCommandResult =
        MessagingCommandResult.fail("Opening relayed conversations is supported on the paired phone", "unsupported")

    private suspend fun awaitAck(
        commandId: String,
        deferred: CompletableDeferred<ReplyAck>,
    ): MessagingCommandResult {
        val ack = withTimeoutOrNull(ackTimeoutMs) { deferred.await() }
        pendingAcks.remove(commandId)
        return if (ack != null) {
            if (ack.success) MessagingCommandResult.ok(ack.message)
            else MessagingCommandResult.fail(ack.message, ack.errorCode)
        } else {
            MessagingCommandResult.fail("Timed out waiting for phone acknowledgement", "timeout")
        }
    }

    private fun publishAck(commandId: String, threadId: String, result: MessagingCommandResult) {
        val ack = ReplyAck(
            commandId = commandId,
            threadId = threadId,
            success = result.success,
            message = result.message,
            errorCode = result.errorCode,
            timestampMs = System.currentTimeMillis(),
        )
        PluginRelayRouter.publish(
            namespace = MessagingRelayProtocol.RELAY_NAMESPACE,
            subtopic = MessagingRelayProtocol.SUBTOPIC_REPLY_ACK,
            payload = MessagingRelayProtocol.encodeReplyAck(ack),
        )
    }

    private fun recomputeVisibleThreads() {
        val policy = policyProvider()
        _threadsFlow.value = policy.applyTo(_rawThreads.value, _revealedThreadIds.value)
    }
}
