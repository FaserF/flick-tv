// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitDirectionGroup
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitSeverity

internal val BoardBgBrush = Brush.verticalGradient(
    listOf(Color(0xFF090F1D), Color(0xFF0F182B), Color(0xFF080D18)),
)
internal val GlassCardShape = RoundedCornerShape(18.dp)
internal val PillShape = RoundedCornerShape(999.dp)
internal val ColorOnTime = Color(0xFF34D399)
internal val ColorMinor = Color(0xFFFBBF24)
internal val ColorMajor = Color(0xFFFA233B)
internal val ColorCyan = Color(0xFF38BDF8)
internal val ColorMuted = Color(0xFF94A3B8)

private const val TAG = "DbfDepartures"

@Composable
internal fun BoardHeader(
    station: String,
    count: Int,
    walkMinutes: Int,
    distanceMeters: Int?,
    german: Boolean,
    onCast: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = station,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        count == 0 -> if (german) "Live-Abfahrtstafel" else "Live departures board"
                        german -> "$count Live-Abfahrten"
                        else -> "$count live departures"
                    },
                    color = ColorCyan.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                GlassPill(
                    text = if (german) "$walkMinutes Min." else "$walkMinutes min walk",
                    fg = Color.White.copy(alpha = 0.82f),
                    bg = Color.White.copy(alpha = 0.10f),
                )
                distanceMeters?.takeIf { it > 0 }?.let { meters ->
                    val label = if (meters >= 1000) String.format(java.util.Locale.ROOT, "%.1f km", meters / 1000.0) else "$meters m"
                    GlassPill(
                        text = label,
                        fg = ColorCyan,
                        bg = ColorCyan.copy(alpha = 0.16f),
                    )
                }
            }
        }
        IconButton(onClick = onCast) {
            Icon(Icons.Rounded.Cast, contentDescription = "Cast departures board", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun DirectionGroupHeader(group: TransitDirectionGroup, german: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.LocationOn,
            contentDescription = null,
            tint = ColorCyan,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = group.directionLabel,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (group.platformHint.isNotBlank()) {
            GlassPill(
                text = if (german) "Gleis ${group.platformHint}" else "Platform ${group.platformHint}",
                fg = ColorCyan,
                bg = ColorCyan.copy(alpha = 0.14f),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DepartureGlassCard(
    dep: DbfDeparture,
    walkMinutes: Int,
    german: Boolean,
) {
    val transitDep = remember(dep) { dep.toTransitDeparture() }
    val summary = remember(transitDep, german) {
        TransitDepartureFormatter.formatDeparture(transitDep, TransitDensity.FULL_BOARD, german)
    }
    val walkAdvice = remember(transitDep, walkMinutes, german) {
        TransitLocationResolver.computeWalkAdvice(transitDep, walkMinutes, german)
    }
    val accent = when (summary.severity) {
        TransitSeverity.ON_TIME -> ColorOnTime
        TransitSeverity.MINOR_DELAY -> ColorMinor
        TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> ColorMajor
    }
    val statusText = when {
        dep.isCancelled -> if (german) "Ausfall" else "Cancelled"
        dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes} min"
        else -> if (german) "Pünktlich" else "On time"
    }
    val borderColor = when {
        summary.severity == TransitSeverity.CANCELLED || summary.severity == TransitSeverity.MAJOR_DELAY ->
            accent.copy(alpha = 0.45f)
        dep.platformChanged -> ColorMinor.copy(alpha = 0.45f)
        else -> Color.White.copy(alpha = 0.12f)
    }
    val cardAlpha = if (walkAdvice.reachability == TransitReachability.UNREACHABLE) 0.55f else 1f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(cardAlpha)
            .clip(GlassCardShape)
            .background(Color.White.copy(alpha = 0.06f), GlassCardShape)
            .border(1.dp, borderColor, GlassCardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassPill(
                text = dep.train.ifBlank { "?" },
                fg = Color.White,
                bg = Color.White.copy(alpha = 0.14f),
                fontWeight = FontWeight.Bold,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = dep.destination,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val viaStops = dep.via.map(String::trim).filter(String::isNotEmpty).take(4)
                if (viaStops.isNotEmpty()) {
                    Text(
                        text = (if (german) "über " else "via ") + viaStops.joinToString(" · "),
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = dep.scheduledDeparture.ifBlank { dep.scheduledArrival },
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                GlassPill(text = statusText, fg = accent, bg = accent.copy(alpha = 0.18f), fontWeight = FontWeight.Bold)
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (summary.platformLabel.isNotBlank()) {
                val platAccent = if (dep.platformChanged) ColorMinor else Color.White.copy(alpha = 0.8f)
                val platBg = if (dep.platformChanged) ColorMinor.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f)
                GlassPill(text = summary.platformLabel, fg = platAccent, bg = platBg)
            }
            dep.minutesUntilDeparture?.takeIf { it >= 0 }?.let { mins ->
                GlassPill(text = "in $mins min", fg = ColorCyan, bg = ColorCyan.copy(alpha = 0.14f))
            }
            if (walkAdvice.label.isNotBlank() && !(dep.isCancelled && walkAdvice.reachability == TransitReachability.UNREACHABLE)) {
                val (walkFg, walkBg) = when (walkAdvice.reachability) {
                    TransitReachability.LEAVE_IN_X -> ColorOnTime to ColorOnTime.copy(alpha = 0.16f)
                    TransitReachability.LEAVE_NOW -> {
                        val c = if ((walkAdvice.leaveInMinutes ?: 0) <= 0) ColorMajor else ColorMinor
                        c to c.copy(alpha = 0.20f)
                    }
                    TransitReachability.UNREACHABLE -> ColorMuted to Color.White.copy(alpha = 0.08f)
                    TransitReachability.UNKNOWN -> ColorMuted to Color.White.copy(alpha = 0.08f)
                }
                Row(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(walkBg, PillShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, contentDescription = null, tint = walkFg, modifier = Modifier.size(12.dp))
                    Text(
                        text = walkAdvice.label,
                        color = walkFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            dep.occupancy.trim().takeIf(String::isNotEmpty)?.let { occ ->
                val occLabel = if (german) "Auslastung: $occ" else "Occupancy: $occ"
                GlassPill(text = occLabel, fg = Color.White.copy(alpha = 0.78f), bg = Color.White.copy(alpha = 0.08f))
            }
        }

        summary.disruptionNote?.let { note ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(text = note, color = accent, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun GlassPill(text: String, fg: Color, bg: Color, fontWeight: FontWeight = FontWeight.Medium) {
    Text(
        text = text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(PillShape).background(bg, PillShape).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

internal fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal fun resolveLastKnownLocation(context: Context): Location? {
    if (!hasLocationPermission(context)) return null
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER,
    )
    var best: Location? = null
    for (provider in providers) {
        try {
            val loc = manager.getLastKnownLocation(provider) ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        } catch (e: SecurityException) {
            Log.d(TAG, "Location permission denied for provider $provider: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.d(TAG, "Location provider unavailable ($provider): ${e.message}")
        }
    }
    return best
}
