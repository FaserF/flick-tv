// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.EcosystemConfigStore
import de.faserf.feature.integrations.R

class DbfGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val cfg = EcosystemConfigStore.get(context).current
        val station = cfg.dbfFavoriteStations.split(",").map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val board = if (station.isNotBlank()) {
            DbfApiClient(baseUrlProvider = { cfg.dbfBaseUrl }).fetchDepartures(station, limit = 3).getOrNull()
        } else {
            null
        }
        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Color(0xE60B1221))
                    .cornerRadius(22.dp)
                    .padding(14.dp),
            ) {
                Text(
                    text = station.ifBlank { context.getString(R.string.int_dbf_title) }.uppercase(),
                    style = TextStyle(color = ColorProvider(Color(0xFF38BDF8)), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
                val deps = board?.departures.orEmpty()
                if (deps.isEmpty()) {
                    Text(
                        text = context.getString(R.string.int_dbf_no_departures),
                        style = TextStyle(color = ColorProvider(Color(0xFFCBD5E1)), fontSize = 12.sp),
                        maxLines = 1,
                    )
                } else {
                    deps.forEach { dep ->
                        val suffix = if (dep.isCancelled) "✕" else if (dep.effectiveDelayMinutes > 0) "+${dep.effectiveDelayMinutes}m" else ""
                        Text(
                            text = "${dep.scheduledDeparture} ${dep.train} ${dep.destination} $suffix".trim(),
                            style = TextStyle(color = ColorProvider(Color(0xFFF8FAFC)), fontSize = 12.sp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

class DbfGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DbfGlanceWidget()
}
