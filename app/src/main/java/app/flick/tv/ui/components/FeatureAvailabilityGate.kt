// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.components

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
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon as TvIcon
import androidx.tv.material3.Surface as TvSurface
import androidx.tv.material3.Text as TvText
import de.faserf.common.FeatureAvailability
import de.faserf.common.M3ExpressiveTokens

const val FEATURE_DISABLED_ALPHA = 0.48f

/** Applies consistent dimmed opacity for unconfigured server-backed features. */
fun Modifier.featureAvailabilityVisual(available: Boolean): Modifier =
    if (available) this else this.alpha(FEATURE_DISABLED_ALPHA)

/** Subtle cloud-off / lock chip shown over or beside unavailable features. */
@Composable
fun FeatureUnavailableBadge(
    hint: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xB80F172A))
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(999.dp))
            .padding(horizontal = if (compact) 6.dp else 9.dp, vertical = if (compact) 3.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.CloudOff,
            contentDescription = hint.ifBlank { null },
            tint = Color(0xFFE2E8F0),
            modifier = Modifier.size(if (compact) 11.dp else 13.dp),
        )
        if (!compact && hint.isNotBlank()) {
            Text(
                text = hint,
                color = Color(0xFFE2E8F0),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Inline standalone notice banner with 1-tap Configure and optional Hide toggle. */
@Composable
fun FeatureAvailabilityNoticeBanner(
    availability: FeatureAvailability,
    isGerman: Boolean,
    isTv: Boolean,
    onConfigure: (String) -> Unit,
    onHideUnavailable: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (availability.available) return
    val hint = availability.localizedHint(isGerman)
    val configureLabel = if (isGerman) "Jetzt konfigurieren" else "Configure Now"
    val hideLabel = if (isGerman) "Ausblenden" else "Hide"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x401E293B))
            .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.CloudOff,
            contentDescription = null,
            tint = M3ExpressiveTokens.AccentPrimary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = hint.ifBlank { if (isGerman) "Server erforderlich" else "Server configuration required" },
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isGerman) {
                    "Standalone-Modus aktiv. Verbinde den benötigten Dienst für Live-Daten."
                } else {
                    "Standalone mode active. Connect the required service for live data."
                },
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isTv) {
            if (onHideUnavailable != null) {
                TvGateButton(label = hideLabel, primary = false, onClick = onHideUnavailable)
            }
            TvGateButton(label = configureLabel, primary = true) { onConfigure(availability.settingsSectionId) }
        } else {
            if (onHideUnavailable != null) {
                TextButton(onClick = onHideUnavailable) {
                    Text(hideLabel, fontSize = 12.sp)
                }
            }
            Button(onClick = { onConfigure(availability.settingsSectionId) }) {
                Text(configureLabel, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/**
 * Reusable TV (D-Pad focusable) & Phone (Material 3) modal explaining why a feature is
 * unavailable in standalone mode with 1-tap deep-link to Settings and a Hide toggle shortcut.
 */
@Composable
fun ConfigureFeaturePromptDialog(
    availability: FeatureAvailability,
    isGerman: Boolean,
    isTv: Boolean,
    onConfigureNow: (settingsSectionId: String) -> Unit,
    onToggleHideUnavailable: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = availability.localizedHint(isGerman).ifBlank {
        if (isGerman) "Konfiguration erforderlich" else "Configuration required"
    }
    val body = if (isGerman) {
        "Dieses Feature benötigt eine aktive Server- oder Dienstverbindung und ist im Standalone-Modus eingeschränkt. Du kannst es jetzt einrichten oder nicht verfügbare Features in den Einstellungen ausblenden."
    } else {
        "This feature requires an active server or service connection and is limited in standalone mode. Configure it now or hide unavailable features in Settings."
    }
    val configureText = if (isGerman) "Jetzt konfigurieren" else "Configure Now"
    val hideText = if (isGerman) "Nicht verfügbare ausblenden" else "Hide unavailable features"
    val closeText = if (isGerman) "Schließen" else "Close"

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
                    .fillMaxWidth(0.52f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF20F172A))
                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(24.dp))
                    .padding(26.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TvIcon(Icons.Rounded.CloudOff, contentDescription = null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(24.dp))
                    TvText(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                TvText(body, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.5.sp, lineHeight = 19.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    TvGateButton(label = configureText, primary = true) {
                        onDismiss()
                        onConfigureNow(availability.settingsSectionId)
                    }
                    TvGateButton(label = hideText, primary = false) {
                        onToggleHideUnavailable()
                        onDismiss()
                    }
                    TvGateButton(label = closeText, primary = false, onClick = onDismiss)
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                    Surface(
                        onClick = {
                            onToggleHideUnavailable()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.VisibilityOff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(hideText, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onDismiss()
                    onConfigureNow(availability.settingsSectionId)
                }) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" $configureText")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = onDismiss) { Text(closeText) }
            },
        )
    }
}

@Composable
private fun TvGateButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    TvSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) M3ExpressiveTokens.AccentPrimary else Color(0x551E293B),
            contentColor = if (primary) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        TvText(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}
