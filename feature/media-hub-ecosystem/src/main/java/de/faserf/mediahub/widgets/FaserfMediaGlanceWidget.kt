package de.faserf.mediahub.widgets

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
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
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.M3ExpressiveTokens

/**
 * Resizable M3-inspired Glance Home AppWidget wired to live [NowPlayingDreamBus] state.
 */
class FaserfMediaGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = NowPlayingDreamBus.state.value
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val badge = if (snap?.isPlaying == true) "NOW PLAYING" else "MEDIA HUB"
        val title = snap?.title?.takeIf { it.isNotBlank() } ?: "Ready to play"
        val subtitle = snap?.artist?.takeIf { it.isNotBlank() } ?: "Tap to open Media Hub & Hermes"
        val glyph = if (snap?.isPlaying == true) "⏸" else "▶"
        val accent = M3ExpressiveTokens.AccentPrimary

        provideContent {
            val rootMod = GlanceModifier
                .fillMaxSize()
                .background(Color(0xE60B1221))
                .cornerRadius(24.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .let { mod ->
                    if (launchIntent != null) mod.clickable(actionStartActivity(launchIntent)) else mod
                }
            Row(
                modifier = rootMod,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = badge,
                        style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = title,
                        style = TextStyle(color = ColorProvider(Color(0xFFF8FAFC)), fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = subtitle,
                        style = TextStyle(color = ColorProvider(M3ExpressiveTokens.OnSurfaceMuted), fontSize = 12.sp),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.width(12.dp))
                Box(
                    modifier = GlanceModifier
                        .size(40.dp)
                        .background(accent.copy(alpha = 0.22f))
                        .cornerRadius(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = glyph,
                        style = TextStyle(color = ColorProvider(Color.White), fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }
}

class FaserfMediaGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FaserfMediaGlanceWidget()
}
