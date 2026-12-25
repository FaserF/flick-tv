// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.DeviceSettingNamespace
import de.faserf.automation.TriggerSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Zero-polling coordinator for automatic Android Developer Options / Debugging control:
 * - ON when `atHome || tailnetActive`
 * - OFF after [awayCooldownMs] once `!atHome && !tailnetActive`
 *
 * Uses two one-shot [AutomationRule]s (`exitActions = emptyList()`) so unrelated
 * battery/screen/app events never accidentally trigger developer-options shutdown.
 */
object DevAccessPresenceCoordinator {
    const val ACTION_DEV_ACCESS_ON = "de.fabiseitz.launcher.action.DEV_ACCESS_ON"
    const val ACTION_DEV_ACCESS_OFF = "de.fabiseitz.launcher.action.DEV_ACCESS_OFF"
    const val RULE_ID_DEV_OPTIONS_ON = "preset_dev_options_home_or_tailnet_on"
    const val RULE_ID_DEV_OPTIONS_OFF = "preset_dev_options_home_or_tailnet_off"
    const val DEFAULT_AWAY_COOLDOWN_MS = 60_000L

    private val lock = Any()
    @Volatile var awayCooldownMs: Long = DEFAULT_AWAY_COOLDOWN_MS
    @Volatile var protectSelfAdb: Boolean = true
    @Volatile private var lastDispatchedAllowed: Boolean? = null
    @Volatile private var lastSelfAdbProtected: Boolean = false
    private var pendingOffJob: Job? = null

    fun isDevAccessAllowed(atHome: Boolean, tailnetActive: Boolean): Boolean =
        atHome || tailnetActive

    fun isSelfAdbProtected(localAdbEnabled: Boolean, shizukuActive: Boolean = false): Boolean =
        protectSelfAdb && (localAdbEnabled || shizukuActive)

    /**
     * Evaluate a presence/Tailnet state snapshot and dispatch transition broadcasts only
     * when the resolved `(atHome || tailnetActive)` state changes (with debounce on OFF).
     * Never dispatches OFF while [localAdbEnabled] or [shizukuActive] is true and
     * [protectSelfAdb] is enabled, so Launcher self-ADB keeps working.
     */
    fun onPresenceStateChanged(
        atHome: Boolean,
        tailnetActive: Boolean,
        scope: CoroutineScope,
        dispatch: (String) -> Unit = AutomationRuntimeBridge::dispatchCustomBroadcast,
        cooldownMs: Long = awayCooldownMs,
        localAdbEnabled: Boolean = false,
        shizukuActive: Boolean = false,
    ) {
        val allowed = isDevAccessAllowed(atHome, tailnetActive)
        val selfAdbGuarded = isSelfAdbProtected(localAdbEnabled, shizukuActive)
        lastSelfAdbProtected = !allowed && selfAdbGuarded
        val shouldDispatchOn: Boolean
        val scheduleOff: Boolean
        synchronized(lock) {
            if (allowed) {
                pendingOffJob?.cancel()
                pendingOffJob = null
                shouldDispatchOn = lastDispatchedAllowed != true
                if (shouldDispatchOn) lastDispatchedAllowed = true
                scheduleOff = false
            } else if (selfAdbGuarded) {
                pendingOffJob?.cancel()
                pendingOffJob = null
                shouldDispatchOn = false
                scheduleOff = false
            } else {
                shouldDispatchOn = false
                if (lastDispatchedAllowed == false) {
                    scheduleOff = false
                } else if (pendingOffJob?.isActive == true) {
                    scheduleOff = false
                } else {
                    scheduleOff = true
                }
            }
        }
        if (shouldDispatchOn) {
            dispatch(ACTION_DEV_ACCESS_ON)
        } else if (scheduleOff) {
            val safeCooldown = cooldownMs.coerceAtLeast(0L)
            if (safeCooldown == 0L) {
                synchronized(lock) {
                    pendingOffJob = null
                    lastDispatchedAllowed = false
                }
                dispatch(ACTION_DEV_ACCESS_OFF)
            } else {
                val job = scope.launch {
                    delay(safeCooldown)
                    val fireOff = synchronized(lock) {
                        pendingOffJob = null
                        if (!isDevAccessAllowed(HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastTailnetActive) &&
                            !isSelfAdbProtected(localAdbEnabled, shizukuActive) &&
                            lastDispatchedAllowed != false
                        ) {
                            lastDispatchedAllowed = false
                            true
                        } else {
                            false
                        }
                    }
                    if (fireOff) dispatch(ACTION_DEV_ACCESS_OFF)
                }
                synchronized(lock) {
                    pendingOffJob = job
                }
            }
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            pendingOffJob?.cancel()
            pendingOffJob = null
            lastDispatchedAllowed = null
            lastSelfAdbProtected = false
            protectSelfAdb = true
            awayCooldownMs = DEFAULT_AWAY_COOLDOWN_MS
        }
    }

    fun buildDefaultRules(): List<AutomationRule> = listOf(
        AutomationRule(
            id = RULE_ID_DEV_OPTIONS_ON,
            name = "Auto Developer Options ON (Home / Tailnet)",
            description = "Turns Android Developer Options, USB ADB, and Wireless Debugging ON when at Home or connected to Tailnet.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.CustomBroadcastReceived(ACTION_DEV_ACCESS_ON)),
            actions = listOf(
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "development_settings_enabled", "1"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_enabled", "1"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_wifi_enabled", "1"),
            ),
            tags = listOf("developer", "adb", "tailscale", "wifi", "device"),
        ),
        AutomationRule(
            id = RULE_ID_DEV_OPTIONS_OFF,
            name = "Auto Developer Options OFF (Away)",
            description = "Turns Wireless Debugging, USB ADB, and Android Developer Options OFF after leaving Home with Tailnet inactive.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.CustomBroadcastReceived(ACTION_DEV_ACCESS_OFF)),
            actions = listOf(
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_wifi_enabled", "0"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_enabled", "0"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "development_settings_enabled", "0"),
            ),
            tags = listOf("developer", "adb", "tailscale", "security", "device"),
        ),
    )
}
