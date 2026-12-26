package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.ambilight.ColorMath
import app.flick.tv.ambilight.RgbColor
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.common.M3ExpressiveTokens

private data class LightColorPreset(
    val label: String,
    val rgb: RgbColor? = null,
    val kelvin: Int? = null,
) {
    val swatch: Color
        get() = (rgb ?: kelvin?.let(ColorMath::kelvinToRgb) ?: RgbColor(255, 206, 150)).let {
            Color(it.r / 255f, it.g / 255f, it.b / 255f)
        }
}

private val LIGHT_PRESETS = listOf(
    LightColorPreset("2200K Kerze", kelvin = 2200),
    LightColorPreset("2700K Warm", kelvin = 2700),
    LightColorPreset("3500K Neutral", kelvin = 3500),
    LightColorPreset("Bernstein", rgb = RgbColor(255, 140, 40)),
    LightColorPreset("Abendrot", rgb = RgbColor(255, 88, 56)),
    LightColorPreset("Tiefblau", rgb = RgbColor(42, 92, 255)),
    LightColorPreset("Waldgrün", rgb = RgbColor(48, 175, 92)),
)

private val BRIGHTNESS_STEPS = listOf(15, 30, 50, 75, 100)

private val LIVING_ROOM_SCENES = listOf(
    "Kino" to "cinema",
    "Gemütlich" to "tv_idle",
    "Normal" to "home",
    "Aus" to "off",
)

/**
 * TV D-Pad-optimized modal for direct light control: brightness steps, warm-white & RGB presets,
 * living room quick scenes (setting HA manual override), and pin/hide actions.
 */
@Composable
internal fun HaLightControlDialog(
    target: HaLiveEntity,
    visual: HaLightVisual?,
    isPinned: Boolean,
    isHidden: Boolean,
    canPinOrHide: Boolean,
    minBrightnessPct: Int = 10,
    maxBrightnessPct: Int = 100,
    onToggle: () -> Unit,
    onSetBrightness: (Int) -> Unit,
    onSetPreset: (rgb: RgbColor?, kelvin: Int?) -> Unit,
    onApplyScene: (mode: String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleHide: () -> Unit,
    onClose: () -> Unit,
) {
    val isOn = visual?.isOn ?: (target.state == "on")
    val bri = visual?.brightnessPct ?: if (isOn) 50 else 0
    val swatch = if (isOn) (visual?.composeColor ?: Color(0xFFFFCE96)) else M3Theme.colorScheme.surfaceContainerHighest
    val accentBorder = if (isOn) swatch.copy(alpha = 0.7f) else M3Theme.colorScheme.primary.copy(alpha = 0.27f)

    Box(
        modifier = Modifier.fillMaxSize().background(M3Theme.colorScheme.scrim.copy(alpha = 0.76f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .clip(RoundedCornerShape(24.dp))
                .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f))
                .border(1.5.dp, accentBorder, RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header with live lamp color swatch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(2.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(target.name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${target.entityId} · ${visual?.detailLabel ?: target.state.uppercase()}",
                            color = M3ExpressiveTokens.OnSurfaceMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
                DialogPill(Icons.Default.PowerSettingsNew, if (isOn) "Turn Off" else "Turn On", onClick = onToggle)
            }

            // Brightness quick-steps
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.ui_light_brightness, bri) + " (min $minBrightnessPct%)", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                val safeSteps = (listOf(minBrightnessPct) + BRIGHTNESS_STEPS.filter { it > minBrightnessPct && it <= maxBrightnessPct }).distinct().sorted()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogPill(Icons.Default.Remove, "-10%") { onSetBrightness((bri - 10).coerceAtLeast(minBrightnessPct)) }
                    safeSteps.forEach { step ->
                        DialogChip("$step%", highlighted = isOn && bri in (step - 5)..(step + 5)) {
                            onSetBrightness(step.coerceIn(minBrightnessPct, maxBrightnessPct))
                        }
                    }
                    DialogPill(Icons.Default.Add, "+10%") { onSetBrightness((bri + 10).coerceAtMost(maxBrightnessPct)) }
                }
            }

            // Warm-white & color presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.ui_light_color_temp), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LIGHT_PRESETS.forEach { preset ->
                        Surface(
                            onClick = { onSetPreset(preset.rgb, preset.kelvin) },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.40f),
                                contentColor = M3Theme.colorScheme.onSurface,
                                focusedContainerColor = M3Theme.colorScheme.inverseSurface,
                                focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
                            ),
                            border = ClickableSurfaceDefaults.border(
                                border = Border(BorderStroke(1.dp, preset.swatch.copy(alpha = 0.7f)), shape = RoundedCornerShape(999.dp)),
                                focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                            ),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.size(11.dp).clip(CircleShape).background(preset.swatch))
                                Text(preset.label, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // Living room quick scenes
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.ui_light_livingroom_scenes), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LIVING_ROOM_SCENES.forEach { (label, mode) ->
                        DialogChip(label, highlighted = false) { onApplyScene(mode) }
                    }
                }
            }

            // Footer actions
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (canPinOrHide) {
                    DialogPill(Icons.Default.PushPin, if (isPinned) "Unpin" else "Pin to top", onClick = onTogglePin)
                    DialogPill(Icons.Default.VisibilityOff, if (isHidden) "Show on TV" else "Hide", onClick = onToggleHide)
                }
                DialogPill(Icons.Default.Close, "Close", onClick = onClose)
            }
        }
    }
}

@Composable
private fun DialogChip(label: String, highlighted: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (highlighted) M3Theme.colorScheme.primary.copy(alpha = 0.80f) else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.33f),
            contentColor = if (highlighted) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.onSurface,
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp))
    }
}

@Composable
private fun DialogPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.33f),
            contentColor = M3Theme.colorScheme.onSurface,
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
