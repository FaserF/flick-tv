// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.feature.pixelai.GeminiLauncherBar
import de.faserf.feature.pixelai.PixelAppSuggestionsRow
import de.faserf.feature.pixelai.PixelSmartSpaceBar

/**
 * Compact Pixel AI & Official Gemini strip composed from `:feature:pixel-ai`
 * (keeps `PixelPhoneShell.kt` lean and well below the 500-line ceiling).
 */
@Composable
internal fun PixelPhoneAiStrip(
    cfg: FaserfRuntimeConfig,
    dateLabel: String,
    excludedPackages: Set<String>,
    onOpenSearch: () -> Unit,
    onOpenSmartSpace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val badges = buildList {
        if (cfg.dbfFavoriteStations.isNotBlank()) add("DBF")
        if (cfg.shieldDnsDotHost.isNotBlank()) add("DoT")
        if (cfg.paperlessUrl.isNotBlank()) add("Paperless")
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixelSmartSpaceBar(
            headline = dateLabel,
            contextLines = emptyList(),
            badges = badges,
            preferLocal = cfg.pixelAiPreferLocal,
            omniRouteEnabled = cfg.omniRouteFallbackEnabled,
            omniRouteUrl = cfg.omniRouteUrl,
            omniRouteKey = cfg.omniRouteApiKey,
            onClick = onOpenSmartSpace,
        )
        PixelAppSuggestionsRow(
            uiSurface = "hotseat",
            maxCount = 5,
            excludedPackages = excludedPackages,
        )
        GeminiLauncherBar(onOpenSearch = onOpenSearch)
    }
}
