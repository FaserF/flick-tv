package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.SmartFeedCard
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitSeverity
import java.util.Calendar
import java.util.Date
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Unified Pixel-grade Smart Widgets Bento Grid shared across Android TV & Pixel Phone.
 * Context-aware ranking + local pin / hide / reorder personalization + EN/DE i18n.
 */
@Composable
fun UniversalWidgetsGrid(
    cards: List<SmartFeedCard>,
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    onOpenHermes: () -> Unit = onOpenHa,
    onToggleMedia: () -> Unit = onOpenMedia,
    onNextMedia: () -> Unit = onOpenMedia,
    topContentInset: androidx.compose.ui.unit.Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val german = remember(context) { context.resources.configuration.locales[0]?.language == "de" }
    val nowPlaying by NowPlayingDreamBus.state.collectAsState()
    var prefs by remember(context) { mutableStateOf(SmartWidgetPrefsStore.load(context)) }
    var customizing by remember { mutableStateOf(false) }
    var liveCards by remember(context, german) { mutableStateOf<Map<SmartWidgetId, LiveWidgetCardData>>(emptyMap()) }
    LaunchedEffect(context, german) {
        liveCards = loadLiveIntegrationCards(context, german)
    }

    val alertCard = cards.firstOrNull { it.id == "ha_alert" }
    val calCard = cards.firstOrNull { it.id == "ha_calendar" }
    val weatherCard = cards.firstOrNull { it.id == "ha_weather" }
    val lightsCard = cards.firstOrNull { it.id == "ha_lights" }
    val mediaCard = cards.firstOrNull { it.id == "media_hub_smart" || it.id == "seerr_pick" }

    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val dateLabel = remember(context) { OsDateTimeFormat.formatFullDate(context, Date()) }
    val greeting = when (greetingResKey(hour)) {
        "morning" -> stringResource(R.string.greeting_morning)
        "afternoon" -> stringResource(R.string.greeting_afternoon)
        "evening" -> stringResource(R.string.greeting_evening)
        else -> stringResource(R.string.greeting_night)
    }

    val widgetCtx = remember(hour, alertCard, calCard, nowPlaying, lightsCard) {
        SmartWidgetContext(
            hourOfDay = hour,
            hasActiveAlert = alertCard != null,
            hasUpcomingEvent = calCard != null,
            isMediaPlaying = nowPlaying?.isPlaying == true,
            activeLightsCount = if (lightsCard != null) 1 else 0,
        )
    }
    val orderedIds = remember(widgetCtx, prefs) { rankSmartWidgets(widgetCtx, prefs) }

    fun updatePrefs(next: SmartWidgetPrefs) {
        prefs = next
        SmartWidgetPrefsStore.save(context, next)
    }

    fun moveWidget(id: SmartWidgetId, delta: Int) {
        val current = orderedIds.toMutableList()
        val idx = current.indexOf(id)
        val target = idx + delta
        if (idx < 0 || target !in current.indices) return
        current[idx] = current[target]
        current[target] = id
        updatePrefs(prefs.copy(manualOrder = current))
    }

    val cols = if (isPhone) 1 else 2
    val topPad = if (isPhone) 4.dp else topContentInset + 8.dp
    val horizPad = if (isPhone) 4.dp else 44.dp

    if (orderedIds.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize().padding(top = topPad, start = horizPad, end = horizPad),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.widgets_title), color = Color.White, fontSize = if (isPhone) 19.sp else 24.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.widgets_hidden_empty), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.sp)
            WidgetActionChip(
                label = stringResource(R.string.widgets_reset_order),
                accent = M3ExpressiveTokens.OnSurfaceSubtle,
                icon = Icons.Default.Refresh,
                onClick = { prefs = SmartWidgetPrefsStore.reset(context) },
            )
        }
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            if (maxHeight > 0.dp && maxWidth > 0.dp) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    contentPadding = PaddingValues(top = topPad, start = horizPad, end = horizPad, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
            item(key = "widgets_header", span = { GridItemSpan(cols) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.widgets_title),
                            color = Color.White,
                            fontSize = if (isPhone) 19.sp else 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!isPhone) {
                            Text(stringResource(R.string.widgets_subtitle), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (customizing || prefs.hiddenIds.isNotEmpty() || prefs.manualOrder.isNotEmpty() || prefs.pinnedIds.isNotEmpty()) {
                            WidgetActionChip(
                                label = stringResource(R.string.widgets_reset_order),
                                accent = M3ExpressiveTokens.OnSurfaceSubtle,
                                icon = Icons.Default.Refresh,
                                onClick = { prefs = SmartWidgetPrefsStore.reset(context) },
                            )
                        }
                        WidgetActionChip(
                            label = stringResource(if (customizing) R.string.widgets_done else R.string.widgets_customize),
                            accent = if (customizing) FaserfDarkColors.Ok else M3ExpressiveTokens.AccentPrimary,
                            icon = if (customizing) Icons.Default.Check else Icons.Default.Tune,
                            onClick = { customizing = !customizing },
                        )
                    }
                }
            }
            itemsIndexed(
                    items = orderedIds,
                    key = { _, id -> id.name },
                    span = { _, id -> GridItemSpan(if (!isPhone && id == SmartWidgetId.AT_A_GLANCE) cols else 1) },
                ) { index, id ->
                    val customizeBar: (@Composable () -> Unit)? = if (!customizing) null else ({
                        WidgetCustomizeBar(
                            isPinned = id in prefs.pinnedIds,
                            canMoveUp = index > 0,
                            canMoveDown = index < orderedIds.lastIndex,
                            onTogglePin = {
                                val nextPins = if (id in prefs.pinnedIds) prefs.pinnedIds - id else prefs.pinnedIds + id
                                updatePrefs(prefs.copy(pinnedIds = nextPins))
                            },
                            onHide = { updatePrefs(prefs.copy(hiddenIds = prefs.hiddenIds + id)) },
                            onMoveUp = { moveWidget(id, -1) },
                            onMoveDown = { moveWidget(id, +1) },
                        )
                    })
                    when (id) {
                        SmartWidgetId.AT_A_GLANCE -> AtAGlanceHeroWidget(
                            greeting = greeting,
                            dateLabel = dateLabel,
                            weatherCard = weatherCard,
                            highlightCard = alertCard ?: calCard ?: mediaCard,
                            isPhone = isPhone,
                            onClick = onOpenHa,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.WEATHER -> WeatherSmartWidget(
                            weatherCard = weatherCard,
                            isPhone = isPhone,
                            onClick = onOpenHa,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.CALENDAR -> CalendarSmartWidget(
                            calCard = calCard,
                            isPhone = isPhone,
                            onClick = onOpenHa,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.HOME_CONTROLS -> HomeControlsWidget(
                            alertCard = alertCard,
                            lightsCard = lightsCard,
                            isPhone = isPhone,
                            onOpenHa = onOpenHa,
                            onSnoozeAlert = onSnoozeAlert,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.MEDIA_NOW_PLAYING -> MediaSmartWidget(
                            nowPlaying = nowPlaying,
                            mediaCard = mediaCard,
                            isPhone = isPhone,
                            onOpenMedia = onOpenMedia,
                            onToggleMedia = onToggleMedia,
                            onNextMedia = onNextMedia,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.QUICK_ACTIONS -> QuickActionsWidget(
                            isPhone = isPhone,
                            onOpenHa = onOpenHa,
                            onOpenMedia = onOpenMedia,
                            onOpenRemote = onOpenRemote,
                            onOpenHermes = onOpenHermes,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.PRIVATE_DNS -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentPrimary,
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.PrivateDns,
                                ) ?: onOpenRemote()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.TAILSCALE -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = FaserfDarkColors.Ok,
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.Tailscale,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.DBF_DEPARTURES -> DbfDeparturesBentoWidget(
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.DbfDepartures,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.FINANCE_HUB -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = FaserfDarkColors.Ok,
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.IntegrationsHub,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.OPENWRT -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = Color(0xFF60A5FA),
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.IntegrationsHub,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.SHIELD_DNS -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentTertiary,
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.IntegrationsHub,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.AEGIS_BOT -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = Color(0xFFF87171),
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.IntegrationsHub,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.PAPERLESS_NGX -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentPrimary,
                            german = german,
                            isPhone = isPhone,
                            onClick = {
                                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                    app.flick.tv.EcosystemOverlay.IntegrationsHub,
                                ) ?: onOpenHa()
                            },
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.HERMES_AI -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentPrimary,
                            german = german,
                            isPhone = isPhone,
                            onClick = onOpenHermes,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.JELLYFIN_PICKS -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentPrimary,
                            german = german,
                            isPhone = isPhone,
                            onClick = onOpenMedia,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.LIVE_UPDATES -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentWarning,
                            german = german,
                            isPhone = isPhone,
                            onClick = onOpenHa,
                            customizeBar = customizeBar,
                        )
                        SmartWidgetId.FLEET_STATUS -> RenderLiveIntegrationCard(
                            id = id,
                            live = liveCards[id],
                            fallbackAccent = M3ExpressiveTokens.AccentPrimary,
                            german = german,
                            isPhone = isPhone,
                            onClick = onOpenRemote,
                            customizeBar = customizeBar,
                        )
                }
                }
            }
        }
    }
}
}

