// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.intelligence.CustomApiCardResult

/**
 * Renders user-configured REST/JSON status cards plus existing launcher plugin shelves.
 */
@Composable
internal fun DiscoverCustomApiCard(
    results: List<CustomApiCardResult>,
    pluginShelvesSlot: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (results.isNotEmpty()) {
            results.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { res ->
                        val accent = runCatching { Color(android.graphics.Color.parseColor(res.spec.accentHex)) }.getOrDefault(cs.primary)
                        Surface(
                            onClick = {
                                val target = res.spec.tapUrl.ifBlank { res.spec.url }
                                if (target.startsWith("http")) {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                            border = BorderStroke(1.dp, if (res.ok) accent.copy(alpha = 0.35f) else cs.error.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(res.spec.title, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(res.value.ifBlank { "—" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = if (res.ok) accent else cs.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (res.subtitle.isNotBlank()) {
                                    Text(res.subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }
        if (pluginShelvesSlot != null) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                pluginShelvesSlot()
            }
        }
    }
}
