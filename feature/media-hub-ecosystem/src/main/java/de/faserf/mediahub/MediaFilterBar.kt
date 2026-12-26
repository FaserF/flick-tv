package de.faserf.mediahub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
fun MediaFilterBar(
    selected: MediaFilter,
    onSelect: (MediaFilter) -> Unit,
    firstItemFocus: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.US
    val isGerman = activeLocale.language.equals("de", ignoreCase = true)
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        itemsIndexed(MediaFilter.entries, key = { _, f -> f.name }) { idx, filter ->
            val isActive = filter == selected
            val icon = when (filter) {
                MediaFilter.ALL -> Icons.Default.GridView
                MediaFilter.MOVIES -> Icons.Default.Movie
                MediaFilter.SERIES -> Icons.Default.Tv
                MediaFilter.LIVE_TV -> Icons.Default.LiveTv
            }
            Surface(
                onClick = { onSelect(filter) },
                modifier = if (idx == 0 && firstItemFocus != null) Modifier.focusRequester(firstItemFocus) else Modifier,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isActive) Color.White else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f),
                    contentColor = if (isActive) M3ExpressiveTokens.SurfaceBase else FaserfDarkColors.Text,
                    focusedContainerColor = Color.White,
                    focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(
                        BorderStroke(1.dp, if (isActive) Color.White else Color.White.copy(alpha = 0.20f)),
                        shape = RoundedCornerShape(999.dp),
                    ),
                    focusedBorder = Border(BorderStroke(2.dp, M3ExpressiveTokens.AccentPrimary), shape = RoundedCornerShape(999.dp)),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(
                        if (isGerman) filter.labelDe else filter.labelEn,
                        fontSize = 12.5.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}
