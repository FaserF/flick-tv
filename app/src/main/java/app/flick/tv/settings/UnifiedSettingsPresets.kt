// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import androidx.tv.material3.Text as TvText
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FeatureAvailabilityResolver
import de.faserf.common.LauncherPreset
import de.faserf.common.LauncherPresetEngine
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.ServerBootstrapSyncClient
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Resolves deep-linked section IDs across both TV and Phone schemas, including
 * [FeatureAvailabilityResolver] canonical section constants.
 */
internal fun resolveDeepLinkedSettingsSection(
    rawId: String?,
    sections: List<SettingsSection>,
    isTv: Boolean,
): SettingsSection? {
    if (rawId.isNullOrBlank()) return null
    val mapped = when (rawId) {
        "phone_home_gestures",
        FeatureAvailabilityResolver.SECTION_LAUNCHER,
        -> SettingsSchema.SECTION_LAUNCHER
        FeatureAvailabilityResolver.SECTION_HERMES -> SettingsSchema.SECTION_HERMES_VIRTUAL_APPS
        FeatureAvailabilityResolver.SECTION_UPDATES -> SettingsSchema.SECTION_UPDATES_ABOUT
        FeatureAvailabilityResolver.SECTION_REMOTE -> if (isTv) SettingsSchema.SECTION_TV_REMOTE else "phone_smarthome"
        FeatureAvailabilityResolver.SECTION_SERVERS -> if (isTv) FeatureAvailabilityResolver.SECTION_SERVERS else "phone_smarthome"
        FeatureAvailabilityResolver.SECTION_PRESETS -> {
            sections.firstOrNull { it.id == FeatureAvailabilityResolver.SECTION_PRESETS }?.id
                ?: SettingsSchema.SECTION_LAUNCHER
        }
        FeatureAvailabilityResolver.SECTION_CINEMA,
        FeatureAvailabilityResolver.SECTION_VIDEO,
        -> if (isTv) rawId else SettingsSchema.SECTION_MEDIA_HUB
        else -> rawId
    }
    return sections.firstOrNull { it.id == mapped }
        ?: sections.firstOrNull { it.id == rawId }
}

/**
 * Builds the "Presets & Profiles" settings section allowing users to switch launcher presets,
 * hide unavailable server-backed features, re-sync non-secret server defaults, and re-open Setup.
 */
internal fun buildPresetsAndProfilesSection(
    context: Context,
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    isTv: Boolean,
    coroutineScope: CoroutineScope,
    onOpenPresetPicker: () -> Unit,
    onOpenSetupWizard: () -> Unit,
    onMessage: (String) -> Unit,
): SettingsSection {
    val cfg = configStore.current
    val isDe = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true)
    val activePreset = LauncherPreset.fromId(cfg.activePreset)
    val hasServer = cfg.hermesHubUrl.isNotBlank() || cfg.mediaHubUrl.isNotBlank() || cfg.hermesUrl.isNotBlank()
    val presetTitle = if (isDe) activePreset.titleDe else activePreset.titleEn
    val presetSummary = if (isDe) activePreset.summaryDe else activePreset.summaryEn

    return SettingsSection(
        id = FeatureAvailabilityResolver.SECTION_PRESETS,
        title = if (isDe) "Presets & Profile" else "Presets & Profiles",
        subtitle = if (isDe) "Aktiv: $presetTitle · Standalone & Server-Sync" else "Active: $presetTitle · Standalone & Server sync",
        iconKey = "tune",
        iconTint = SettingsTone.PRIMARY,
        order = 2,
        keywords = listOf("preset", "profile", "minimal", "standalone", "default", "faserf", "bootstrap", "sync", "wizard", "unavailable"),
        groups = listOf(
            SettingsCardGroup(
                id = "presets_active_group",
                title = if (isDe) "Launcher-Preset" else "Launcher Preset",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "preset_picker_open",
                        title = if (isDe) "Preset wechseln" else "Switch Preset",
                        summary = "$presetTitle — $presetSummary",
                        iconKey = "tune",
                        iconTint = SettingsTone.PRIMARY,
                        badge = SettingsBadge(presetTitle, SettingsTone.INFO),
                        onClick = onOpenPresetPicker,
                    ),
                    SettingsEntry.Toggle(
                        id = "hide_unavailable_features",
                        title = if (isDe) "Nicht verfügbare Features ausblenden" else "Hide unavailable features",
                        summary = if (isDe) {
                            "Blendet Server-abhängige Tabs, Apps & Karten aus statt sie ausgegraut mit Hinweis anzuzeigen"
                        } else {
                            "Hide server-backed tabs, apps & cards instead of showing them dimmed with setup hints"
                        },
                        iconKey = "visibility",
                        iconTint = SettingsTone.TEAL,
                        checked = cfg.hideUnavailableFeatures,
                        onCheckedChange = { enabled ->
                            configStore.update { it.copy(hideUnavailableFeatures = enabled) }
                            configStore.markLocalOverride("hide_unavailable_features")
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "presets_sync_wizard_group",
                title = if (isDe) "Server-Defaults & Setup" else "Server Defaults & Setup",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "resync_server_bootstrap",
                        title = if (isDe) "Defaults vom Server neu synchronisieren" else "Re-sync defaults from Server",
                        summary = if (hasServer) {
                            if (isDe) "Lädt /api/v1/client-bootstrap und überschreibt lokale Default-Abweichungen"
                            else "Fetches /api/v1/client-bootstrap and refreshes non-secret defaults"
                        } else {
                            if (isDe) "Kein Hub-/Hermes-Server konfiguriert" else "No Hub or Hermes server URL configured"
                        },
                        iconKey = "sync",
                        iconTint = if (hasServer) SettingsTone.SUCCESS else SettingsTone.DEFAULT,
                        badge = SettingsBadge(if (hasServer) "Ready" else "No Server", if (hasServer) SettingsTone.SUCCESS else SettingsTone.AMBER),
                        onClick = {
                            if (!hasServer) {
                                onMessage(
                                    if (isDe) "Bitte zuerst eine Server-URL konfigurieren."
                                    else "Configure a Hub or Hermes server URL first.",
                                )
                            } else {
                                onMessage(if (isDe) "Synchronisiere Defaults…" else "Syncing defaults…")
                                coroutineScope.launch {
                                    val res = ServerBootstrapSyncClient.syncAndApply(
                                        configStore = configStore,
                                        tuningStore = tuningStore,
                                        isTv = isTv,
                                        force = true,
                                    )
                                    res.fold(
                                        onSuccess = { applied ->
                                            val name = LauncherPreset.fromId(applied.appliedPreset).let { if (isDe) it.titleDe else it.titleEn }
                                            onMessage(
                                                if (isDe) "Defaults aktualisiert ($name, ${applied.appliedKeys.size} Felder)"
                                                else "Defaults synced ($name, ${applied.appliedKeys.size} keys)",
                                            )
                                        },
                                        onFailure = { err ->
                                            onMessage(
                                                if (isDe) "Server-Sync fehlgeschlagen: ${err.message}"
                                                else "Server sync failed: ${err.message}",
                                            )
                                        },
                                    )
                                }
                            }
                        },
                    ),
                    SettingsEntry.Action(
                        id = "presets_reopen_setup_wizard",
                        title = if (isDe) "Setup-Assistent erneut öffnen" else "Re-open Setup Wizard",
                        summary = if (isDe) "Preset-Auswahl, Berechtigungen & Hub-Kopplung erneut durchgehen"
                        else "Revisit preset selection, permissions matrix & Hub pairing",
                        iconKey = "shield",
                        iconTint = SettingsTone.PRIMARY,
                        onClick = onOpenSetupWizard,
                    ),
                ),
            ),
        ),
    )
}

