package app.flick.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object DebugHudState {
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        _enabled.value = value
    }
}

@Composable
fun DebugHudOverlay(
    versionName: String,
    isTv: Boolean,
    serverUrl: String,
    playbackLabel: String,
    modifier: Modifier = Modifier,
) {
    val visible by DebugHudState.enabled.collectAsState()
    if (!visible) return
    val shortUrl = serverUrl.removePrefix("https://").removePrefix("http://").take(36)
    Box(modifier = modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopEnd) {
        Text(
            text = "v$versionName | tv=$isTv | $shortUrl | $playbackLabel",
            color = Color(0xFF1ED760),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xCC0A0A10))
                .border(1.dp, Color(0x661ED760), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
