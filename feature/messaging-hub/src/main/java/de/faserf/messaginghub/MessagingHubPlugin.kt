// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingCommandResult
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessagingRelayProtocol
import de.faserf.messaginghub.core.MessagingTransportDriver
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.messaginghub.core.UnifiedInboxReducer
import java.net.URLEncoder
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Runtime configuration mapped from `plugins/messaging-hub/config.yaml` options.
 */
data class MessagingHubOptions(
    val enabled: Boolean = true,
    val enableWhatsapp: Boolean = true,
    val enableTelegram: Boolean = true,
    val enableInlineReply: Boolean = true,
    val enableCrossDeviceRelay: Boolean = false,
    val tvPrivacyMode: Boolean = true,
    val blockInKidsProfile: Boolean = true,
    val enableTdlibStandalone: Boolean = false,
    val allowedRelayDevices: String = "",
    val isKidsProfileActive: Boolean = false,
    val isTvDevice: Boolean = false,
) {
    fun toPrivacyPolicy(): MessagingPrivacyPolicy {
        val packages = buildSet {
            if (enableWhatsapp) addAll(MessengerApp.WHATSAPP.packages)
            if (enableTelegram) addAll(MessengerApp.TELEGRAM.packages)
        }
        return MessagingPrivacyPolicy(
            tvPrivacyBlur = tvPrivacyMode,
            kidsProfileBlocked = blockInKidsProfile,
            allowedPackages = packages,
            allowedDeviceIds = MessagingRelayProtocol.parseDeviceAllowlist(allowedRelayDevices),
            isKidsProfileActive = isKidsProfileActive,
            isTvDevice = isTvDevice,
        )
    }

    companion object {
        fun fromMap(
            options: Map<String, Any?>,
            isKidsProfileActive: Boolean = false,
            isTvDevice: Boolean = false,
        ): MessagingHubOptions = MessagingHubOptions(
            enabled = options["enabled"] as? Boolean ?: true,
            enableWhatsapp = options["enable_whatsapp"] as? Boolean ?: true,
            enableTelegram = options["enable_telegram"] as? Boolean ?: true,
            enableInlineReply = options["enable_inline_reply"] as? Boolean ?: true,
            enableCrossDeviceRelay = options["enable_cross_device_relay"] as? Boolean ?: false,
            tvPrivacyMode = options["tv_privacy_mode"] as? Boolean ?: true,
            blockInKidsProfile = options["block_in_kids_profile"] as? Boolean ?: true,
            enableTdlibStandalone = options["enable_tdlib_standalone"] as? Boolean ?: false,
            allowedRelayDevices = (options["allowed_relay_devices"] as? String).orEmpty(),
            isKidsProfileActive = isKidsProfileActive,
            isTvDevice = isTvDevice,
        )
    }
}

/**
 * Native [LauncherPlugin] backing the official `messaging-hub` plugin.
 */
