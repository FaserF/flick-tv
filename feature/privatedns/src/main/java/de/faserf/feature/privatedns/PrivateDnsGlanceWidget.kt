// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode

/** One-tap Glance AppWidget cycling Android Private DNS (Off -> Auto -> custom DoT providers). */
class PrivateDnsGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = PrivateDnsController.create(context).currentState()
        val accent = when (state.mode) {
            PrivateDnsMode.OFF -> Color(0xFF94A3B8)
            PrivateDnsMode.OPPORTUNISTIC -> Color(0xFF38BDF8)
            PrivateDnsMode.HOSTNAME -> Color(0xFF34D399)
        }
        provideContent {
            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Color(0xE60B1221))
                    .cornerRadius(22.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clickable(actionRunCallback<CyclePrivateDnsAction>()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = context.getString(R.string.pdns_title).uppercase(),
                        style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = state.displayLabel(),
                        style = TextStyle(color = ColorProvider(Color(0xFFF8FAFC)), fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

class CyclePrivateDnsAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        PrivateDnsTileController.create(context).toggleNext()
        PrivateDnsTileService.requestUpdate(context)
        PrivateDnsGlanceWidget().update(context, glanceId)
    }
}

class PrivateDnsGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PrivateDnsGlanceWidget()
}
