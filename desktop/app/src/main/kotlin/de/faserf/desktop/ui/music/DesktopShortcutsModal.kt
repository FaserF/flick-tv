package de.faserf.desktop.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.i18n.tr

@Composable
fun DesktopShortcutsModal(open: Boolean, onClose: () -> Unit) {
    if (!open) return
    val shortcuts = listOf(
        "Space" to "Play / Pause",
        "Left / Right" to "Seek -10s / +30s",
        "N / P" to "Next / Previous track",
        "M" to "Mute / Unmute",
        "F" to "Toggle Fullscreen",
        "?" to "Keyboard Shortcuts",
    )
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xAA000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 380.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF14141F)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr("desk_shortcuts_title"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            shortcuts.forEach { (key, desc) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(desc, color = Color(0xFFD1D5DB), fontSize = 12.sp)
                    Text(key, color = Color(0xFF34D399), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Button(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text(tr("desk_close")) }
        }
    }
}
