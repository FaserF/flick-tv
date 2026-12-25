// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Calendar

/**
 * Top Liquid-Glass command bar for the Discover+ Minus-One Hub:
 * Greeting + Search pill (Search, Voice, Lens) + AI quick-prompt + Studio customize trigger.
 */
@Composable
internal fun DiscoverTopCommandBar(
    german: Boolean,
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    onLens: () -> Unit,
    onAiPrompt: () -> Unit,
    onOpenStudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val greeting = remember(german) {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> if (german) "Guten Morgen" else "Good morning"
            in 12..17 -> if (german) "Schönen Nachmittag" else "Good afternoon"
            in 18..22 -> if (german) "Guten Abend" else "Good evening"
            else -> if (german) "Gute Nacht" else "Late night"
        }
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Discover+",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = onAiPrompt,
                    shape = CircleShape,
                    color = cs.primaryContainer.copy(alpha = 0.78f),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = if (german) "KI fragen" else "Ask AI",
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Surface(
                    onClick = onOpenStudio,
                    shape = RoundedCornerShape(999.dp),
                    color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Tune, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (german) "Studio" else "Studio",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                    }
                }
            }
        }

        Surface(
            onClick = onSearch,
            shape = RoundedCornerShape(999.dp),
            color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.32f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.7f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Search, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = if (german) "Google, Web & Apps durchsuchen…" else "Search Google, web & apps…",
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onVoice, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Mic, contentDescription = "Voice search", tint = cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onLens, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.CenterFocusWeak, contentDescription = "Google Lens", tint = cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}
