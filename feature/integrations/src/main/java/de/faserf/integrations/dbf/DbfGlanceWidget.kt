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
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.EcosystemConfigStore
import de.faserf.feature.integrations.R
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitSeverity
import de.faserf.integration.transit.TransitWalkAdvice

class DbfGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val cfg = EcosystemConfigStore.get(context).current
        val german = context.resources.configuration.locales[0]?.language == "de"
        val entries = TransitLocationResolver.parseStationConfigs(cfg.dbfFavoriteStations, cfg.dbfWalkTimeMinutes)
        val activeEntry = entries.firstOrNull()
        val station = activeEntry?.name.orEmpty()
        val walkMinutes = activeEntry?.walkMinutes ?: cfg.dbfWalkTimeMinutes.coerceIn(1, 45)
        val board = if (station.isNotBlank()) {
            DbfApiClient(baseUrlProvider = { cfg.dbfBaseUrl }).fetchDepartures(station, limit = 6).getOrNull()
        } else {
            null
        }
        val pickedDeps = pickWidgetDepartures(board?.departures.orEmpty(), walkMinutes, german, maxCount = 3)
        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Color(0xEB0B1221))
                    .cornerRadius(22.dp)
                    .padding(14.dp),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = station.ifBlank { context.getString(R.string.int_dbf_title) }.uppercase(),
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF38BDF8)),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Text(
                        text = if (pickedDeps.isNotEmpty()) "LIVE" else "DBF",
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF94A3B8)),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.height(6.dp))
                if (pickedDeps.isEmpty()) {
                    Text(
                        text = context.getString(R.string.int_dbf_no_departures),
                        style = TextStyle(color = ColorProvider(Color(0xFFCBD5E1)), fontSize = 12.sp),
                        maxLines = 1,
                    )
                } else {
                    pickedDeps.forEachIndexed { idx, dep ->
                        val transitDep = dep.toTransitDeparture()
                        val summary = TransitDepartureFormatter.formatDeparture(
                            transitDep,
                            TransitDensity.WIDGET_ROW,
                            german,
                        )
                        val walkAdvice = TransitLocationResolver.computeWalkAdvice(transitDep, walkMinutes, german)
                        val walkLabel = compactWalkLabel(walkAdvice, dep.isCancelled, german)
                        val accent = severityColor(summary.severity)
                        val walkColor = reachabilityColor(walkAdvice.reachability)
                        val metaLine = summary.disruptionNote?.let { note ->
                            summary.subtitle.removeSuffix(" · $note").removeSuffix(note).trimEnd(' ', '·')
                        } ?: summary.subtitle
                        if (idx > 0) Spacer(GlanceModifier.height(6.dp))
                        Column(modifier = GlanceModifier.fillMaxWidth()) {
                            Row(
                                modifier = GlanceModifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = summary.headline,
                                    style = TextStyle(
                                        color = ColorProvider(Color(0xFFF8FAFC)),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                    modifier = GlanceModifier.defaultWeight(),
                                )
                                if (walkLabel.isNotBlank()) {
                                    Spacer(GlanceModifier.width(4.dp))
                                    Box(
                                        modifier = GlanceModifier
                                            .background(walkColor.copy(alpha = 0.20f))
                                            .cornerRadius(6.dp)
                                            .padding(horizontal = 5.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = walkLabel,
                                            style = TextStyle(
                                                color = ColorProvider(walkColor),
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Spacer(GlanceModifier.width(4.dp))
                                Box(
                                    modifier = GlanceModifier
                                        .background(accent.copy(alpha = 0.20f))
                                        .cornerRadius(6.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = summary.badge,
                                        style = TextStyle(
                                            color = ColorProvider(accent),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = TextStyle(color = ColorProvider(Color(0xFF94A3B8)), fontSize = 10.sp),
                                    maxLines = 1,
                                )
                            }
                            summary.disruptionNote?.let { note ->
                                Text(
                                    text = note,
                                    style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pickWidgetDepartures(
        departures: List<DbfDeparture>,
        walkMinutes: Int,
        german: Boolean,
        maxCount: Int = 3,
    ): List<DbfDeparture> {
        if (departures.size <= maxCount) return departures
        val transitDeps = departures.map(DbfDeparture::toTransitDeparture)
        val indexQueues = HashMap<TransitDeparture, ArrayDeque<Int>>()
        transitDeps.forEachIndexed { idx, td -> indexQueues.getOrPut(td) { ArrayDeque() }.addLast(idx) }
        val pickedIndices = LinkedHashSet<Int>()
        val groups = TransitLocationResolver.groupByDirection(transitDeps, german)
        for (group in groups) {
            if (pickedIndices.size >= maxCount) break
            for (td in group.departures) {
                val idx = indexQueues[td]?.firstOrNull { it !in pickedIndices } ?: continue
                if (TransitLocationResolver.computeWalkAdvice(td, walkMinutes, german).reachability != TransitReachability.UNREACHABLE) {
                    pickedIndices.add(idx)
                    break
                }
            }
        }
        for (i in departures.indices) {
            if (pickedIndices.size >= maxCount) break
            if (i in pickedIndices) continue
            if (TransitLocationResolver.computeWalkAdvice(transitDeps[i], walkMinutes, german).reachability != TransitReachability.UNREACHABLE) {
                pickedIndices.add(i)
            }
        }
        for (i in departures.indices) {
            if (pickedIndices.size >= maxCount) break
            pickedIndices.add(i)
        }
        return pickedIndices.sorted().map(departures::get)
    }

    private fun compactWalkLabel(advice: TransitWalkAdvice, isCancelled: Boolean, german: Boolean): String = when {
        isCancelled -> ""
        advice.reachability == TransitReachability.LEAVE_NOW -> if (german) "Jetzt los!" else "Leave now!"
        advice.reachability == TransitReachability.LEAVE_IN_X -> {
            val mins = advice.leaveInMinutes ?: return ""
            if (german) "In $mins Min." else "In $mins min"
        }
        advice.reachability == TransitReachability.UNREACHABLE -> if (german) "Zu spät" else "Unreach."
        else -> ""
    }

    private fun reachabilityColor(reachability: TransitReachability): Color = when (reachability) {
        TransitReachability.LEAVE_IN_X -> Color(0xFF34D399)
        TransitReachability.LEAVE_NOW -> Color(0xFFFBBF24)
        TransitReachability.UNREACHABLE, TransitReachability.UNKNOWN -> Color(0xFF94A3B8)
    }

    private fun severityColor(severity: TransitSeverity): Color = when (severity) {
        TransitSeverity.ON_TIME -> Color(0xFF34D399)
        TransitSeverity.MINOR_DELAY -> Color(0xFFFBBF24)
        TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> Color(0xFFFA233B)
    }
}

class DbfGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DbfGlanceWidget()
}
