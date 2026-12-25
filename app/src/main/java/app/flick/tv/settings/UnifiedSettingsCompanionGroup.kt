// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/** SubPage listing all centralized Companion Integrations with live status & 1-tap actions. */
internal fun buildCompanionIntegrationsSubPage(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.SubPage {
    val resolvedList = app.flick.tv.phone.PhoneCompanionBridge.resolveAll(context)
    val installedCount = resolvedList.count { it.isInstalled }
    val grouped = resolvedList.groupBy { it.spec.category }.map { (category, items) ->
        SettingsCardGroup(
            id = "companions_${category.name.lowercase()}",
            title = category.label,
            entries = items.map { resolved ->
                val statusTag = when {
                    resolved.installedPwaId != null -> "PWA"
                    resolved.installedPackage != null -> "Installed"
                    resolved.spec.isPwa -> "Add PWA"
                    resolved.spec.installUrl != null -> "Install"
                    else -> "Not installed"
                }
                val detail = when {
                    resolved.installedPackage != null -> "${resolved.installedPackage} · $statusTag"
                    resolved.installedPwaId != null -> "Installed Web App · ${resolved.spec.quickActions.size} actions"
                    resolved.spec.isPwa -> "Tap to configure URL in Web Apps (PWA)"
                    resolved.spec.installUrl != null -> "Tap to open releases & install"
                    else -> "Not installed on this device"
                }
                SettingsEntry.Action(
                    id = "companion_item_${resolved.spec.id}",
                    title = "${resolved.spec.displayName} ($statusTag)",
                    summary = detail,
                    iconKey = "apps",
                    iconTint = if (resolved.isInstalled) SettingsTone.SUCCESS else SettingsTone.DEFAULT,
                    visibleOn = visibleOn,
                    keywords = listOf(resolved.spec.displayName.lowercase(), category.label.lowercase(), statusTag.lowercase()),
                    onClick = { app.flick.tv.phone.PhoneCompanionBridge.openCompanion(context, resolved) },
                )
            },
        )
    }
    return SettingsEntry.SubPage(
        id = "launcher_companions",
        title = "Companion Integrations",
        summary = "$installedCount of ${resolvedList.size} installed · Native & PWA deep actions",
        iconKey = "apps",
        iconTint = SettingsTone.TEAL,
        visibleOn = visibleOn,
        keywords = listOf("companion", "integrations", "ares", "telegram", "whatsapp", "youtube", "revanced", "bitwarden", "shielddns", "aegisbot", "home assistant", "mydealz", "reddit"),
        groups = grouped,
    )
}
