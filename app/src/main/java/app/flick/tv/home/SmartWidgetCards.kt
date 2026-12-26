package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.SmartFeedCard
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun WidgetCardShell(
    accent: Color,
    isPhone: Boolean,
    isHero: Boolean = false,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val radius = if (isHero) 28.dp else 24.dp
    val shape = RoundedCornerShape(radius)
    val bgBrush = Brush.linearGradient(
        listOf(
            M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.68f),
            accent.copy(alpha = 0.14f),
        ),
    )
    val inner: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(if (isHero) 18.dp else 15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
            if (customizeBar != null) customizeBar()
        }
    }

    if (isPhone) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, M3ExpressiveTokens.GlassHairline, shape)
                .clickable(onClick = onClick),
        ) { inner() }
    } else {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f),
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = shape),
                focusedBorder = Border(BorderStroke(2.2.dp, M3Theme.colorScheme.onSurface), shape = shape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
            modifier = Modifier.fillMaxWidth(),
        ) { inner() }
    }
}

@Composable
internal fun WidgetBadgePill(label: String, icon: ImageVector, accent: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(13.dp))
        }
        Text(
            label,
            color = accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun WidgetActionChip(
    label: String,
    accent: Color,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.20f))
            .border(0.75.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = accent, modifier = Modifier.size(12.dp))
        Text(label, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
internal fun AtAGlanceHeroWidget(
    greeting: String,
    dateLabel: String,
    weatherCard: SmartFeedCard?,
    highlightCard: SmartFeedCard?,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = if (highlightCard?.id == "ha_alert") M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.AccentPrimary
    WidgetCardShell(accent = accent, isPhone = isPhone, isHero = true, onClick = onClick, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                WidgetBadgePill(stringResource(R.string.widget_at_a_glance_badge), Icons.Default.AutoAwesome, accent)
                Text(
                    greeting,
                    color = Color.White,
                    fontSize = if (isPhone) 22.sp else 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(dateLabel, color = M3Theme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1)
            }
            if (weatherCard != null) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(Icons.Default.WbSunny, null, tint = FaserfDarkColors.Warn, modifier = Modifier.size(22.dp))
                    Text(
                        weatherCard.title.substringBefore("•").trim().ifBlank { weatherCard.title },
                        color = Color.White,
                        fontSize = if (isPhone) 24.sp else 28.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
        if (highlightCard != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.33f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(highlightCard.badge, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(highlightCard.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun WeatherSmartWidget(
    weatherCard: SmartFeedCard?,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentPrimary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onClick, customizeBar = customizeBar) {
        WidgetBadgePill(stringResource(R.string.widget_weather_badge), Icons.Default.WbSunny, accent)
        Text(
            weatherCard?.title ?: stringResource(R.string.widget_weather_empty_title),
            color = Color.White,
            fontSize = if (isPhone) 20.sp else 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            weatherCard?.subtitle ?: stringResource(R.string.widget_weather_empty_subtitle),
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = 12.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CalendarSmartWidget(
    calCard: SmartFeedCard?,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3Theme.colorScheme.tertiary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onClick, customizeBar = customizeBar) {
        WidgetBadgePill(stringResource(R.string.widget_calendar_badge), Icons.Default.CalendarMonth, accent)
        Text(
            calCard?.title ?: stringResource(R.string.widget_calendar_empty_title),
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            calCard?.subtitle ?: stringResource(R.string.widget_calendar_empty_subtitle),
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = 12.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun HomeControlsWidget(
    alertCard: SmartFeedCard?,
    lightsCard: SmartFeedCard?,
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val hasAlert = alertCard != null
    val accent = if (hasAlert) M3ExpressiveTokens.AccentDanger else FaserfDarkColors.Ok
    val badge = stringResource(if (hasAlert) R.string.widget_home_badge_alert else R.string.widget_home_badge_calm)
    val title = alertCard?.title ?: lightsCard?.title ?: stringResource(R.string.widget_home_calm_title)
    val subtitle = alertCard?.subtitle ?: lightsCard?.subtitle ?: stringResource(R.string.widget_home_calm_subtitle)

    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenHa, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(badge, Icons.Default.NotificationsActive, accent)
            WidgetActionChip(
                label = stringResource(if (hasAlert) R.string.widget_home_snooze else R.string.widget_home_open),
                accent = accent,
                onClick = {
                    if (hasAlert && alertCard.target.isNotBlank()) onSnoozeAlert(alertCard.target)
                    else onOpenHa()
                },
            )
        }
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun MediaSmartWidget(
    nowPlaying: DreamNowPlayingSnapshot?,
    mediaCard: SmartFeedCard?,
    isPhone: Boolean,
    onOpenMedia: () -> Unit,
    onToggleMedia: () -> Unit,
    onNextMedia: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentTertiary
    val title = nowPlaying?.title?.takeIf { it.isNotBlank() }
        ?: mediaCard?.title
        ?: stringResource(R.string.widget_media_idle_title)
    val subtitle = nowPlaying?.artist?.takeIf { it.isNotBlank() }
        ?: mediaCard?.subtitle
        ?: stringResource(R.string.widget_media_idle_subtitle)

    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenMedia, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill(stringResource(R.string.widget_media_badge), Icons.Default.MusicNote, accent)
            WidgetActionChip(stringResource(R.string.widget_media_open_hub), accent, Icons.Default.PlayArrow, onOpenMedia)
        }
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (nowPlaying != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WidgetActionChip(stringResource(R.string.widget_media_play_pause), accent, Icons.Default.PlayArrow, onToggleMedia)
                WidgetActionChip(stringResource(R.string.widget_media_next), accent, Icons.Default.SkipNext, onNextMedia)
            }
        }
    }
}

@Composable
internal fun QuickActionsWidget(
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenHermes: () -> Unit,
    customizeBar: (@Composable () -> Unit)?,
) {
    val accent = M3ExpressiveTokens.AccentSecondary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenHa, customizeBar = customizeBar) {
        WidgetBadgePill(stringResource(R.string.widget_actions_badge), Icons.Default.AutoAwesome, accent)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetActionChip(stringResource(R.string.widget_action_lights), FaserfDarkColors.Warn, Icons.Default.Lightbulb, onOpenHa)
            WidgetActionChip(stringResource(R.string.widget_action_media), M3ExpressiveTokens.AccentTertiary, Icons.Default.PlayArrow, onOpenMedia)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetActionChip(stringResource(R.string.widget_action_remote), M3ExpressiveTokens.AccentPrimary, Icons.Default.SettingsRemote, onOpenRemote)
            WidgetActionChip(stringResource(R.string.widget_action_hermes), accent, Icons.Default.AutoAwesome, onOpenHermes)
        }
    }
}

@Composable
internal fun WidgetCustomizeBar(
    isPinned: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onTogglePin: () -> Unit,
    onHide: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetActionChip(
            label = stringResource(if (isPinned) R.string.widget_unpin else R.string.widget_pin),
            accent = if (isPinned) FaserfDarkColors.Warn else M3ExpressiveTokens.OnSurfaceSubtle,
            icon = Icons.Default.PushPin,
            onClick = onTogglePin,
        )
        if (canMoveUp) WidgetActionChip(stringResource(R.string.widget_move_up), M3ExpressiveTokens.OnSurfaceSubtle, Icons.Default.ArrowUpward, onMoveUp)
        if (canMoveDown) WidgetActionChip(stringResource(R.string.widget_move_down), M3ExpressiveTokens.OnSurfaceSubtle, Icons.Default.ArrowDownward, onMoveDown)
        WidgetActionChip(stringResource(R.string.widget_hide), M3ExpressiveTokens.AccentDanger, Icons.Default.VisibilityOff, onHide)
    }
}
