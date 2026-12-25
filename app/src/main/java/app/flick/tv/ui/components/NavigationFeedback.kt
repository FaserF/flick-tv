package app.flick.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.platform.isNavigationFeedback
import de.faserf.settingsui.sound.LauncherSoundSurface
import de.faserf.settingsui.sound.SoundCue

internal val LocalNavigationFeedback = staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalLauncherSoundSurface = staticCompositionLocalOf { LauncherSoundSurface.LAUNCHER_HOME }

/** Install once per Compose window; focus restoration and nested panels stay silent. */
@Composable
internal fun Modifier.navigationFeedback(): Modifier {
    val play = LocalNavigationFeedback.current
    val surface = LocalLauncherSoundSurface.current
    val context = LocalContext.current
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (isNavigationFeedback(key.action, key.keyCode, key.repeatCount, key.isLongPress)) {
            play()
            if (surface.allowsLauncherSound) {
                LauncherSoundscapeHost.play(context, SoundCue.NAV_MOVE, surface)
            }
        }
        false
    }
}

