// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.smartspace.PackageDeliveryStatus
import de.faserf.common.intelligence.FinanceQuote
import java.util.Locale

/**
 * Combined Finance Watchlist (Stocks/ETF/Crypto + mini sparklines) and Package/Delivery tracker.
 */
@Composable
internal fun DiscoverFinanceTransitPackagesCard(
    quotes: List<FinanceQuote>,
    packages: List<PackageDeliveryStatus>,
    german: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    if (quotes.isEmpty() && packages.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (packages.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.LocalShipping, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        Text(if (german) "Pakete & Lieferungen" else "Packages & Deliveries", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    packages.forEach { pkg ->
                        Column {
                            Text(pkg.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (pkg.detail.isNotBlank()) Text(pkg.detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (quotes.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.ShowChart, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        Text(if (german) "Watchlist" else "Watchlist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    quotes.forEach { q ->
                        val positive = q.changePercent >= 0.0
                        val trendColor = if (positive) Color(0xFF34D399) else Color(0xFFF87171)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(q.symbol, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = cs.onSurface)
                                Text(q.name, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (q.sparkline.size >= 2) {
                                MiniSparkline(points = q.sparkline, color = trendColor, modifier = Modifier.width(56.dp).height(24.dp))
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "${"%.2f".format(Locale.US, q.price)} ${q.currency}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                                Text(
                                    text = "${if (positive) "+" else ""}${"%.2f".format(Locale.US, q.changePercent)}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = trendColor,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSparkline(points: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val minV = points.minOrNull() ?: return@Canvas
        val maxV = points.maxOrNull() ?: return@Canvas
        val span = (maxV - minV).takeIf { it > 0.0 } ?: 1.0
        val path = Path()
        points.forEachIndexed { idx, value ->
            val x = (idx.toFloat() / (points.lastIndex.coerceAtLeast(1))) * size.width
            val y = size.height - (((value - minV) / span).toFloat() * size.height)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = color, style = Stroke(width = 3f))
        val lastY = size.height - (((points.last() - minV) / span).toFloat() * size.height)
        drawCircle(color = color, radius = 4f, center = Offset(size.width, lastY))
    }
}