@Composable
private fun RenderLiveIntegrationCard(
    id: SmartWidgetId,
    live: LiveWidgetCardData?,
    fallbackAccent: Color,
    german: Boolean,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    IntegrationBentoWidgetCard(
        title = live?.title ?: widgetFallbackTitle(id),
        subtitle = live?.subtitle ?: widgetFallbackSubtitle(id, german),
        badge = live?.badge ?: widgetFallbackBadge(id, german),
        accent = live?.let { liveHealthAccent(it.health) } ?: fallbackAccent,
        isPhone = isPhone,
        onClick = onClick,
        metrics = live?.metrics.orEmpty(),
        customizeBar = customizeBar,
    )
}

private fun transitSeverityColor(severity: TransitSeverity): Color = when (severity) {
    TransitSeverity.ON_TIME -> Color(0xFF34D399)
    TransitSeverity.MINOR_DELAY -> Color(0xFFFBBF24)
    TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> Color(0xFFFA233B)
}

@Composable
private fun DbfDeparturesBentoWidget(
    german: Boolean,
    isPhone: Boolean,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val ecoCfg = remember(context) { EcosystemConfigStore.get(context).current }
    val stationEntry = remember(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes) {
        TransitLocationResolver.parseStationConfigs(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes).firstOrNull()
    }
    val station = stationEntry?.name.orEmpty()
    val walkMinutes = stationEntry?.walkMinutes ?: ecoCfg.dbfWalkTimeMinutes
    val baseUrl = remember(ecoCfg.dbfBaseUrl) {
        ecoCfg.dbfBaseUrl.trim().trimEnd('/').ifEmpty { "https://dbf.finalrewind.org" }
    }
    var state by remember(baseUrl, station, walkMinutes, german) { mutableStateOf<DbfWidgetState?>(null) }

    LaunchedEffect(baseUrl, station, walkMinutes, german) {
        state = if (station.isBlank()) null else loadDbfWidgetBoard(baseUrl, station, walkMinutes, german)
    }

    val deps = state?.displayDepartures.orEmpty()
    val headerAccent = deps.firstOrNull()?.let { transitSeverityColor(it.severity) } ?: FaserfDarkColors.Warn
    val headerBadge = if (deps.isNotEmpty()) {
        TransitDepartureFormatter.formatDeparture(deps.first(), TransitDensity.WIDGET_ROW, german).badge
    } else "LIVE"

    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(if (isPhone) 20.dp else 18.dp))
            .background(Color(0xD9151F33)).clickable { onClick() }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(station.ifBlank { "DBF Departures" }, color = Color.White, fontSize = if (isPhone) 15.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                headerBadge, color = headerAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(headerAccent.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (deps.isEmpty()) {
            val fallback = when {
                station.isBlank() && german -> "Lieblingsbahnhof in den Einstellungen setzen"
                station.isBlank() -> "Set a favorite station in Settings"
                german -> "$station · Keine Live-Daten verfügbar"
                else -> "$station · Live departures unavailable"
            }
            Text(fallback, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else {
            deps.forEach { dep ->
                val summary = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german)
                val rowAccent = transitSeverityColor(summary.severity)
                val walkAdvice = TransitLocationResolver.computeWalkAdvice(dep, state?.walkMinutes ?: walkMinutes, german)
                val walkAccent = walkAdviceColor(walkAdvice.reachability)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(summary.headline, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (walkAdvice.label.isNotBlank()) {
                            Text(
                                walkAdvice.label, color = walkAccent, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(walkAccent.copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                        Text(
                            summary.badge, color = rowAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(rowAccent.copy(alpha = 0.18f)).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    if (summary.subtitle.isNotBlank()) {
                        Text(summary.subtitle, color = if (summary.disruptionNote != null) rowAccent.copy(alpha = 0.9f) else M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        customizeBar?.invoke()
    }
}
