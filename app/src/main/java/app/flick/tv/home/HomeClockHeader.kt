package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * Prominent top-left clock header with subtle drop shadow, minute-aligned ticking,
 * and OS-formatted date + optional weather line directly underneath.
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
        Shadow(color = Color(0xBB000000), offset = Offset(0f, 2f), blurRadius = 10f)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            text = timeText,
            style = TextStyle(
                color = Color.White,
                fontSize = 38.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                fontFeatureSettings = "tnum",
                shadow = shadow,
            ),
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = dateText,
                style = TextStyle(
                    color = Color(0xD9E2E8F0),
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = shadow,
                ),
                maxLines = 1,
            )
            if (showWeather && weather != null) {
                Text("•", color = Color(0x9994A3B8), fontSize = 10.sp)
                Icon(
                    imageVector = weather.icon,
                    contentDescription = weather.condition.label,
                    tint = Color(0xD9E2E8F0),
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "${weather.temperature}°",
                    style = TextStyle(
                        color = Color(0xD9E2E8F0),
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = shadow,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}
