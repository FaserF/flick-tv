// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.plugin.PluginSearchHit

/** Compact row list rendering live plugin search hits inside [PhoneUniversalSearchDrawer]. */
@Composable
internal fun PhonePluginSearchHitsList(
    hits: List<PluginSearchHit>,
    onOpenHit: (PluginSearchHit) -> Unit,
) {
    hits.forEach { hit ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x440F172A))
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
                .clickable { onOpenHit(hit) }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = Color(0xFF7DD3FC), modifier = Modifier.size(17.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(hit.title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                hit.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(hit.pluginSlug, color = Color(0xFF7DD3FC), fontSize = 10.sp)
        }
    }
}