/** Confirmation dialog for applying one of the 3 built-in [LauncherPreset] profiles. */
@Composable
internal fun PresetPickerConfirmDialog(
    currentPreset: LauncherPreset,
    isTv: Boolean,
    onApply: (preset: LauncherPreset, preserveConnections: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val isDe = remember(currentLocale) { currentLocale.language.equals("de", ignoreCase = true) }
    var selected by remember(currentPreset) { mutableStateOf(currentPreset) }
    var preserveConnections by remember { mutableStateOf(true) }

    val title = if (isDe) "Launcher-Preset wählen" else "Choose Launcher Preset"
    val preserveLabel = if (isDe) "Bestehende Server-Verbindungen & Tokens behalten" else "Keep existing server URLs & tokens"
    val applyLabel = if (isDe) "Preset anwenden" else "Apply Preset"
    val cancelLabel = if (isDe) "Abbrechen" else "Cancel"

    if (isTv) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xC2020617))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.62f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF20F172A))
                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(24.dp))
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvText(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                LauncherPreset.entries.forEach { preset ->
                    val isSel = preset == selected
                    TvSurface(
                        onClick = { selected = preset },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isSel) Color(0x3338BDF8) else Color(0x441E293B),
                            contentColor = Color.White,
                            focusedContainerColor = Color.White,
                            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, if (isSel) M3ExpressiveTokens.AccentPrimary else Color(0x28FFFFFF)), shape = RoundedCornerShape(16.dp)),
                            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(16.dp)),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            TvText(
                                text = (if (isDe) preset.titleDe else preset.titleEn) + if (isSel) " ✓" else "",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TvText(
                                text = if (isDe) preset.summaryDe else preset.summaryEn,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                TvSurface(
                    onClick = { preserveConnections = !preserveConnections },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x331E293B),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                    ),
                ) {
                    TvText(
                        text = (if (preserveConnections) "☑ " else "☐ ") + preserveLabel,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvSurface(
                        onClick = { onApply(selected, preserveConnections) },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = M3ExpressiveTokens.AccentPrimary,
                            contentColor = M3ExpressiveTokens.SurfaceBase,
                            focusedContainerColor = Color.White,
                            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                        ),
                    ) { TvText(applyLabel, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)) }
                    TvSurface(
                        onClick = onDismiss,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color(0x551E293B),
                            contentColor = Color.White,
                            focusedContainerColor = Color.White,
                            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                        ),
                    ) { TvText(cancelLabel, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)) }
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LauncherPreset.entries.forEach { preset ->
                        val isSel = preset == selected
                        Surface(
                            onClick = { selected = preset },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(if (isDe) preset.titleDe else preset.titleEn, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(if (isDe) preset.summaryDe else preset.summaryEn, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (isSel) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { preserveConnections = !preserveConnections },
                    ) {
                        Checkbox(checked = preserveConnections, onCheckedChange = { preserveConnections = it })
                        Text(preserveLabel, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { Button(onClick = { onApply(selected, preserveConnections) }) { Text(applyLabel) } },
            dismissButton = { OutlinedButton(onClick = onDismiss) { Text(cancelLabel) } },
        )
    }
}

internal fun applyLauncherPresetChoice(
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore?,
    preset: LauncherPreset,
    isTv: Boolean,
    preserveConnections: Boolean,
) {
    configStore.applyPreset(preset, isTv = isTv, preserveConnections = preserveConnections)
    tuningStore?.update { LauncherPresetEngine.applyTuningPreset(it, preset, isTv = isTv) }
}
