// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe router dispatching cross-device MQTT synergy topics for
 * modular feature plugins (`messaging`, `googlehome`, `appstore`, etc.).
 */
object PluginRelayRouter {
    private const val TAG = "PluginRelayRouter"
    const val NAMESPACE_PLUGINS = "plugins"
    const val SUBTOPIC_SYNC_CHANGED = "sync_changed"

    private val handlers = ConcurrentHashMap<String, (topic: String, payload: String) -> Unit>()

    @Volatile
    private var publisher: ((namespace: String, subtopic: String, payload: String) -> Unit)? = null

    fun registerHandler(
        namespace: String,
        handler: (topic: String, payload: String) -> Unit,
    ) {
        val ns = normalizeNamespace(namespace)
        if (ns.isEmpty()) return
        handlers[ns] = handler
    }

    fun unregisterHandler(namespace: String) {
        val ns = normalizeNamespace(namespace)
        if (ns.isEmpty()) return
        handlers.remove(ns)
    }

    fun dispatch(topic: String, payload: String): Boolean {
        val cleanTopic = topic.trim()
        if (cleanTopic.isEmpty()) return false
        val matched = handlers.entries.firstOrNull { (ns, _) ->
            matchesNamespace(cleanTopic, ns)
        } ?: return false
        return runCatching {
            matched.value(cleanTopic, payload)
            true
        }.onFailure { err ->
            FaserfLogger.w(
                TAG,
                "Relay handler failed for namespace=${matched.key} topic=$cleanTopic: ${err.message}",
                err,
            )
        }.getOrDefault(false)
    }

    fun setPublisher(
        publisher: ((namespace: String, subtopic: String, payload: String) -> Unit)?,
    ) {
        this.publisher = publisher
    }

    fun publish(namespace: String, subtopic: String, payload: String): Boolean {
        val pub = publisher ?: return false
        val ns = normalizeNamespace(namespace)
        val sub = subtopic.trim().trim('/')
        if (ns.isEmpty() || sub.isEmpty()) return false
        return runCatching {
            pub(ns, sub, payload)
            true
        }.onFailure { err ->
            FaserfLogger.w(
                TAG,
                "Relay publish failed for namespace=$ns subtopic=$sub: ${err.message}",
                err,
            )
        }.getOrDefault(false)
    }

    fun clearForTest() {
        handlers.clear()
        publisher = null
    }

    /**
     * Publishes a fleet notification that plugin sync state changed (`plugins/sync_changed`).
     */
    fun notifyPluginsSyncChanged(deviceId: String = "", reason: String = "update"): Boolean {
        val payload = """{"device_id":"${deviceId.replace("\"", "")}","reason":"${reason.replace("\"", "")}","ts":${System.currentTimeMillis()}}"""
        return publish(NAMESPACE_PLUGINS, SUBTOPIC_SYNC_CHANGED, payload)
    }

    fun registerPluginsSyncChangedListener(listener: (payload: String) -> Unit) {
        registerHandler("$NAMESPACE_PLUGINS/$SUBTOPIC_SYNC_CHANGED") { _, payload ->
            listener(payload)
        }
    }

    fun unregisterPluginsSyncChangedListener() {
        unregisterHandler("$NAMESPACE_PLUGINS/$SUBTOPIC_SYNC_CHANGED")
    }

    private fun normalizeNamespace(namespace: String): String =
        namespace.trim().trim('/').lowercase()

    private fun matchesNamespace(topic: String, namespace: String): Boolean {
        val clean = topic.lowercase()
        return clean.contains("/synergy/$namespace/") ||
            clean.endsWith("/synergy/$namespace") ||
            clean.startsWith("synergy/$namespace/") ||
            clean == "synergy/$namespace" ||
            clean.startsWith("$namespace/") ||
            clean == namespace
    }
}
