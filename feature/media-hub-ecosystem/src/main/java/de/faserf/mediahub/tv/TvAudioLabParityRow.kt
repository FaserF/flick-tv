package de.faserf.mediahub.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.clearPlaybackQueue
import de.faserf.mediahub.controller.setAbLoopPoint
import de.faserf.mediahub.controller.updateAudioLab
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.dpad.faserfFocus

/**
 * TV-friendly controls for Sleep Timer, A-B Loop, Vocal Suppression, Queue clear, and Look mode.
 */
@Composable
fun TvAudioLabParityRow(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        listOf(0, 15, 30, 45, 60).forEach { mins ->
            val sel = ui.sleepTimerMinutes == mins
            Text(
                if (mins == 0) "Sleep Off" else "${mins}m",
                color = if (sel) M3ExpressiveTokens.SurfaceBase else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .faserfFocus(RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (sel) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.setSleepTimerMinutes(mins) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        Text(
            if (ui.audioLab.vocalSuppress) "Vocal Cut: ON" else "Vocal Cut: OFF",
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier
                .faserfFocus(RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(if (ui.audioLab.vocalSuppress) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerHigh)
                .clickable { controller.updateAudioLab { it.copy(vocalSuppress = !it.vocalSuppress) } }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Text(
            "A-B Reset",
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = 12.sp,
            modifier = Modifier
                .faserfFocus(RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(M3ExpressiveTokens.SurfaceContainerHigh)
                .clickable { controller.setAbLoopPoint(clear = true) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Text(
            "Clear Queue",
            color = M3ExpressiveTokens.AccentDanger,
            fontSize = 12.sp,
            modifier = Modifier
                .faserfFocus(RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(M3ExpressiveTokens.AccentDanger.copy(alpha = 0.22f))
                .clickable { controller.clearPlaybackQueue() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
