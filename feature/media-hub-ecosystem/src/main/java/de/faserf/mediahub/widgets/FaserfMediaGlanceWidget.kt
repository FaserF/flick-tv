package de.faserf.mediahub.widgets

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

/**
 * Resizable Glance Home AppWidget exposing Media Hub Now Playing & Hermes quick launch.
 */
class FaserfMediaGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Color(0xFF0B1120))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = "FaserF Media Hub",
                        style = TextStyle(color = ColorProvider(Color(0xFFF8FAFC)), fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "Tap to resume music or ask Hermes",
                        style = TextStyle(color = ColorProvider(Color(0xFF94A3B8))),
                    )
                }
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    text = "▶",
                    style = TextStyle(color = ColorProvider(Color(0xFF38BDF8)), fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

class FaserfMediaGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FaserfMediaGlanceWidget()
}
