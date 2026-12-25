// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.NowPlayingDreamBus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resizable M3-inspired Glance Home AppWidget wired to live [NowPlayingDreamBus] state,
 * album artwork loading, real Prev/Play-Pause/Next [ActionCallback] controls, and [refreshAll].
 */
class FaserfMediaGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = NowPlayingDreamBus.state.value
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val badge = if (snap?.isPlaying == true) "NOW PLAYING" else "MEDIA HUB"
        val title = snap?.title?.takeIf { it.isNotBlank() } ?: "Ready to play"
        val subtitle = snap?.artist?.takeIf { it.isNotBlank() } ?: "Tap to open Media Hub"
        val glyph = if (snap?.isPlaying == true) "⏸" else "▶"
        val accent = M3ExpressiveTokens.AccentPrimary
        val artBitmap = loadArtworkBitmap(context, snap?.artworkUrl.orEmpty())

        provideContent {
            val rootMod = GlanceModifier
                .fillMaxSize()
                .background(FaserfDarkColors.Surface)
                .cornerRadius(24.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .let { mod ->
                    if (launchIntent != null) mod.clickable(actionStartActivity(launchIntent)) else mod
                }
            Row(modifier = rootMod, verticalAlignment = Alignment.CenterVertically) {
                if (artBitmap != null) {
                    Image(
                        provider = ImageProvider(artBitmap),
                        contentDescription = title,
                        modifier = GlanceModifier.size(48.dp).cornerRadius(12.dp),
                    )
                    Spacer(GlanceModifier.width(10.dp))
                }
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = badge,
                        style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = title,
                        style = TextStyle(color = ColorProvider(FaserfDarkColors.Text), fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = subtitle,
                        style = TextStyle(color = ColorProvider(M3ExpressiveTokens.OnSurfaceMuted), fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.width(6.dp))
                WidgetTransportButton(glyph = "⏮", bg = FaserfDarkColors.Surface2, action = actionRunCallback<PrevTrackAction>())
                Spacer(GlanceModifier.width(6.dp))
                WidgetTransportButton(glyph = glyph, bg = accent.copy(alpha = 0.28f), action = actionRunCallback<TogglePlayPauseAction>())
                Spacer(GlanceModifier.width(6.dp))
                WidgetTransportButton(glyph = "⏭", bg = FaserfDarkColors.Surface2, action = actionRunCallback<NextTrackAction>())
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun WidgetTransportButton(
        glyph: String,
        bg: Color,
        action: androidx.glance.action.Action,
    ) {
        Box(
            modifier = GlanceModifier
                .size(34.dp)
                .background(bg)
                .cornerRadius(17.dp)
                .clickable(action),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = glyph,
                style = TextStyle(color = ColorProvider(Color.White), fontSize = 13.sp, fontWeight = FontWeight.Bold),
            )
        }
    }

    private suspend fun loadArtworkBitmap(context: Context, artworkUrl: String): Bitmap? {
        val clean = artworkUrl.trim()
        if (clean.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(clean)
                    .size(160, 160)
                    .allowHardware(false)
                    .build()
                ((context.imageLoader.execute(req) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }.getOrNull()
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            runCatching { FaserfMediaGlanceWidget().updateAll(context.applicationContext) }
        }
    }
}

class TogglePlayPauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        FaserfPlaybackController.peekInstance()?.togglePlayPause()
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class NextTrackAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        FaserfPlaybackController.peekInstance()?.skipNext()
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class PrevTrackAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        FaserfPlaybackController.peekInstance()?.skipPrevious()
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class FaserfMediaGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FaserfMediaGlanceWidget()
}
