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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Prominent top-left clock header with subtle drop shadow, minute-aligned ticking,
 * and compact date + optional weather line directly underneath.
 */
@Composable
fun HomeClockHeader(
    clock24: Boolean = true,
    showWeather: Boolean = true,
    weather: WeatherReading? = null,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val locale = LocalConfiguration.current.locales[0]
    val timeFormatter = remember(clock24, locale) {
        DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", locale)
    }
    val dateFormatter = remember(locale) {
        DateTimeFormatter.ofPattern("EEE, d. MMM", locale)
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }

    val shadow = remember {
        Shadow(color = Color(0x99000000), offset = Offset(0f, 2f), blurRadius = 8f)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy((-2).dp),
    ) {
        Text(
            text = now.format(timeFormatter),
            style = TextStyle(
                color = Color.White,
                fontSize = 34.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
                shadow = shadow,
            ),
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = now.format(dateFormatter),
                style = TextStyle(
                    color = Color(0xE0E2E8F0),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = shadow,
                ),
                maxLines = 1,
            )
            if (showWeather && weather != null) {
                Text("•", color = Color(0xAA94A3B8), fontSize = 11.sp)
                Icon(
                    imageVector = weather.icon,
                    contentDescription = weather.condition.label,
                    tint = Color(0xE0E2E8F0),
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "${weather.temperature}°",
                    style = TextStyle(
                        color = Color(0xE0E2E8F0),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = shadow,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}
