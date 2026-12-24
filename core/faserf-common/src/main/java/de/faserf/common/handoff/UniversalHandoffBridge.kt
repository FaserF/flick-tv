// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common.handoff

import de.faserf.cast.handoff.UniversalHandoffPayload

/**
 * Shared cross-module bridge allowing any feature screen under `feature/` to trigger
 * Universal Handoff, Pull-to-Here, active-context reporting, NFC Tag Writer, Together Mode,
 * per-room Proximity Auto-Switch settings, and Continuity Camera/Mic without depending on `app/`.
 */
interface UniversalHandoffBridge {
    fun requestHandoff(payload: UniversalHandoffPayload, titleOverride: String? = null)
    fun requestPull(fromDeviceId: String? = null)
    fun reportActiveContext(appId: String, title: String, stateJson: String? = null)
    fun openNfcTagWriter(targetId: String, roomName: String = "")
    fun startTogetherRoom(mediaKind: String, itemId: String, title: String, positionMs: Long = 0L)
    fun setRoomAutoSwitch(room: String, enabled: Boolean)
    fun isRoomAutoSwitchEnabled(room: String): Boolean
    fun startContinuityCamera(mode: String)
}

/**
 * Lightweight global registry bound by `app/` at host startup.
 * Avoids adding Compose runtime dependencies to `core/faserf-common`.
 */
object UniversalHandoffBridgeHost {
    @Volatile
    var instance: UniversalHandoffBridge? = null
}
