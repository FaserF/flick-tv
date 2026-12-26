// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginPlatformMode

/**
 * Shared badge, platform-chip, and action-classification helpers for TV and Phone Store screens.
 */
internal object PluginStoreCardHelpers {
    /** Removable official Virtual Apps & Hybrid plugins show explicit Uninstall / Reinstall buttons. */
    fun showsUninstallReinstallButton(item: PluginCardItem): Boolean =
        item.removable && !item.coreProtected &&
            (item.manifest.kind == PluginKind.VIRTUAL_APP || item.manifest.kind == PluginKind.HYBRID || item.manifest.slug == BuiltinPluginConfigBridge.SLUG_PWA_APPS)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginMetaBadgesRow(
    item: PluginCardItem,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (item.coreProtected) {
            Surface(
                color = PluginStoreDesign.AccentSecondary.copy(alpha = 0.22f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, PluginStoreDesign.AccentSecondary.copy(alpha = 0.55f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = PluginStoreDesign.AccentSecondary, modifier = Modifier.size(11.dp))
                    Text(stringResource(R.string.plugin_store_core_os), color = PluginStoreDesign.AccentSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (item.isOptIn) {
            MiniBadge(stringResource(R.string.plugin_store_opt_in), PluginStoreDesign.AccentWarning)
        }
        when (item.platformMode) {
            PluginPlatformMode.NATIVE -> MiniBadge(stringResource(R.string.plugin_store_mode_native), PluginStoreDesign.AccentPositive)
            PluginPlatformMode.REMOTE_RELAY -> MiniBadge(stringResource(R.string.plugin_store_mode_remote_relay), PluginStoreDesign.AccentPrimary)
            PluginPlatformMode.UNSUPPORTED -> MiniBadge(stringResource(R.string.plugin_store_mode_unsupported), PluginStoreDesign.AccentDanger)
        }
        if (item.companionRequirements.isNotEmpty()) {
            MiniBadge(
                stringResource(R.string.plugin_store_requires_companion, item.companionRequirements.joinToString(", ")),
                PluginStoreDesign.AccentSecondary,
            )
        }
        if (!item.installed) {
            MiniBadge(stringResource(R.string.plugin_store_uninstalled), PluginStoreDesign.AccentWarning)
        }
        item.manifest.platforms.forEach { platform ->
            val mode = item.manifest.platformModeFor(platform)
            val tint = when (mode) {
                PluginPlatformMode.REMOTE_RELAY -> PluginStoreDesign.AccentPrimary
                PluginPlatformMode.UNSUPPORTED -> PluginStoreDesign.AccentDanger.copy(alpha = 0.7f)
                PluginPlatformMode.NATIVE -> Color.White.copy(alpha = 0.72f)
            }
            MiniBadge(platform.shortLabel(), tint)
        }
        if (!item.isSupportedOnCurrentPlatform) {
            MiniBadge(item.unsupportedPlatformHint(), PluginStoreDesign.AccentDanger)
        }
    }
}

@Composable
private fun MiniBadge(label: String, tint: Color) {
    Box(
        modifier = Modifier
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}
