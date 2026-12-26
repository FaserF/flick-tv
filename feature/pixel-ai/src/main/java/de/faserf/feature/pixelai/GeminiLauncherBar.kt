// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction

/**
 * Pixel-style search & Gemini bar with 1-tap Official Gemini Home, Voice, Live, and Lens chips.
 */
@Composable
fun GeminiLauncherBar(
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f))
            .clickable { onOpenSearch() }
            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(R.string.pai_search_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
        )
        IconButton(onClick = { GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE) }) {
            Icon(
                Icons.Rounded.Mic,
                contentDescription = stringResource(R.string.pai_gemini_voice),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = { GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE) }) {
            Icon(
                Icons.Rounded.GraphicEq,
                contentDescription = stringResource(R.string.pai_gemini_live),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(onClick = { GeminiAppBridge.launch(context, GeminiLaunchAction.CAMERA_LENS) }) {
            Icon(
                Icons.Rounded.CameraAlt,
                contentDescription = stringResource(R.string.pai_gemini_camera),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
