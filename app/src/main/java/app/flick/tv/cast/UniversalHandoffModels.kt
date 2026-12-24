// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.UniversalHandoffPayload

data class UniversalHandoffRequest(
    val payload: UniversalHandoffPayload,
    val titleOverride: String? = null,
)

data class UniversalHandoffOutcome(
    val ok: Boolean,
    val message: String,
    val target: HandoffTarget,
    val ackedByReceiver: Boolean = false,
)

data class ActiveRemoteSession(
    val targetId: String,
    val targetName: String,
    val protocol: HandoffProtocol,
    val kind: HandoffContentKind,
    val title: String,
    val subtitle: String = "",
    val isPlaying: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.7f,
    val groupId: String? = null,
    val canPull: Boolean = true,
    val payload: UniversalHandoffPayload? = null,
)

data class VirtualAppSyncBanner(
    val appId: String,
    val title: String,
    val route: String? = null,
    val stateJson: String? = null,
    val sourceDeviceName: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ProximitySuggestion(
    val id: String,
    val room: String,
    val targetId: String,
    val targetName: String,
    val reason: String,
    val autoSwitchEnabled: Boolean = false,
    val confidence: Float = 0.8f,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class PendingWanApproval(
    val handoffId: String,
    val sourceDeviceName: String,
    val title: String,
    val kind: String,
    val trustZone: String = "remote_wan",
    val remoteAddress: String = "",
    val expiresAtMs: Long = System.currentTimeMillis() + 60_000L,
)

data class ClipboardEntry(
    val entryId: String,
    val text: String,
    val kind: String = "text",
    val sourceDevice: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val fileUrl: String? = null,
    val fileName: String? = null,
)

data class ContinuityEntry(
    val deviceId: String,
    val deviceName: String,
    val appId: String,
    val title: String,
    val stateJson: String? = null,
    val roomName: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class HandoffPairingPrompt(
    val targetId: String,
    val targetName: String,
    val protocol: HandoffProtocol,
    val message: String = "",
    val challengeType: String = "pin",
)

data class NfcWriterTarget(
    val targetId: String,
    val roomName: String = "",
    val mode: String = "toggle",
)
