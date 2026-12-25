// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import de.faserf.hamqtt.ButtonMapperStore
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Unified M3 Expressive Settings subpage for the optional Universal Button & Key Mapper
 * (combining MX3 Air Mouse scan-code burst remapping and KeyMapper rules/constraints).
 * Disabled by default until enabled or a preset is applied.
 */
internal fun buildButtonMapperSubPage(
    context: Context,
    onMessage: (String) -> Unit,
    visibleOn: Set<SettingsFormFactor> = setOf(SettingsFormFactor.TV, SettingsFormFactor.PHONE),
): SettingsEntry.SubPage {
    val cfg = ButtonMapperStore.load(context)
    val serviceActive = LauncherAccessibilityService.instance != null
    val statusText = when {
        !cfg.enabled -> "Off (default) · ${cfg.rules.size} rule(s) saved"
        !serviceActive -> "Enabled · Enable Accessibility Service to intercept keys"
        else -> "Active · ${cfg.rules.count { it.enabled }} / ${cfg.rules.size} rule(s)"
    }

    val ruleEntries = if (cfg.rules.isEmpty()) {
        listOf(
            SettingsEntry.Action(
                id = "bm_no_rules",
                title = "No mapping rules configured",
                summary = "Apply a preset below or press Record Next Button to capture a key.",
                iconKey = "tune",
                iconTint = SettingsTone.DEFAULT,
                visibleOn = visibleOn,
                onClick = { onMessage("Choose a preset or tap Record Next Button") },
            ),
        )
    } else {
        cfg.rules.map { rule ->
            val triggerDesc = buildString {
                if (rule.trigger.oemInterceptPackage.isNotBlank()) append("App: ${rule.trigger.oemInterceptPackage}")
                if (rule.trigger.keyCode > 0) append("${if (isNotEmpty()) " · " else ""}Key ${rule.trigger.keyCode}")
                if (rule.trigger.scanCode > 0) append("${if (isNotEmpty()) " · " else ""}Scan ${rule.trigger.scanCode}")
                append(" · ${rule.trigger.pressType.name.lowercase()}")
            }
            val actionDesc = when {
                rule.action.launchTargets.isNotEmpty() -> rule.action.launchTargets.joinToString(" -> ")
                rule.action.targetKeyCode > 0 -> "Key ${rule.action.targetKeyCode} (${rule.action.burstCount}x)"
                rule.action.systemAction.isNotBlank() -> "System: ${rule.action.systemAction}"
                rule.action.haService.isNotBlank() -> "HA: ${rule.action.haService}"
                else -> rule.action.kind.name
            }
            SettingsEntry.Toggle(
                id = "bm_rule_${rule.id}",
                title = rule.label,
                summary = "$triggerDesc -> $actionDesc",
                checked = rule.enabled,
                visibleOn = visibleOn,
                onCheckedChange = { checked ->
                    val current = ButtonMapperStore.load(context)
                    val updated = current.rules.map { if (it.id == rule.id) it.copy(enabled = checked) else it }
                    ButtonMapperStore.save(context, current.copy(rules = updated))
                    onMessage("${rule.label}: ${if (checked) "ON" else "OFF"}")
                },
            )
        }
    }

    return SettingsEntry.SubPage(
        id = "sub_button_mapper",
        title = "Remote & Button Mapper",
        summary = statusText,
        iconKey = "tune",
        iconTint = SettingsTone.PRIMARY,
        visibleOn = visibleOn,
        keywords = listOf(
            "button mapper", "key mapper", "remote", "remap", "tcl", "mx3",
            "scancode", "keycode", "netflix", "youtube", "guard", "media",
            "burst", "double press", "long press", "accessibility",
        ),
        groups = listOf(
            SettingsCardGroup(
                id = "bm_general",
                title = "Engine & Accessibility",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "bm_master_enabled",
                        title = "Enable Button & Key Mapper",
                        summary = "Off by default. Intercepts mapped remote/hardware keys & OEM app launches.",
                        checked = cfg.enabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ButtonMapperStore.setEnabled(context, enabled)
                            onMessage("Button Mapper ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_accessibility_status",
                        title = "Accessibility Service",
                        summary = if (serviceActive) {
                            "Running · Ready to intercept hardware keys & OEM buttons"
                        } else {
                            "Not running · Tap to open Android Accessibility Settings"
                        },
                        iconKey = "security",
                        iconTint = if (serviceActive) SettingsTone.PRIMARY else SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_record_next",
                        title = "Record Next Button Press",
                        summary = "Press any button on your remote or phone to inspect its keyCode & scanCode.",
                        iconKey = "apps",
                        iconTint = SettingsTone.INFO,
                        visibleOn = visibleOn,
                        onClick = {
                            LauncherAccessibilityService.buttonMapperEngine.startRecording { ev ->
                                onMessage("Captured keyCode=${ev.keyCode}, scanCode=${ev.scanCode} (${ev.deviceName.ifBlank { "input" }})")
                            }
                            onMessage("Listening... press any remote or hardware button now")
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "bm_presets",
                title = "1-Tap Presets",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "bm_preset_tcl",
                        title = "Apply TCL Smart TV Pro Preset",
                        summary = "Netflix -> Morphe/Official/Cinema · Guard & Media -> Cinema · YouTube -> Video/SmartTube · TCL Channel -> Hermes AI (Prime untouched)",
                        iconKey = "home",
                        iconTint = SettingsTone.TEAL,
                        visibleOn = visibleOn,
                        onClick = {
                            val next = ButtonMapperStore.applyPreset(context, "tcl_smart_tv_pro", enable = true)
                            onMessage("Applied TCL preset (${next.rules.size} rules, enabled)")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_preset_mx3",
                        title = "Apply MX3 Air Mouse Preset",
                        summary = "Page Up/Down -> 5x D-Pad Up/Down burst outside Live TV",
                        iconKey = "tune",
                        iconTint = SettingsTone.PURPLE,
                        visibleOn = visibleOn,
                        onClick = {
                            val next = ButtonMapperStore.applyPreset(context, "mx3_air_mouse", enable = true)
                            onMessage("Applied MX3 preset (${next.rules.size} rules, enabled)")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "bm_preset_clear",
                        title = "Disable & Clear All Rules",
                        summary = "Resets Button Mapper to unused default state",
                        iconKey = "security",
                        iconTint = SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            ButtonMapperStore.applyPreset(context, "clear", enable = false)
                            onMessage("Button Mapper disabled & rules cleared")
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "bm_rules",
                title = "Active Rules (${cfg.rules.size})",
                entries = ruleEntries,
            ),
        ),
    )
}