class MessagingHubPlugin(
    override val manifest: PluginManifest = defaultManifest(),
    private val optionsProvider: () -> MessagingHubOptions = { MessagingHubOptions() },
    private val osDriver: MessagingTransportDriver? = null,
    private val relayDriver: MessagingTransportDriver? = null,
    private val tdlibDriver: MessagingTransportDriver? = null,
) : LauncherPlugin {
    private val _revealedThreadIds = MutableStateFlow<Set<String>>(emptySet())
    val revealedThreadIds: StateFlow<Set<String>> = _revealedThreadIds.asStateFlow()

    fun currentThreads(): List<ConversationThread> {
        val opts = optionsProvider()
        if (!opts.enabled) return emptyList()
        val policy = opts.toPrivacyPolicy()
        return UnifiedInboxReducer.merge(
            osThreads = osDriver?.threadsFlow?.value.orEmpty(),
            relayThreads = if (opts.enableCrossDeviceRelay) relayDriver?.threadsFlow?.value.orEmpty() else emptyList(),
            tdlibThreads = if (opts.enableTdlibStandalone) tdlibDriver?.threadsFlow?.value.orEmpty() else emptyList(),
            policy = policy,
            revealedThreadIds = _revealedThreadIds.value,
        )
    }

    fun revealThread(threadId: String) {
        if (optionsProvider().toPrivacyPolicy().isAccessBlocked()) return
        _revealedThreadIds.value = _revealedThreadIds.value + threadId
        (relayDriver as? MessagingRelayDriver)?.revealThread(threadId)
    }

    fun resetRevealed() {
        _revealedThreadIds.value = emptySet()
        (relayDriver as? MessagingRelayDriver)?.hideAllRevealed()
    }

    override suspend fun checkHealth(): PluginHealthReport {
        val opts = optionsProvider()
        if (!opts.enabled) {
            return PluginHealthReport(
                slug = SLUG,
                status = PluginHealthStatus.DISABLED,
                message = "Messaging Hub is disabled.",
            )
        }
        val policy = opts.toPrivacyPolicy()
        if (policy.isAccessBlocked()) {
            return PluginHealthReport(
                slug = SLUG,
                status = PluginHealthStatus.HEALTHY,
                message = "Blocked while Kids profile is active.",
                details = mapOf("kids_blocked" to "true"),
            )
        }
        val activeDrivers = buildList {
            if (osDriver != null) add("os")
            if (opts.enableCrossDeviceRelay && relayDriver != null) add("relay")
            if (opts.enableTdlibStandalone && tdlibDriver != null) add("tdlib")
        }
        val status = if (activeDrivers.isNotEmpty()) PluginHealthStatus.HEALTHY else PluginHealthStatus.DEGRADED
        return PluginHealthReport(
            slug = SLUG,
            status = status,
            message = "Active drivers: ${activeDrivers.joinToString(", ").ifEmpty { "none" }}",
            details = mapOf(
                "drivers" to activeDrivers.joinToString(","),
                "tdlib_compiled" to (tdlibDriver != null).toString(),
                "thread_count" to currentThreads().size.toString(),
            ),
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val threads = currentThreads()
        if (threads.isEmpty()) return emptyList()
        val items = threads.take(12).map { thread ->
            val preview = if (thread.redacted) MessagingPrivacyPolicy.REDACTED_PREVIEW else thread.previewText
            val deepLink = "faserf-app://messaging-hub?thread=${URLEncoder.encode(thread.threadId, "UTF-8")}"
            PluginShelfItem(
                id = thread.threadId,
                title = thread.title,
                subtitle = preview.ifBlank { thread.app.displayName },
                deepLink = deepLink,
                badge = if (thread.unreadCount > 0) "${thread.app.displayName} (${thread.unreadCount})" else thread.app.displayName,
                metadata = mapOf(
                    "app" to thread.app.wireName,
                    "redacted" to thread.redacted.toString(),
                    "has_inline_reply" to thread.hasInlineReply.toString(),
                ),
            )
        }
        return listOf(PluginShelf(id = "messaging_inbox", title = "Messages", items = items, layout = "row"))
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val term = query.trim().lowercase()
        if (term.isEmpty()) return emptyList()
        return currentThreads().mapNotNull { thread ->
            val searchable = buildString {
                append(thread.title.lowercase()).append(' ')
                if (!thread.redacted) {
                    append(thread.sender.lowercase()).append(' ')
                    append(thread.previewText.lowercase())
                }
            }
            if (!searchable.contains(term)) return@mapNotNull null
            PluginSearchHit(
                id = thread.threadId,
                pluginSlug = SLUG,
                title = thread.title,
                subtitle = if (thread.redacted) MessagingPrivacyPolicy.REDACTED_PREVIEW else thread.previewText,
                deepLink = "faserf-app://messaging-hub?thread=${URLEncoder.encode(thread.threadId, "UTF-8")}",
                kind = "conversation",
                score = if (thread.title.lowercase().startsWith(term)) 0.95 else 0.7,
            )
        }
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        val opts = optionsProvider()
        if (!opts.enabled) return PluginActionResult(false, "Messaging Hub is disabled.")
        if (opts.toPrivacyPolicy().isAccessBlocked()) {
            return PluginActionResult(false, "Messaging is blocked in Kids profile.")
        }
        val threadId = (params["thread_id"] as? String)?.trim().orEmpty()
        return when (actionId) {
            ACTION_REPLY -> {
                if (!opts.enableInlineReply) return PluginActionResult(false, "Inline reply is disabled.")
                val text = (params["text"] as? String)?.trim().orEmpty()
                if (threadId.isEmpty() || text.isEmpty()) {
                    return PluginActionResult(false, "Missing thread_id or text.")
                }
                val res = dispatchToDrivers(threadId) { it.sendReply(threadId, text) }
                PluginActionResult(res.success, res.message)
            }
            ACTION_MARK_READ -> {
                if (threadId.isEmpty()) return PluginActionResult(false, "Missing thread_id.")
                val res = dispatchToDrivers(threadId) { it.markRead(threadId) }
                PluginActionResult(res.success, res.message)
            }
            ACTION_OPEN -> {
                if (threadId.isEmpty()) return PluginActionResult(false, "Missing thread_id.")
                val res = dispatchToDrivers(threadId) { it.openConversation(threadId) }
                PluginActionResult(res.success, res.message)
            }
            ACTION_REVEAL -> {
                if (threadId.isEmpty()) return PluginActionResult(false, "Missing thread_id.")
                revealThread(threadId)
                PluginActionResult(true, "Conversation revealed.")
            }
            else -> PluginActionResult(false, "Unknown action '$actionId'.")
        }
    }

    private suspend fun dispatchToDrivers(
        threadId: String,
        action: suspend (MessagingTransportDriver) -> MessagingCommandResult,
    ): MessagingCommandResult {
        val candidates = listOfNotNull(osDriver, tdlibDriver, relayDriver)
        val matched = candidates.firstOrNull { driver ->
            driver.threadsFlow.value.any { it.threadId == threadId }
        }
        return if (matched != null) action(matched) else MessagingCommandResult.fail("Thread not found", "not_found")
    }

    companion object {
        const val SLUG = "messaging-hub"
        const val ACTION_REPLY = "reply"
        const val ACTION_MARK_READ = "mark_read"
        const val ACTION_OPEN = "open"
        const val ACTION_REVEAL = "reveal"

        fun defaultManifest(): PluginManifest = PluginManifest(
            slug = SLUG,
            name = "Messaging Hub",
            version = "1.0.0",
            schemaVersion = "1.0",
            author = "FaserF",
            description = "Unified WhatsApp and Telegram inbox across Phone, TV, and Desktop.",
            builtin = true,
            removable = false,
            engine = "native:messaging-hub",
            capabilities = listOf(
                PluginCapability.HOME_SHELVES,
                PluginCapability.SEARCH_PROVIDER,
                PluginCapability.AUTOMATION_ACTIONS,
                PluginCapability.SETTINGS_PANEL,
            ),
            permissions = listOf(
                PluginPermission.NOTIFICATIONS,
                PluginPermission.NETWORK,
                PluginPermission.SECRETS,
                PluginPermission.BACKGROUND_SYNC,
                PluginPermission.UI_OVERLAY,
            ),
            options = mapOf(
                "enabled" to true,
                "enable_whatsapp" to true,
                "enable_telegram" to true,
                "enable_inline_reply" to true,
                "enable_cross_device_relay" to false,
                "tv_privacy_mode" to true,
                "block_in_kids_profile" to true,
                "enable_tdlib_standalone" to false,
                "allowed_relay_devices" to "",
            ),
            schema = mapOf(
                "enabled" to PluginOptionSpec("enabled", PluginOptionType.BOOL),
                "enable_whatsapp" to PluginOptionSpec("enable_whatsapp", PluginOptionType.BOOL),
                "enable_telegram" to PluginOptionSpec("enable_telegram", PluginOptionType.BOOL),
                "enable_inline_reply" to PluginOptionSpec("enable_inline_reply", PluginOptionType.BOOL),
                "enable_cross_device_relay" to PluginOptionSpec("enable_cross_device_relay", PluginOptionType.BOOL),
                "tv_privacy_mode" to PluginOptionSpec("tv_privacy_mode", PluginOptionType.BOOL),
                "block_in_kids_profile" to PluginOptionSpec("block_in_kids_profile", PluginOptionType.BOOL),
                "enable_tdlib_standalone" to PluginOptionSpec("enable_tdlib_standalone", PluginOptionType.BOOL),
                "allowed_relay_devices" to PluginOptionSpec("allowed_relay_devices", PluginOptionType.STR, required = false),
            ),
            secrets = listOf("telegram_api_id", "telegram_api_hash"),
        )
    }
}
