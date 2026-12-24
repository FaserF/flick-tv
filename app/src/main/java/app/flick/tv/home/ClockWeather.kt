package app.flick.tv.home

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import app.flick.tv.ui.theme.FlickColors
import app.flick.tv.ui.theme.TvLayout
import app.flick.tv.ui.theme.homeMetadataStyle
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

@Composable
internal fun ClockWeather(clock24: Boolean, showWeather: Boolean, weatherLocationSet: Boolean, weather: WeatherReading?, scale: Float,
    modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val effective24 = remember(configuration, clock24) {
        de.faserf.common.OsDateTimeFormat.is24Hour(context)
    }
    val dateFormatMode = de.faserf.common.OsDateTimeFormat.dateFormatMode(context)
    val timeFormat = remember(effective24, locale) {
        DateTimeFormatter.ofPattern(if (effective24) "HH:mm" else "h:mm a", locale)
    }
    val periodFormat = remember(locale) { DateTimeFormatter.ofPattern("a", locale) }
    val dateFormats = remember(locale, dateFormatMode) {
        when (dateFormatMode) {
            "dd.MM.yyyy" -> listOf(DateTimeFormatter.ofPattern("EEE, dd.MM.yyyy", locale), DateTimeFormatter.ofPattern("dd.MM.yyyy", locale))
            "yyyy-MM-dd" -> listOf(DateTimeFormatter.ofPattern("EEE, yyyy-MM-dd", locale), DateTimeFormatter.ofPattern("yyyy-MM-dd", locale))
            "MM/dd/yyyy" -> listOf(DateTimeFormatter.ofPattern("EEE, MM/dd/yyyy", locale), DateTimeFormatter.ofPattern("MM/dd/yyyy", locale))
            else -> listOf(
                DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale),
                DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale),
                DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "Md"), locale),
            )
        }
    }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val clockStyle = MaterialTheme.typography.headlineLarge.copy(
        fontSize = TvLayout.ClockFont * scale, lineHeight = TvLayout.ClockLineHeight * scale,
        fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum",
    )
    val timeLabel = now.format(timeFormat)
    val clockAlignment = rememberClockTextAlignment(clockStyle, timeFormat, timeLabel)
    val periodStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = (11 * scale).sp, lineHeight = (16 * scale).sp,
    )
    val metadataStyle = homeMetadataStyle(scale)
    fun textWidth(value: String, style: TextStyle) = textMeasurer.measure(value, style, maxLines = 1, softWrap = false).size.width
    val sampleDay = remember { LocalDateTime.of(2000, 1, 1, 0, 0) }
    val longestTime = sampleDay.withHour(if (effective24) 0 else 10).format(timeFormat)
    val periodWidths = if (effective24) emptyList() else listOf(0, 12).map { hour ->
        textWidth(sampleDay.withHour(hour).format(periodFormat), periodStyle)
    }
    val periodGap = with(density) { (5 * scale).dp.roundToPx() }
    val clockWidth = textWidth(longestTime, clockStyle) + if (effective24) 0 else periodGap + periodWidths.max()
    val blockWidth = with(density) { clockWidth.toDp() }
    val weatherVisible = showWeather && weatherLocationSet
    val temperature = weather?.let { "${it.temperature}°" }
    val iconSize = (14 * scale).dp
    val iconGap = (3 * scale).dp
    val metadataGap = (6 * scale).dp
    val weatherWidth = if (weatherVisible) {
        val numberWidth = textWidth(temperature ?: "-88°", metadataStyle)
        with(density) { numberWidth.toDp() } + iconSize + iconGap
    } else 0.dp
    val dateWidth = blockWidth - if (weatherVisible) weatherWidth + metadataGap else 0.dp
    val dateCandidates = dateFormats.map { now.format(it) }.distinct()
    val dateLabel = dateCandidates.firstOrNull { label ->
        with(density) { textWidth(label, metadataStyle).toDp() } <= dateWidth
    } ?: dateCandidates.last()
    val clockLineHeight = with(density) { (TvLayout.ClockLineHeight * scale).toDp() }
    val metadataHeight = with(density) { metadataStyle.lineHeight.toDp() }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = LocalDateTime.now()
                delay((60_000L - System.currentTimeMillis() % 60_000L).coerceAtLeast(1_000L))
            }
        }
    }
    // Width comes from a stable time template, never the date or a newly arrived weather reading.
    Column(modifier.width(blockWidth), horizontalAlignment = Alignment.End) {
        Row(Modifier.fillMaxWidth().height(clockLineHeight), horizontalArrangement = Arrangement.End) {
            Text(timeLabel, style = clockStyle, maxLines = 1, softWrap = false,
                modifier = Modifier.clockTextAlignment(clockAlignment).alignByBaseline())
            if (!effective24) Text(now.format(periodFormat),
                style = periodStyle, color = FlickColors.Secondary,
                maxLines = 1, softWrap = false,
                modifier = Modifier.padding(start = (5 * scale).dp).alignByBaseline())
        }
        Row(Modifier.fillMaxWidth().height(metadataHeight), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metadataGap, Alignment.End)) {
            Text(dateLabel, style = metadataStyle, color = FlickColors.Secondary,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (weatherVisible) {
                // Keep the weather space during loading. Once ready, the icon and reading wrap together.
                Box(Modifier.width(weatherWidth).height(metadataHeight), contentAlignment = Alignment.CenterEnd) {
                    weather?.let { weather ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconGap)) {
                            Icon(weather.icon, contentDescription = weather.condition.label, modifier = Modifier.size(iconSize))
                            Text(temperature.orEmpty(), style = metadataStyle, color = FlickColors.Secondary,
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
