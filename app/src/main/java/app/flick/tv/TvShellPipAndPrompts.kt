// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.tv.material3.Text
import app.flick.tv.homeassistant.TvCameraPipAlert
import app.flick.tv.homeassistant.TvDoorbellCameraPipOverlay
import app.flick.tv.ui.components.ConfigureFeaturePromptDialog
import coil.compose.AsyncImage
import de.faserf.common.FaserfLogger
import de.faserf.common.FeatureAvailability
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tv.TvGraphicsCapabilityTier
import de.faserf.designsystem.tv.TvInAppPipHost
import de.faserf.designsystem.tv.TvInAppPipState
import de.faserf.designsystem.tv.TvPipCorner
import de.faserf.designsystem.tv.TvPipMode
import java.util.Locale

internal fun launchTvScreensaverOrSettings(context: Context) {
    val dreamIntent = Intent(Intent.ACTION_MAIN)
        .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(dreamIntent) }.onFailure {
        runCatching { context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { err -> FaserfLogger.w("TvShell", "Failed opening screensaver settings", err) }
    }
}

@Composable
internal fun TvShellCameraPipAndPrompt(
    activeCameraPip: TvCameraPipAlert?,
    tvPipMode: TvPipMode,
    cameraPipCorner: TvPipCorner,
    cameraPipPlaying: Boolean,
    tvTier: TvGraphicsCapabilityTier,
    configurePromptTarget: FeatureAvailability?,
    onOpenHomeCamera: (String) -> Unit,
    onToggleCameraPipPlaying: () -> Unit,
    onCycleCameraPipCorner: () -> Unit,
    onDismissCameraPip: () -> Unit,
    onRunCameraPipAction: (TvCameraPipAlert) -> Unit,
    onConfigureSection: (String) -> Unit,
    onHideUnavailable: () -> Unit,
    onDismissPrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (activeCameraPip != null && tvPipMode == TvPipMode.IN_APP_CORNER_DOCK) {
        TvInAppPipHost(
            state = TvInAppPipState(
                visible = true,
                corner = cameraPipCorner,
                isPlaying = cameraPipPlaying,
                title = activeCameraPip.title,
                subtitle = "HA Camera · Live",
            ),
            onExpand = { onOpenHomeCamera(activeCameraPip.cameraEntityId) },
            onTogglePlayPause = onToggleCameraPipPlaying,
            onCycleCorner = onCycleCameraPipCorner,
            onDismiss = onDismissCameraPip,
            tvTier = tvTier,
        ) {
            if (activeCameraPip.snapshotUrl.isNotBlank() && cameraPipPlaying) {
                AsyncImage(
                    model = activeCameraPip.snapshotUrl,
                    contentDescription = activeCameraPip.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(M3ExpressiveTokens.SurfaceBase), contentAlignment = Alignment.Center) {
                    Text(if (cameraPipPlaying) "LIVE" else "PAUSED", color = Color.White)
                }
            }
        }
    } else {
        TvDoorbellCameraPipOverlay(activeCameraPip, onDismissCameraPip, onOpenHomeCamera, onRunCameraPipAction, modifier = modifier)
    }

    configurePromptTarget?.let { target ->
        ConfigureFeaturePromptDialog(
            availability = target,
            isGerman = (androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true),
            isTv = true,
            onConfigureNow = onConfigureSection,
            onToggleHideUnavailable = onHideUnavailable,
            onDismiss = onDismissPrompt,
        )
    }
}
