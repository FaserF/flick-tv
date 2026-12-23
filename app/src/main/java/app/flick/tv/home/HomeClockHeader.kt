package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.OsDateTimeFormat
import kotlinx.coroutines.delay
import java.util.Date

/**
 * Flush, high-contrast Google TV Glass Clock Pill aligned vertically with the top tab bar.
 * Always stays bright & legible from across the room (never dimmed when idle).
 */
@Composable
fun HomeClockHeader(
    clock24: Boolean = true,
    showWeather: Boolean = true,
    weather: WeatherReading? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var now by remember { mutableStateOf(Date()) }
    val timeText = remember(now, configuration, clock24) {
        OsDateTimeFormat.formatTime(context, now)
    }
    val dateText = remember(now, configuration) {
        OsDateTimeFormat.formatShortDate(context, now)
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }

    val shadow = remember {
        Shadow(color = Color(0xCC000000), offset = Offset(0f, 1.5f), blurRadius = 8f)
    }

    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0x700B1221))
            .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(999.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            horizontalAlignment = horizontalAlignment,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = dateText,
                style = TextStyle(
                    color = Color(0xFFE2E8F0),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    shadow = shadow,
                ),
                maxLines = 1,
            )
            if (showWeather && weather != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = weather.icon,
                        contentDescription = weather.condition.label,
                        tint = Color(0xFF93C5FD),
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "${weather.temperature}°C",
                        style = TextStyle(
                            color = Color(0xFF93C5FD),
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium,
                            shadow = shadow,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(24.dp)
                .background(Color(0x33FFFFFF)),
        )
        Text(
            text = timeText,
            style = TextStyle(
                color = Color.White,
                fontSize = 28.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                fontFeatureSettings = "tnum",
                shadow = shadow,
            ),
            maxLines = 1,
        )
    }
}
