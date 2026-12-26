// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.R
import app.flick.tv.phone.smartspace.AtAGlanceOverviewSheet
import app.flick.tv.phone.smartspace.SmartSpaceChipAction
import app.flick.tv.phone.smartspace.SmartSpaceGlassCard
import app.flick.tv.phone.smartspace.SmartSpacePalette
import app.flick.tv.phone.smartspace.SmartSpacePersonalizationStore
import app.flick.tv.phone.smartspace.SmartSpaceSignalsBridge
import app.flick.tv.phone.smartspace.SmartSpaceTelemetryChip
import app.flick.tv.phone.smartspace.SystemSignalsCollector
import app.flick.tv.phone.smartspace.rememberSmartSpacePalette
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.SmartCalendarSummary
import de.faserf.common.intelligence.HaEntitySnapshot
import de.faserf.common.intelligence.SmartHomeAlertAnalyzer
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.digest.NotificationDigestCoordinator
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Universal wallpaper-adaptive SmartSpace Pro (At a Glance):
 * - 4 selectable surface styles (Borderless, Liquid Glass Pill, Rich Smart Card, Ultra Compact)
 * - Live wallpaper luminance detection (`HINT_SUPPORTS_DARK_TEXT`)
 * - 8 configurable providers including AI Digest & Continuity (zero bolted-on extra pills)
 * - Dedicated `AtAGlanceOverviewSheet` on tap / quick-customize on long-press
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneAtAGlanceHeader(
    weather: WeatherReading?,
    haConfigured: Boolean,
    aiLabel: String,
    playbackController: FaserfPlaybackController?,
    onExpandPlayer: () -> Unit,
    onOpenAtAGlance: () -> Unit,
    modifier: Modifier = Modifier,
    haEntities: List<HaLiveEntity> = emptyList(),
    onOpenSetup: (() -> Unit)? = null,
    onOpenHermes: (() -> Unit)? = null,
    onOpenDiscover: (() -> Unit)? = null,
    onOpenNewsUrl: ((String) -> Unit)? = null,
    extraPill: (@Composable () -> Unit)? = null,
    clockStyle: PhoneClockStyle = PhoneClockStyle.AT_A_GLANCE,
) {
    val context = LocalContext.current
    val german = remember { Locale.getDefault().language == "de" }
    val store = remember(context) { DiscoverAndSmartSpaceStore.get(context) }
    val personalizationStore = remember(context) { SmartSpacePersonalizationStore.get(context) }
    val personalizationState by personalizationStore.state.collectAsStateWithLifecycle()
    val smartCfg by store.smartSpace.collectAsStateWithLifecycle()
    val palette = rememberSmartSpacePalette(smartCfg.surfaceStyle)
    var showOverview by remember { mutableStateOf(false) }
    var overviewCustomize by remember { mutableStateOf(false) }
    var flashlightOn by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick += 1
                personalizationStore.refreshPruned()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var dateLabel by remember { mutableStateOf(OsDateTimeFormat.formatShortDate(context, Date())) }
    var timeLabel by remember { mutableStateOf(OsDateTimeFormat.formatTime(context, Date())) }
    var calendarSummary by remember { mutableStateOf<SmartCalendarSummary?>(null) }

    DisposableEffect(context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val now = Date()
                dateLabel = OsDateTimeFormat.formatShortDate(context, now)
                timeLabel = OsDateTimeFormat.formatTime(context, now)
            }
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(haEntities.size, resumeTick) {
        calendarSummary = LocalCalendarAndContactsProvider.summarizeCombinedCalendar(context = context, locale = Locale.getDefault())
            ?: haEntities.firstOrNull { it.domain == "calendar" && it.state.equals("on", true) }?.let {
                SmartCalendarSummary(it.detail.ifBlank { it.name }, it.name, badge = "HA", accentHex = "#818CF8")
            }
    }

    val phonePrefs by PhoneLauncherPrefsStore.get(context).state.collectAsStateWithLifecycle()
    val rawLiveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()
    val notificationBadges by LauncherNotificationListenerService.badges.collectAsStateWithLifecycle()
    val unreadSummary = remember(notificationBadges) {
        SmartSpaceSignalsBridge.resolveAppLabels(context, notificationBadges.values)
    }
    val liveUpdates = if (phonePrefs.liveUpdatesEnabled) rawLiveUpdates else emptyList()
    val signals = remember(timeLabel, liveUpdates, flashlightOn) {
        SystemSignalsCollector.collect(context, liveUpdates, flashlightOn)
    }

    val haSnapshot = remember(haEntities, german) {
        val mapped = haEntities.map { HaEntitySnapshot(it.entityId, it.domain, it.name, it.state, it.detail, it.currentTemp, it.brightness) }
        SmartHomeAlertAnalyzer.analyze(mapped, Calendar.getInstance().get(Calendar.HOUR_OF_DAY), german = german)
    }
    val haWeather = remember(haEntities) { haEntities.firstOrNull { it.domain == "weather" && it.state.isNotBlank() && it.state != "unavailable" } }
    val tempLabel = weather?.let { "${it.temperature}°" } ?: haWeather?.currentTemp?.ifBlank { haWeather.state }.orEmpty()
    val hiLoLabel = weather?.takeIf { it.highTemp != null && it.lowTemp != null }?.let { "H ${it.highTemp}° / ${it.lowTemp}°" }.orEmpty()
    val eco = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val agyStateFlow = remember(eco) { eco?.agyController?.state }
    val agyAlerts = agyStateFlow?.collectAsStateWithLifecycle()?.value?.snapshot?.attentionCount ?: 0

    val digestCoord = remember(context) { NotificationDigestCoordinator.get(context) }
    val digestClusters by digestCoord.clusters.collectAsStateWithLifecycle()
    val digestCfg by digestCoord.config.collectAsStateWithLifecycle()
    val topDigest = if (digestCfg.masterEnabled) digestClusters.firstOrNull { it.clusterKey == "snapchat:direct" } ?: digestClusters.firstOrNull() else null
    val digestExtra = if (digestClusters.size > 1) digestClusters.sumOf { it.itemCount } - (topDigest?.itemCount ?: 0) else 0

    val playerState = playbackController?.uiState?.collectAsStateWithLifecycle()?.value
    val topPkg = signals.packageDeliveries.firstOrNull()
    val topBt = signals.bluetoothDevices.firstOrNull { it.batteryPct in 0..100 }
    val topHaAlert = haSnapshot.alerts.firstOrNull()

    val catchUpItems = remember { de.faserf.common.JellyfinRecommendationEngine.peekCached().filter { it.hasNewEpisodesWithin30d || it.newRegularEpisodeCount > 0 } }
    val hourOfDay = remember(timeLabel, resumeTick) { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val snoozedIds = remember(personalizationState, resumeTick) { personalizationState.activeSnoozedIds() }
    val tapBoosts = remember(personalizationState) { personalizationState.tapBoosts() }
    val cards = remember(
        dateLabel, timeLabel, tempLabel, hiLoLabel, weather, haWeather, haConfigured, haSnapshot, topHaAlert,
        aiLabel, calendarSummary, liveUpdates, agyAlerts, signals, topDigest, digestExtra,
        playerState?.isPlaying, playerState?.track?.title, catchUpItems, smartCfg, german,
        hourOfDay, unreadSummary, snoozedIds, tapBoosts,
    ) {
        AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(
                dateLabel = dateLabel, timeLabel = timeLabel,
                weatherTempLabel = tempLabel, weatherConditionLabel = weather?.condition?.label ?: haWeather?.state.orEmpty().takeUnless { it == "unavailable" }.orEmpty(),
                weatherHighLowLabel = hiLoLabel, weatherWarning = weather?.derivedWarning.orEmpty(),
                haConfigured = haConfigured, haAlertTitle = topHaAlert?.title.orEmpty(), haAlertDetail = topHaAlert?.detail.orEmpty(),
                agyPendingApprovals = agyAlerts, lightsOnCount = haSnapshot.lightsOnCount,
                climateTempLabel = haSnapshot.avgClimateTemp?.let { "${"%.0f".format(it)}°" }.orEmpty(),
                powerWatts = haSnapshot.powerWatts, pvWatts = haSnapshot.pvWatts,
                aiStatusLabel = aiLabel,
                aiDigestHeadline = topDigest?.headline.orEmpty(), aiDigestDetail = topDigest?.summaryText.orEmpty(), aiDigestExtraCount = digestExtra,
                calendarTitle = calendarSummary?.primaryTitle.orEmpty(), calendarDetail = calendarSummary?.primaryDetail.orEmpty(),
                calendarIsUrgent = calendarSummary?.isUrgent == true,
                nextAlarmLabel = signals.nextAlarmLabel,
                timerTitle = signals.activeTimerTitle, timerDetail = signals.activeTimerDetail,
                liveUpdates = liveUpdates.map {
                    val act = it.actions.firstOrNull()
                    AtAGlanceLiveInput(it.key, it.title, it.text, it.progress, it.contentIntent, it.shortCriticalText, it.appLabel, it.isPromoted, it.progressIndeterminate, act?.title.orEmpty(), act?.pendingIntent)
                },
                packageDeliveryTitle = topPkg?.title.orEmpty(), packageDeliveryDetail = topPkg?.detail.orEmpty(),
                mediaNowPlayingTitle = if (playerState?.isPlaying == true) playerState.track?.title.orEmpty() else "",
                mediaNowPlayingSubtitle = if (playerState?.isPlaying == true) playerState.track?.artist.orEmpty() else "",
                catchUpNewEpisodesCount = catchUpItems.sumOf { it.newRegularEpisodeCount.coerceAtLeast(1) },
                catchUpNewEpisodeTitle = catchUpItems.firstOrNull()?.title.orEmpty(),
                batteryPct = signals.batteryPct, isCharging = signals.isCharging, chargeEtaMin = signals.chargeRemainingMin,
                btDeviceName = topBt?.name.orEmpty(), btDeviceBatteryPct = topBt?.batteryPct ?: -1,
                flashlightOn = signals.flashlightOn, dndActive = signals.dndActive,
                german = german, enabledProviders = smartCfg.enabledProviders,
                providerPriorities = smartCfg.providerPriorities, maxCards = smartCfg.maxCards,
                showSmartHomeInlineChip = smartCfg.showSmartHomeInlineChip,
                hourOfDay = hourOfDay,
                airplaneMode = signals.airplaneMode,
                unreadNotificationCount = unreadSummary.totalCount,
                unreadAppLabels = unreadSummary.topApps,
                weatherIconHint = haWeather?.state.orEmpty(),
                snoozedCardIds = snoozedIds,
                tapBoosts = tapBoosts,
            ),
        )
    }

    val pagerState = rememberPagerState(pageCount = { cards.size.coerceAtLeast(1) })
    val activeCard = cards.getOrNull(pagerState.currentPage)
    LaunchedEffect(activeCard?.id, activeCard?.kind) {
        val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>()
            .firstOrNull()
        val tag = AtAGlanceIntelligenceEngine.locusTagForCard(activeCard)
        de.faserf.feature.pixelai.LauncherAppFunctionsBridge.setLocusContext(activity, tag)
    }
    LaunchedEffect(smartCfg.autoRotateSeconds, cards.size) {
        if (smartCfg.autoRotateSeconds > 0 && cards.size > 1) {
            while (true) {
                delay(smartCfg.autoRotateSeconds * 1000L)
                if (!pagerState.isScrollInProgress) {
                    pagerState.animateScrollToPage((pagerState.currentPage + 1) % cards.size)
                }
            }
        }
    }

    val onCardTap: (AtAGlanceCard) -> Unit = { card ->
        personalizationStore.recordTap(card.providerId)
        when (card.actionKind) {
            AtAGlanceActionKind.OPEN_PENDING_INTENT -> runCatching { card.pendingIntent?.send() }.onFailure { showOverview = true; overviewCustomize = false }
            AtAGlanceActionKind.OPEN_CALENDAR -> runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { showOverview = true; overviewCustomize = false }
            AtAGlanceActionKind.OPEN_ALARM -> runCatching {
                context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { showOverview = true; overviewCustomize = false }
            AtAGlanceActionKind.OPEN_SMART_HOME -> onOpenAtAGlance()
            AtAGlanceActionKind.OPEN_MEDIA -> onExpandPlayer()
            AtAGlanceActionKind.OPEN_HERMES -> onOpenHermes?.invoke() ?: eco?.openOverlay(EcosystemOverlay.Agents())
            AtAGlanceActionKind.OPEN_AI_DIGEST -> eco?.openOverlay(EcosystemOverlay.AiNotificationHub())
            AtAGlanceActionKind.OPEN_WEATHER -> onOpenDiscover?.invoke() ?: run { showOverview = true; overviewCustomize = false }
            AtAGlanceActionKind.OPEN_NEWS_ARTICLE -> if (card.actionTarget.isNotBlank() && onOpenNewsUrl != null) onOpenNewsUrl(card.actionTarget) else onOpenDiscover?.invoke()
            AtAGlanceActionKind.TOGGLE_FLASHLIGHT -> flashlightOn = SystemSignalsCollector.toggleFlashlight(context, flashlightOn)
            AtAGlanceActionKind.OPEN_OVERVIEW_SHEET, AtAGlanceActionKind.OPEN_AT_A_GLANCE -> { overviewCustomize = false; showOverview = true }
        }
    }

    val onChipTap: (SmartSpaceTelemetryChip) -> Unit = { chip ->
        when (chip.action) {
            SmartSpaceChipAction.OPEN_SMART_HOME -> {
                personalizationStore.recordTap(SmartSpaceProviderId.SMART_HOME)
                onOpenAtAGlance()
            }
            SmartSpaceChipAction.OPEN_NOTIFICATIONS -> {
                personalizationStore.recordTap(SmartSpaceProviderId.MEDIA_CONTINUITY_AI)
                eco?.openOverlay(EcosystemOverlay.AiNotificationHub())
            }
            SmartSpaceChipAction.OPEN_BATTERY -> {
                personalizationStore.recordTap(SmartSpaceProviderId.DEVICE_SYSTEM)
                runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { overviewCustomize = false; showOverview = true }
            }
            SmartSpaceChipAction.OPEN_AIRPLANE -> {
                personalizationStore.recordTap(SmartSpaceProviderId.DEVICE_SYSTEM)
                runCatching { context.startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { overviewCustomize = false; showOverview = true }
            }
            SmartSpaceChipAction.OPEN_ALARM -> {
                personalizationStore.recordTap(SmartSpaceProviderId.CALENDAR_ALARM)
                runCatching { context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            SmartSpaceChipAction.OPEN_CALENDAR -> {
                personalizationStore.recordTap(SmartSpaceProviderId.CALENDAR_ALARM)
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            SmartSpaceChipAction.OPEN_WEATHER -> {
                personalizationStore.recordTap(SmartSpaceProviderId.WEATHER)
                onOpenDiscover?.invoke() ?: run { overviewCustomize = false; showOverview = true }
            }
            SmartSpaceChipAction.OPEN_HERMES -> {
                personalizationStore.recordTap(SmartSpaceProviderId.MEDIA_CONTINUITY_AI)
                onOpenHermes?.invoke() ?: eco?.openOverlay(EcosystemOverlay.Agents())
            }
        }
    }

    val hAlign = if (smartCfg.alignment == SmartSpaceAlignment.CENTER) Alignment.CenterHorizontally else Alignment.Start
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 6.dp),
        horizontalAlignment = hAlign,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (clockStyle == PhoneClockStyle.PIXEL_LARGE) {
            Text(
                text = timeLabel,
                style = TextStyle(color = palette.primaryText, fontSize = (46f * smartCfg.fontScale).sp, fontWeight = FontWeight.Light, shadow = palette.textShadow),
                maxLines = 1,
                modifier = Modifier.clickable { overviewCustomize = false; showOverview = true }.padding(horizontal = 4.dp),
            )
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            val card = cards.getOrNull(page) ?: return@HorizontalPager
            if (smartCfg.surfaceStyle == SmartSpaceSurfaceStyle.RICH_SMART_CARD) {
                SmartSpaceGlassCard(
                    card = card,
                    weather = weather,
                    clockStyle = clockStyle,
                    timeLabel = timeLabel,
                    fontScale = smartCfg.fontScale,
                    palette = palette,
                    onClick = { onCardTap(card) },
                    onLongClick = { overviewCustomize = true; showOverview = true },
                    onChipClick = onChipTap,
                    onDismissCard = if (card.dismissible) {
                        { personalizationStore.snoozeCard(card.id) }
                    } else null,
                )
            } else {
                SmartSpaceCardSurface(
                    card = card, weather = weather, clockStyle = clockStyle, timeLabel = timeLabel,
                    surfaceStyle = smartCfg.surfaceStyle, alignment = smartCfg.alignment, fontScale = smartCfg.fontScale,
                    palette = palette, onClick = { onCardTap(card) },
                    onLongClick = { overviewCustomize = true; showOverview = true },
                    onChipClick = onChipTap,
                )
            }
        }
        if (cards.size > 1) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(cards.size) { idx ->
                    val active = pagerState.currentPage == idx
                    Box(Modifier.height(3.dp).width(if (active) 12.dp else 3.dp).clip(CircleShape).background(palette.primaryText.copy(alpha = if (active) 0.78f else 0.28f)))
                }
            }
        }
        if (!haConfigured && onOpenSetup != null) {
            Text(
                text = stringResource(R.string.phone_connect_cta),
                color = palette.primaryText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp).clip(LauncherShapeTokens.Pill)
                    .background(palette.containerColor.takeIf { it != Color.Transparent } ?: Color(0x660F172A))
                    .border(1.dp, palette.iconTint.copy(alpha = 0.45f), LauncherShapeTokens.Pill)
                    .clickable(onClick = onOpenSetup).padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        extraPill?.invoke()
        PhoneContinuityCard()
    }

    if (showOverview) {
        AtAGlanceOverviewSheet(
            cards = cards, weather = weather, signals = signals, store = store,
            onCardAction = onCardTap, onOpenSmartHome = onOpenAtAGlance,
            onDismiss = { showOverview = false }, startInCustomize = overviewCustomize,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmartSpaceCardSurface(
    card: AtAGlanceCard, weather: WeatherReading?, clockStyle: PhoneClockStyle, timeLabel: String,
    surfaceStyle: SmartSpaceSurfaceStyle, alignment: SmartSpaceAlignment, fontScale: Float,
    palette: SmartSpacePalette, onClick: () -> Unit, onLongClick: () -> Unit,
    onChipClick: (SmartSpaceTelemetryChip) -> Unit,
) {
    val isCentered = alignment == SmartSpaceAlignment.CENTER
    val hAlign = if (isCentered) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (isCentered) TextAlign.Center else TextAlign.Start
    val baseSize = when {
        surfaceStyle == SmartSpaceSurfaceStyle.ULTRA_COMPACT -> 16.5f
        clockStyle == PhoneClockStyle.COMPACT -> 19f
        clockStyle == PhoneClockStyle.PIXEL_LARGE -> 20f
        else -> 24f
    }
    val headlineText = if (clockStyle == PhoneClockStyle.COMPACT && card.kind == AtAGlanceCardKind.DATE_WEATHER) {
        "${card.headline} · $timeLabel"
    } else card.headline
    val iconTint = if (card.isUrgent) palette.urgentTint else palette.iconTint
    val iconVec = when (card.iconKey) {
        "warning" -> Icons.Rounded.Warning; "alert" -> Icons.Rounded.NotificationsActive
        "live" -> Icons.Rounded.Bolt; "calendar" -> Icons.Rounded.CalendarMonth
        "alarm", "timer" -> Icons.Rounded.Alarm; "package" -> Icons.Rounded.LocalShipping
        "battery" -> Icons.Rounded.BatteryChargingFull; "bluetooth" -> Icons.Rounded.Bluetooth
        "flashlight" -> Icons.Rounded.FlashlightOn; "transit" -> Icons.Rounded.DirectionsTransit
        "home" -> Icons.Rounded.Home; "hermes", "digest" -> Icons.Rounded.AutoAwesome
        "media" -> Icons.Rounded.MusicNote; "news" -> Icons.Rounded.Newspaper
        "finance" -> Icons.Rounded.ShowChart; "weather" -> weather?.icon ?: Icons.Rounded.Cloud
        else -> null
    }
    val inner: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (surfaceStyle == SmartSpaceSurfaceStyle.ADAPTIVE_BORDERLESS) 8.dp else 14.dp, vertical = if (surfaceStyle == SmartSpaceSurfaceStyle.ULTRA_COMPACT) 4.dp else 6.dp),
            horizontalAlignment = hAlign,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(headlineText, textAlign = textAlign, style = TextStyle(color = palette.primaryText, fontSize = (baseSize * fontScale).sp, fontWeight = if (surfaceStyle == SmartSpaceSurfaceStyle.RICH_SMART_CARD) FontWeight.SemiBold else FontWeight.Normal, shadow = palette.textShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (card.subtitle.isNotBlank() || iconVec != null || card.chipLabel.isNotBlank() || card.actionLabel.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (iconVec != null) Icon(iconVec, null, tint = iconTint, modifier = Modifier.size(15.dp))
                    if (card.chipLabel.isNotBlank()) {
                        Text(card.chipLabel, color = palette.chipFg, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.clip(LauncherShapeTokens.Pill).background(palette.chipBg).padding(horizontal = 7.dp, vertical = 1.dp))
                    }
                    if (card.subtitle.isNotBlank()) {
                        Text(card.subtitle, textAlign = textAlign, style = TextStyle(color = if (card.isUrgent) palette.urgentTint else palette.secondaryText, fontSize = (13f * fontScale).sp, fontWeight = FontWeight.Medium, shadow = palette.textShadow), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    }
                    if (card.actionLabel.isNotBlank()) {
                        Text(card.actionLabel, color = palette.chipFg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clip(LauncherShapeTokens.Pill).background(palette.chipBg).clickable { card.secondaryPendingIntent?.let { runCatching { it.send() } } ?: onClick() }.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            if (card.chips.isNotEmpty() && surfaceStyle != SmartSpaceSurfaceStyle.ULTRA_COMPACT) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    card.chips.take(3).forEach { chip ->
                        Text(
                            text = chip.label,
                            color = palette.primaryText.copy(alpha = 0.92f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(LauncherShapeTokens.Pill)
                                .background(if (palette.useDarkText) Color(0xFF0F172A).copy(alpha = 0.12f) else Color(0xFF0B1120).copy(alpha = 0.42f))
                                .border(0.75.dp, if (palette.useDarkText) Color(0xFF0F172A).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.16f), LauncherShapeTokens.Pill)
                                .clickable { onChipClick(chip) }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            if (card.progress != null || card.progressIndeterminate) {
                if (card.progress != null) LinearProgressIndicator(progress = { card.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(0.6f).height(3.dp).clip(LauncherShapeTokens.Pill), color = MaterialTheme.colorScheme.primary, trackColor = palette.primaryText.copy(alpha = 0.22f))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.6f).height(3.dp).clip(LauncherShapeTokens.Pill), color = MaterialTheme.colorScheme.primary, trackColor = palette.primaryText.copy(alpha = 0.22f))
            }
        }
    }
    val shape = if (surfaceStyle == SmartSpaceSurfaceStyle.LIQUID_GLASS_PILL) RoundedCornerShape(999.dp) else RoundedCornerShape(22.dp)
    if (surfaceStyle == SmartSpaceSurfaceStyle.ADAPTIVE_BORDERLESS || surfaceStyle == SmartSpaceSurfaceStyle.ULTRA_COMPACT) {
        Box(modifier = Modifier.fillMaxWidth().clip(LauncherShapeTokens.Group).combinedClickable(onClick = onClick, onLongClick = onLongClick)) { inner() }
    } else {
        Surface(shape = shape, color = palette.containerColor, border = BorderStroke(1.dp, palette.borderColor), modifier = Modifier.fillMaxWidth().clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick)) { inner() }
    }
}
