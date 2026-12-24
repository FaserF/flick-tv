// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Clean abstraction for optional Google Play Services `HomeClient` bindings.
 */
interface GoogleHomeSdkAdapter {
    val isAvailable: Boolean
    suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot>
    suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult
    suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation>
}

/**
 * Phone/Tablet Google Home driver combining:
 * - Optional GMS `HomeClient` adapter (`sdkAdapter`)
 * - Google Home AppWidget / app launcher shortcut
 * - Matter device commissioning intent helper
 */
class AndroidGoogleHomeSdkDriver(
    private val context: Context?,
    private val oauthClientId: String = "",
    private val sdkAdapter: GoogleHomeSdkAdapter? = null,
    private val onStateChanged: (GoogleHomeSnapshot) -> Unit = {},
) : GoogleHomeDriver {
    private val _structures = MutableStateFlow<List<GoogleHomeStructure>>(emptyList())
    private val _automations = MutableStateFlow<List<GoogleHomeAutomation>>(emptyList())
    private val _events = MutableStateFlow<List<CameraEventEntry>>(emptyList())
    private val _capabilities = MutableStateFlow(
        GoogleHomeCapabilities(
            nativeSdkAvailable = sdkAdapter?.isAvailable == true,
            matterCommissioningSupported = context != null,
            driverKind = if (sdkAdapter?.isAvailable == true) "gms_home_sdk" else "intent_bridge",
        ),
    )

    override val structuresFlow: StateFlow<List<GoogleHomeStructure>> = _structures.asStateFlow()
    override val automationsFlow: StateFlow<List<GoogleHomeAutomation>> = _automations.asStateFlow()
    override val cameraEventsFlow: StateFlow<List<CameraEventEntry>> = _events.asStateFlow()
    override val capabilities: StateFlow<GoogleHomeCapabilities> = _capabilities.asStateFlow()

    suspend fun refresh(): Result<GoogleHomeSnapshot> {
        val adapter = sdkAdapter ?: return Result.success(currentSnapshot())
        return adapter.fetchSnapshot().onSuccess { applySnapshot(it) }.onFailure { err ->
            FaserfLogger.w("GoogleHomeSdk", "Failed to refresh Home SDK snapshot", err)
        }
    }

    fun applySnapshot(snapshot: GoogleHomeSnapshot) {
        _structures.value = snapshot.structures
        _automations.value = snapshot.automations
        _events.value = snapshot.cameraEvents
        onStateChanged(snapshot)
    }

    override suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        val adapterResult = sdkAdapter?.takeIf { it.isAvailable }?.dispatchCommand(command)
        val updated = applyCommandLocally(command)
        if (adapterResult != null) return adapterResult
        return if (updated) {
            GoogleHomeCommandResult(true, "Applied locally", command.deviceId, command.requestId)
        } else {
            GoogleHomeCommandResult(false, "Device not found: ${command.deviceId}", command.deviceId, command.requestId)
        }
    }

    override suspend fun triggerAutomation(automationId: String): GoogleHomeCommandResult {
        val automation = _automations.value.firstOrNull { it.id == automationId }
            ?: return GoogleHomeCommandResult(false, "Automation not found: $automationId")
        automation.actions.forEach { action ->
            executeCommand(
                GoogleHomeCommand(
                    deviceId = action.targetId,
                    traitName = action.traitName,
                    command = action.command,
                    params = action.params,
                ),
            )
        }
        _automations.value = _automations.value.map {
            if (it.id == automationId) it.copy(lastRunMs = System.currentTimeMillis()) else it
        }
        onStateChanged(currentSnapshot())
        return GoogleHomeCommandResult(true, "Triggered ${automation.name}")
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        if (!draft.isValid) {
            return Result.failure(IllegalArgumentException("Automation draft requires a name and at least one action"))
        }
        val created = sdkAdapter?.takeIf { it.isAvailable }?.createAutomation(draft)?.getOrElse { err ->
            FaserfLogger.w("GoogleHomeSdk", "HomeClient automation creation failed; saving locally", err)
            null
        } ?: GoogleHomeAutomation(
            id = "auto-${UUID.randomUUID().toString().take(8)}",
            name = draft.name,
            structureId = _structures.value.firstOrNull()?.id ?: "default",
            enabled = true,
            trigger = draft.trigger,
            actions = draft.actions,
        )
        _automations.value = _automations.value + created
        onStateChanged(currentSnapshot())
        return Result.success(created)
    }

    override suspend fun startCommissioning(setupPayload: String?): GoogleHomeCommandResult {
        val ctx = context ?: return GoogleHomeCommandResult(false, "No Android context available")
        val intent = buildMatterCommissioningIntent(setupPayload)
        return runCatching {
            ctx.startActivity(intent)
            GoogleHomeCommandResult(true, "Launched Matter commissioning")
        }.getOrElse { err ->
            FaserfLogger.w("GoogleHomeSdk", "Matter commissioning intent failed; falling back to Google Home app", err)
            if (launchGoogleHomeApp(ctx)) {
                GoogleHomeCommandResult(true, "Opened Google Home app")
            } else {
                GoogleHomeCommandResult(false, "Google Home / Play Services Matter unavailable")
            }
        }
    }

    fun currentSnapshot(): GoogleHomeSnapshot = GoogleHomeSnapshot(
        structures = _structures.value,
        automations = _automations.value,
        cameraEvents = _events.value,
        updatedAtMs = System.currentTimeMillis(),
        sourceDeviceId = if (oauthClientId.isNotBlank()) "phone-sdk" else "phone-local",
    )

    private fun applyCommandLocally(command: GoogleHomeCommand): Boolean {
        var matched = false
        val newStructures = _structures.value.map { s ->
            s.copy(
                rooms = s.rooms.map { r ->
                    r.copy(
                        devices = r.devices.map { d ->
                            if (d.id != command.deviceId) d
                            else {
                                matched = true
                                applyTraitCommand(d, command)
                            }
                        },
                    )
                },
            )
        }
        if (matched) {
            _structures.value = newStructures
            onStateChanged(currentSnapshot())
        }
        return matched
    }

    private fun applyTraitCommand(device: GoogleHomeDevice, cmd: GoogleHomeCommand): GoogleHomeDevice {
        val newTraits = device.traits.map { trait ->
            when {
                trait is GoogleHomeTrait.OnOff && cmd.traitName == "on_off" ->
                    trait.copy(isOn = cmd.command == "turn_on" || (cmd.command == "toggle" && !trait.isOn))
                trait is GoogleHomeTrait.Brightness && cmd.traitName == "brightness" ->
                    trait.copy(percent = cmd.params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: trait.percent)
                trait is GoogleHomeTrait.Thermostat && cmd.traitName == "thermostat" ->
                    trait.copy(targetCelsius = cmd.params["celsius"]?.toDoubleOrNull() ?: trait.targetCelsius)
                trait is GoogleHomeTrait.Lock && cmd.traitName == "lock" ->
                    trait.copy(isLocked = cmd.command == "lock")
                else -> trait
            }
        }
        return device.copy(traits = newTraits)
    }

    companion object {
        const val GOOGLE_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
        const val ACTION_COMMISSION_DEVICE = "com.google.android.gms.home.matter.ACTION_COMMISSION_DEVICE"

        fun buildMatterCommissioningIntent(setupPayload: String? = null): Intent =
            Intent(ACTION_COMMISSION_DEVICE).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!setupPayload.isNullOrBlank()) {
                    putExtra("com.google.android.gms.home.matter.EXTRA_ONBOARDING_PAYLOAD", setupPayload)
                }
            }

        fun launchGoogleHomeApp(context: Context): Boolean {
            val launch = context.packageManager?.getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://home.google.com/"))
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(launch)
                true
            }.getOrElse { err ->
                FaserfLogger.w("GoogleHomeSdk", "Unable to launch Google Home app", err)
                false
            }
        }
    }
}
