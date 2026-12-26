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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.OsDateTimeFormat
import kotlinx.coroutines.delay
import java.util.Date
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Borderless, Apple-TV / Projectivy-style large clock (46.sp Bold) with compact
 * date + weather aligned cleanly to its left. Always renders at full 1.0f contrast.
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
        val locale = configuration.locales.get(0) ?: java.util.Locale.ENGLISH
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMM")
        java.text.SimpleDateFormat(pattern, locale).format(now)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Date()
                val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
                delay(delayMs)
            }
        }
    }

    val shadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.80f), offset = Offset(0f, 2f), blurRadius = 12f)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            horizontalAlignment = horizontalAlignment,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = dateText,
                style = TextStyle(
                    color = FaserfDarkColors.Text,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = shadow,
                ),
                maxLines = 1,
            )
            if (showWeather && weather != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = weather.icon,
                        contentDescription = weather.condition.label,
                        tint = M3Theme.colorScheme.primary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "${weather.temperature}°C",
                        style = TextStyle(
                            color = M3Theme.colorScheme.primary,
                            fontSize = 11.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            shadow = shadow,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = timeText,
            style = TextStyle(
                color = Color.White,
                fontSize = 40.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.0).sp,
                fontFeatureSettings = "tnum",
                shadow = shadow,
            ),
            maxLines = 1,
        )
    }
}
