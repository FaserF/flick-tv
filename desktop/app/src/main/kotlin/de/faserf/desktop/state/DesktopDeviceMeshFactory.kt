// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.companion.DesktopHaSyncClient
import de.faserf.mesh.DeviceMeshSessionManager
import de.faserf.mesh.HybridDeviceMeshTransport
import de.faserf.mesh.MeshConnectCommand
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshPlatform
import kotlinx.coroutines.CoroutineScope

internal object DesktopDeviceMeshFactory {
    fun deviceIdFromName(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-")

    fun createSessionManager(
        localName: String,
        haSyncClient: DesktopHaSyncClient,
        scope: CoroutineScope,
        companionUrlLookup: (String) -> String?,
        companionTokenLookup: () -> String,
    ): DeviceMeshSessionManager {
        val localId = deviceIdFromName(localName)
        val hybrid = HybridDeviceMeshTransport(
            primaryWs = haSyncClient,
            companionUrlLookup = companionUrlLookup,
            companionTokenLookup = { _ -> companionTokenLookup() },
        )
        return DeviceMeshSessionManager(
            localDeviceId = localId,
            localDeviceName = localName,
            localPlatform = MeshPlatform.WINDOWS_DESKTOP,
            transport = hybrid,
            scope = scope,
        )
    }

    fun bindHaSync(haSyncClient: DesktopHaSyncClient, bridge: DesktopDeviceMeshBridge) {
        haSyncClient.onIncomingConnectCommand = { cmd -> bridge.executeConnectCommand(cmd) }
        haSyncClient.onIncomingHandoff = { env -> bridge.executeIncomingHandoff(env) }
        haSyncClient.onIncomingPullRequest = { requester -> bridge.buildPullEnvelope(requester) }
    }

    fun bindCompanionServer(server: DesktopCompanionServer, bridge: DesktopDeviceMeshBridge): DesktopCompanionServer =
        server.apply {
            onMeshActivity = { bridge.currentActivity()?.toJson() }
            onMeshConnectCommand = { json ->
                bridge.executeConnectCommand(MeshConnectCommand.fromJson(json)).toJson()
            }
            onMeshHandoff = { json ->
                bridge.executeIncomingHandoff(MeshHandoffEnvelope.fromJson(json)).toJson()
            }
            onMeshFileDrop = { json ->
                val env = MeshHandoffEnvelope.fromJson(json).copy(kind = MeshHandoffKind.SHARED_FILE)
                bridge.executeIncomingHandoff(env).toJson()
            }
        }

    fun closeAll(controller: DesktopAppController, companionServer: DesktopCompanionServer?) {
        controller.updateManager.applyStagedUpdateOnExitIfPending()
        controller.updateManager.close()
        controller.discordRpc.close()
        controller.smtcBridge.clear()
        controller.haSyncClient.disconnect()
        companionServer?.stop()
        controller.phoneLink.close()
        controller.nexScore.close()
        controller.relayClient.close()
        controller.downloadQueue.close()
        controller.roomAmbilight.close()
        controller.omnideskSidecar.close()
        controller.haLightClient.close()
        controller.universalHandoff.close()
        controller.clipboardSync.close()
        controller.cast.close()
        controller.mpvHost.close()
    }

    fun sendRemoteKeyOrText(
        controller: DesktopAppController,
        label: String,
        action: suspend (String, Int) -> Boolean,
    ) {
        val prefs = controller.state.value.preferences
        if (prefs.tvCompanionHost.isBlank()) {
            controller.showToast("Set TV host in Settings or TV Remote")
            return
        }
        controller.runAsync {
            if (!action(prefs.tvCompanionHost, prefs.tvCompanionPort)) {
                controller.showToast("TV unreachable at ${prefs.tvCompanionHost}:${prefs.tvCompanionPort} ($label)")
            }
        }
    }
}
