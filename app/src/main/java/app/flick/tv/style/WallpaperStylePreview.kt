// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.PhoneClockStyle
import app.flick.tv.phone.PhoneIconShape
import app.flick.tv.phone.PhoneLauncherConfig
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

enum class WallpaperStyleTab { LOCK, HOME }

/**
 * Live Lock Screen preview card mirroring wallpaper, dim/blur, expressive 2-line clock,
 * fingerprint indicator, and corner quick-affordances.
 */
@Composable
fun PhoneLockScreenStylePreview(
    wallpaperModel: Any?,
    dimAmount: Float,
    blurAmount: Float,
    phoneCfg: PhoneLauncherConfig,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewCtx = androidx.compose.ui.platform.LocalContext.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.US
    val hourText = remember(previewCtx, locale) { SimpleDateFormat("HH", locale).format(Date()) }
    val minText = remember(previewCtx, locale) { SimpleDateFormat("mm", locale).format(Date()) }
    val dateText = remember(previewCtx) { de.faserf.common.OsDateTimeFormat.formatShortDate(previewCtx, Date()) }
    val scheme = MaterialTheme.colorScheme
    val blurMod = if (blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur((blurAmount.coerceIn(0f, 1f) * 14f).dp)
    } else Modifier
    val borderWidth = if (selected) 2.5.dp else 1.dp
    val borderColor = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.55f)
    val shape = RoundedCornerShape(26.dp)

    Box(
        modifier = modifier
            .aspectRatio(9f / 17.5f)
            .clip(shape)
            .background(scheme.surfaceContainerLowest)
            .border(borderWidth, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        if (wallpaperModel != null) {
            AsyncImage(
                model = wallpaperModel,
                contentDescription = "Lock screen preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurMod),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerLowest)),
                ),
            )
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = dimAmount.coerceIn(0f, 0.7f))),
        )
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.padding(top = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "$hourText\n$minText",
                    color = scheme.primary.copy(alpha = 0.88f),
                    fontSize = 42.sp,
                    lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.WbSunny, null, tint = Color(0xFFFDE68A), modifier = Modifier.size(10.dp))
                    Text(
                        text = if (phoneCfg.homeAtAGlanceCompact) dateText else "$dateText · 21°",
                        color = Color(0xE6FFFFFF),
                        fontSize = 9.5.sp,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh.copy(alpha = 0.65f))
                        .border(1.dp, scheme.outlineVariant.copy(alpha = 0.55f), CircleShape),
                ) {
                    Icon(Icons.Rounded.Fingerprint, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(16.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(18.dp).clip(CircleShape).background(scheme.surfaceContainerHigh.copy(alpha = 0.7f)),
                    ) {
                        Icon(Icons.Rounded.FlashlightOn, null, tint = Color.White, modifier = Modifier.size(10.dp))
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(18.dp).clip(CircleShape).background(scheme.surfaceContainerHigh.copy(alpha = 0.7f)),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, null, tint = Color.White, modifier = Modifier.size(10.dp))
                    }
                }
            }
        }
    }
}

/**
 * Live interactive Home Screen preview frame used inside [WallpaperAndStyleScreen].
 * Reacts instantaneously to wallpaper, dim/blur, Material You palette, clock style,
 * icon shape, icon scale, grid density, and themed monochrome icon changes.
 */
