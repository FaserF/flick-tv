// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import app.flick.tv.cast.AndroidDeviceMeshBridge
import app.flick.tv.cast.ClipboardEntry
import app.flick.tv.cast.UniversalHandoffCoordinator
import app.flick.tv.settings.AndroidRemoteSettingsProvider
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.hamqtt.HaRemoteSettingsWsClient
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mesh.MeshPlatform

internal object EcosystemDeviceMeshFactory {
    fun createMeshWsClient(
        context: Context,
        configStore: EcosystemConfigStore,
        tuningStore: TuningConfigStore? = null,
    ): HaRemoteSettingsWsClient {
        val appCtx = context.applicationContext
        val isTv = DeviceModeHelper.isTvHardware(appCtx)
        val remoteProvider = AndroidRemoteSettingsProvider(appCtx, configStore, tuningStore, isTv = isTv)
        return HaRemoteSettingsWsClient(
            localSchemaProvider = { remoteProvider.buildSchema() },
            localMutator = { req -> remoteProvider.applyMutation(req) },
        )
    }

    fun createDeviceMeshBridge(
        context: Context,
        configStore: EcosystemConfigStore,
        playbackController: FaserfPlaybackController,
        meshWsClient: HaRemoteSettingsWsClient,
        universalHandoff: UniversalHandoffCoordinator,
    ): AndroidDeviceMeshBridge = AndroidDeviceMeshBridge(
        context = context.applicationContext,
        configStore = configStore,
        playbackController = playbackController,
        wsTransport = meshWsClient,
        platform = if (DeviceModeHelper.isTvHardware(context)) MeshPlatform.ANDROID_TV else MeshPlatform.ANDROID_PHONE,
        onClipboardReceived = { text ->
            runCatching {
                universalHandoff.clipboardService.ingestRemoteEntry(
                    ClipboardEntry(
                        entryId = "mesh-${System.currentTimeMillis()}",
                        text = text,
                        kind = if (text.startsWith("http://") || text.startsWith("https://")) "url" else "text",
                        sourceDevice = "fleet",
                        timestampMs = System.currentTimeMillis(),
                    ),
                )
            }
        },
    )

    fun bindAndStart(
        context: Context,
        configStore: EcosystemConfigStore,
        meshWsClient: HaRemoteSettingsWsClient,
        deviceMeshBridge: AndroidDeviceMeshBridge,
    ) {
        meshWsClient.onIncomingConnectCommand = { cmd -> deviceMeshBridge.executeConnectCommand(cmd) }
        meshWsClient.onIncomingHandoff = { env -> deviceMeshBridge.executeIncomingHandoff(env) }
        meshWsClient.onIncomingPullRequest = { reqId -> deviceMeshBridge.buildCurrentPullEnvelope(reqId) }
        val cfgMesh = configStore.current
        val haPrefs = context.getSharedPreferences("ha_mqtt_bridge", Context.MODE_PRIVATE)
        val meshDevId = haPrefs.getString("ha_device_id", null).orEmpty().ifBlank { cfgMesh.deviceId }
        val meshDevSecret = haPrefs.getString("ha_device_secret", null).orEmpty()
        if (cfgMesh.haUrl.isNotBlank() && cfgMesh.haToken.isNotBlank() && meshDevId.isNotBlank() && meshDevSecret.isNotBlank()) {
            meshWsClient.connect(cfgMesh.haUrl, cfgMesh.haToken, meshDevId, meshDevSecret)
        }
        deviceMeshBridge.startObservingPlayback()
    }

    fun handleIncomingIntent(
        context: Context,
        intent: android.content.Intent?,
        host: FaserfEcosystemHost,
        openOverlay: (EcosystemOverlay, Boolean) -> Unit,
        openSurfaceById: (String, Boolean) -> Boolean,
        setLaunchedStandalone: (Boolean) -> Unit,
        handleAuthCallback: (android.net.Uri?) -> Unit,
    ): Boolean {
        if (intent == null) return false
        if (EcosystemGlueHelpers.handleNfcHandoffIfPresent(intent, host)) return true
        val data = intent.data
        val scheme = data?.scheme?.lowercase().orEmpty()
        if (scheme in setOf("faserf-app", "http", "https", "smarthome-launcher", "homeassistant") &&
            EcosystemDeepLinkRouter.dispatch(context, data!!, host, standalone = true)
        ) return true
        if (data?.scheme.equals("mediahub", ignoreCase = true) && data?.host.equals("recognize", ignoreCase = true)) {
            openOverlay(EcosystemOverlay.Music, true); return true
        }
        if (PassDeepLinkHandler.isPassUri(data)) {
            PassDeepLinkHandler.handle(data!!, host.configStore, host.ioScope); return true
        }
        val extraSurface = intent.getStringExtra(AliasIconManager.EXTRA_START_SURFACE)
        if (!extraSurface.isNullOrBlank()) return openSurfaceById(extraSurface, true)
        val componentSurface = intent.component?.let { cmp ->
            runCatching {
                context.packageManager.getActivityInfo(cmp, android.content.pm.PackageManager.GET_META_DATA)
                    .metaData?.getString(AliasIconManager.EXTRA_START_SURFACE)
            }.onFailure { de.faserf.common.FaserfLogger.w("EcosystemHost", "Unable to read activity metadata for ${cmp.className}", it) }.getOrNull()
        }
        if (!componentSurface.isNullOrBlank()) return openSurfaceById(componentSurface, true)
        setLaunchedStandalone(false)
        handleAuthCallback(data)
        return false
    }
}
