package de.faserf.hermesjarvis

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import org.json.JSONObject

/**
 * Universal Handoff, live Voice Call handoff, and Continuity Camera triggers for Hermes surfaces.
 */
object HermesHandoffHelper {
    fun handoffConversation(
        threadId: String,
        draft: String = "",
        contextJson: String = "{}",
        title: String = "Hermes AI",
    ): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        val stateJson = JSONObject()
            .put("threadId", threadId)
            .put("draft", draft)
            .put("context", runCatching { JSONObject(contextJson) }.getOrElse { JSONObject().put("raw", contextJson) })
            .toString()
        bridge.requestHandoff(
            UniversalHandoffPayload(
                kind = HandoffContentKind.VIRTUAL_APP,
                title = title,
                virtualAppId = "hermes",
                virtualAppRoute = "faserf-app://hermes",
                virtualAppStateJson = stateJson,
            ),
            title,
        )
        return true
    }

    fun handoffVoiceCall(threadId: String, title: String = "Hermes Voice"): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        bridge.requestHandoff(
            UniversalHandoffPayload(
                kind = HandoffContentKind.VOICE_CALL,
                title = title,
                itemId = threadId.ifBlank { "hermes-voice" },
                isPlaying = true,
                virtualAppId = "hermes",
                virtualAppStateJson = JSONObject().put("mode", "voice").put("threadId", threadId).toString(),
            ),
            title,
        )
        return true
    }

    fun triggerContinuityCamera(mode: String = "camera"): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        bridge.startContinuityCamera(mode)
        return true
    }
}