@Composable
fun PhoneWallpaperStylePreview(
    wallpaperModel: Any?,
    dimAmount: Float,
    blurAmount: Float,
    phoneCfg: PhoneLauncherConfig,
    modifier: Modifier = Modifier,
    selected: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val previewCtx = androidx.compose.ui.platform.LocalContext.current
    val timeText = remember(previewCtx) { de.faserf.common.OsDateTimeFormat.formatTime(previewCtx, Date()) }
    val dateText = remember(previewCtx) { de.faserf.common.OsDateTimeFormat.formatShortDate(previewCtx, Date()) }
    val iconShape: Shape = remember(phoneCfg.iconShape) { previewIconShape(phoneCfg.iconShape) }
    val scheme = MaterialTheme.colorScheme
    val blurMod = if (blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur((blurAmount.coerceIn(0f, 1f) * 14f).dp)
    } else Modifier
    val borderWidth = if (selected) 2.5.dp else 1.dp
    val borderColor = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.55f)
    val cardShape = RoundedCornerShape(26.dp)

    Box(
        modifier = modifier
            .aspectRatio(9f / 17.5f)
            .clip(cardShape)
            .background(scheme.surfaceContainerLowest)
            .border(borderWidth, borderColor, cardShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        if (wallpaperModel != null) {
            AsyncImage(
                model = wallpaperModel,
                contentDescription = "Wallpaper preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurMod),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerLowest)),
                ),
            )
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = dimAmount.coerceIn(0f, 0.7f))),
        )

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Clock / SmartSpace preview
            when (phoneCfg.clockStyle) {
                PhoneClockStyle.PIXEL_LARGE -> Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(timeText, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Light)
                    Text("$dateText · 21°", color = Color(0xE6FFFFFF), fontSize = 10.sp)
                }
                PhoneClockStyle.COMPACT -> Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("$dateText · $timeText", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Icon(Icons.Rounded.WbSunny, null, tint = Color(0xFFFDE68A), modifier = Modifier.size(12.dp))
                }
                PhoneClockStyle.AT_A_GLANCE -> Column(modifier = Modifier.padding(top = 4.dp)) {
                    Text(dateText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.WbSunny, null, tint = Color(0xFFFDE68A), modifier = Modifier.size(10.dp))
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_preview_weather), color = Color(0xD9FFFFFF), fontSize = 9.5.sp)
                    }
                }
            }

            // Sample icon grid mirroring live cols, shape, scale & themed icons
            val cols = phoneCfg.gridColumns.coerceIn(4, 6)
            val iconSizeDp = (22f * phoneCfg.iconScale.coerceIn(0.8f, 1.2f)).dp
            val sampleIcons = listOf(
                Icons.Rounded.Home to Color(0xFF3B82F6),
                Icons.Rounded.MusicNote to Color(0xFFEC4899),
                Icons.Rounded.PlayArrow to Color(0xFFEF4444),
                Icons.Rounded.Settings to FaserfDarkColors.TextSubtle,
                Icons.Rounded.Apps to Color(0xFF10B981),
                Icons.Rounded.WbSunny to M3ExpressiveTokens.AccentWarning,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) { rowIdx ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        repeat(cols) { colIdx ->
                            val (icon, tint) = sampleIcons[(rowIdx * cols + colIdx) % sampleIcons.size]
                            val bg = if (phoneCfg.themedIcons) scheme.primaryContainer else tint.copy(alpha = 0.88f)
                            val fg = if (phoneCfg.themedIcons) scheme.onPrimaryContainer else Color.White
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier.size(iconSizeDp).clip(iconShape).background(bg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(icon, null, tint = fg, modifier = Modifier.size(iconSizeDp * 0.56f))
                                }
                                if (phoneCfg.showHomeLabels) {
                                    Spacer(Modifier.height(2.dp))
                                    Box(
                                        Modifier.width(18.dp).height(3.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xB3FFFFFF)),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Miniature Dock + QSB
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    repeat(4) { idx ->
                        val (icon, tint) = sampleIcons[idx % sampleIcons.size]
                        val bg = if (phoneCfg.themedIcons) scheme.secondaryContainer else tint.copy(alpha = 0.9f)
                        val fg = if (phoneCfg.themedIcons) scheme.onSecondaryContainer else Color.White
                        Box(
                            modifier = Modifier.size(20.dp).clip(iconShape).background(bg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, null, tint = fg, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(scheme.surfaceContainerHigh.copy(alpha = 0.92f))
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Icon(Icons.Rounded.Search, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(11.dp))
                    Icon(Icons.Rounded.Mic, null, tint = scheme.primary, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

/**
 * Live 16:9 Android TV preview frame reflecting wallpaper, dim/blur, clock,
 * focused inverse pill, and Material You tile accents.
 */
@Composable
fun TvWallpaperStylePreview(
    wallpaperModel: Any?,
    dimAmount: Float,
    blurAmount: Float,
    modifier: Modifier = Modifier,
) {
    val previewCtx = androidx.compose.ui.platform.LocalContext.current
    val timeText = remember(previewCtx) { de.faserf.common.OsDateTimeFormat.formatTime(previewCtx, Date()) }
    val scheme = MaterialTheme.colorScheme
    val blurMod = if (blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur((blurAmount.coerceIn(0f, 1f) * 14f).dp)
    } else Modifier

    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerLowest)
            .border(2.dp, scheme.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(20.dp)),
    ) {
        if (wallpaperModel != null) {
            AsyncImage(
                model = wallpaperModel,
                contentDescription = "TV wallpaper preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurMod),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerLowest)),
                ),
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dimAmount.coerceIn(0f, 0.7f))))

        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(scheme.inverseSurface)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_preview_for_you), color = scheme.inverseOnSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_preview_apps), color = scheme.onSurface, fontSize = 11.sp)
                    }
                }
                Text(timeText, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                repeat(4) { idx ->
                    val focused = idx == 0
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (focused) scheme.primaryContainer.copy(alpha = 0.92f)
                                else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
                            )
                            .then(
                                if (focused) Modifier.border(2.dp, scheme.primary, RoundedCornerShape(12.dp))
                                else Modifier,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            listOf("Cinema", "Music", "Home", "Apps")[idx],
                            color = if (focused) scheme.onPrimaryContainer else scheme.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

private fun previewIconShape(shape: PhoneIconShape): Shape = when (shape) {
    PhoneIconShape.CIRCLE -> CircleShape
    PhoneIconShape.SQUIRCLE -> RoundedCornerShape(34)
    PhoneIconShape.ROUNDED_SQUARE -> RoundedCornerShape(24)
    PhoneIconShape.TEARDROP -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 50, bottomStartPercent = 14)
}
