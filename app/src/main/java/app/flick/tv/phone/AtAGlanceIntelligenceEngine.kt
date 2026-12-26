// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.phone.smartspace.SmartSpaceCopy
import app.flick.tv.phone.smartspace.SmartSpaceSignalsBridge

/**
 * Pure, testable Universal SmartSpace priority ranker supporting 8 configurable providers,
 * DE/EN localization, inline Smart Home telemetry, AI Notification Digest, Continuity,
 * device/alarm signals, packages, transit, breaking news, and finance alerts.
 */
object AtAGlanceIntelligenceEngine {
    const val PRIORITY_URGENT = 100
    const val PRIORITY_LIVE = 85
    const val PRIORITY_CONTEXT = 60
    const val PRIORITY_ANCHOR = 10
    const val MAX_CARDS = 4

    /** Optional closed-loop provider names boosted from PostgreSQL 18 `habit_patterns`. */
    @Volatile
    var closedLoopBoostedProviders: Set<String> = emptySet()

    /** Maps a prioritized SmartSpace card to a Magic Cue / Pixel Screenshots `LocusId` tag. */
    fun locusTagForCard(card: AtAGlanceCard?): String = when (card?.kind) {
        AtAGlanceCardKind.URGENT_WARNING, AtAGlanceCardKind.DATE_WEATHER -> "locus:weather"
        AtAGlanceCardKind.HA_ALERT -> "locus:smarthome"
        AtAGlanceCardKind.HERMES_AGY -> "locus:hermes"
        AtAGlanceCardKind.MEDIA_PLAYING -> "locus:media"
        AtAGlanceCardKind.AI_DIGEST -> "locus:ai_digest"
        AtAGlanceCardKind.LIVE_UPDATE, AtAGlanceCardKind.PACKAGE_DELIVERY -> "locus:live_update"
        AtAGlanceCardKind.CALENDAR, AtAGlanceCardKind.CALENDAR_URGENT, AtAGlanceCardKind.ALARM, AtAGlanceCardKind.TIMER -> "locus:calendar"
        AtAGlanceCardKind.COMMUTE -> "locus:transit"
        else -> "locus:home"
    }

    fun buildCards(input: AtAGlanceInput): List<AtAGlanceCard> {
        val candidates = mutableListOf<AtAGlanceCard>()
        val seenHeadlines = mutableSetOf<String>()
        val de = input.german

        fun enabled(provider: SmartSpaceProviderId): Boolean = provider in input.enabledProviders

        fun boost(provider: SmartSpaceProviderId): Int {
            val base = ((input.providerPriorities[provider] ?: provider.defaultPriority) - provider.defaultPriority) / 4
            val learned = if (provider.name in closedLoopBoostedProviders) 8 else 0
            val tapBoost = (input.tapBoosts[provider] ?: 0).coerceIn(0, 12)
            return base + learned + tapBoost
        }

        fun addUnique(card: AtAGlanceCard) {
            if (card.id != "anchor_date" && card.id in input.snoozedCardIds) return
            val norm = card.headline.trim().lowercase()
            if (norm.isBlank() || !seenHeadlines.add(norm)) return
            candidates.add(if (card.id == "anchor_date") card else card.copy(dismissible = true))
        }

        // 1. WEATHER warnings
        if (enabled(SmartSpaceProviderId.WEATHER) && input.weatherWarning.isNotBlank()) {
            addUnique(
                AtAGlanceCard(
                    id = "weather_warning",
                    kind = AtAGlanceCardKind.URGENT_WARNING,
                    headline = input.weatherWarning.trim(),
                    subtitle = listOf(input.weatherTempLabel, input.weatherHighLowLabel, input.dateLabel).filter(String::isNotBlank).joinToString(" · "),
                    priority = PRIORITY_URGENT + 2 + boost(SmartSpaceProviderId.WEATHER),
                    iconKey = "warning",
                    actionKind = AtAGlanceActionKind.OPEN_WEATHER,
                    isUrgent = true,
                    providerId = SmartSpaceProviderId.WEATHER,
                ),
            )
        }

        // 2. SMART HOME alerts
        if (enabled(SmartSpaceProviderId.SMART_HOME) && input.haAlertTitle.isNotBlank()) {
            addUnique(
                AtAGlanceCard(
                    id = "ha_alert",
                    kind = AtAGlanceCardKind.HA_ALERT,
                    headline = input.haAlertTitle.trim(),
                    subtitle = input.haAlertDetail.ifBlank { SmartSpaceCopy.smartHomeSubtitle(de) },
                    priority = PRIORITY_URGENT + 1 + boost(SmartSpaceProviderId.SMART_HOME),
                    iconKey = "alert",
                    actionKind = AtAGlanceActionKind.OPEN_SMART_HOME,
                    isUrgent = true,
                    providerId = SmartSpaceProviderId.SMART_HOME,
                ),
            )
        }

        // 3. AGY pending approvals
        if (enabled(SmartSpaceProviderId.MEDIA_CONTINUITY_AI) && input.agyPendingApprovals > 0) {
            addUnique(
                AtAGlanceCard(
                    id = "agy_approvals",
                    kind = AtAGlanceCardKind.HERMES_AGY,
                    headline = SmartSpaceCopy.approvals(input.agyPendingApprovals, de),
                    subtitle = SmartSpaceCopy.fleetSubtitle(de),
                    priority = PRIORITY_URGENT + boost(SmartSpaceProviderId.MEDIA_CONTINUITY_AI),
                    iconKey = "hermes",
                    actionKind = AtAGlanceActionKind.OPEN_HERMES,
                    isUrgent = true,
                    providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                ),
            )
        }

        // 4. Urgent Calendar / Timer / Alarm
        if (enabled(SmartSpaceProviderId.CALENDAR_ALARM)) {
            val cb = boost(SmartSpaceProviderId.CALENDAR_ALARM)
            if (input.calendarTitle.isNotBlank() && input.calendarIsUrgent) {
                addUnique(
                    AtAGlanceCard(
                        id = "cal_urgent",
                        kind = AtAGlanceCardKind.CALENDAR_URGENT,
                        headline = input.calendarTitle.trim(),
                        subtitle = input.calendarDetail.ifBlank { input.weatherTempLabel },
                        priority = PRIORITY_LIVE + 2 + cb,
                        iconKey = "calendar",
                        actionKind = AtAGlanceActionKind.OPEN_CALENDAR,
                        isUrgent = true,
                        providerId = SmartSpaceProviderId.CALENDAR_ALARM,
                    ),
                )
            }
            if (input.timerTitle.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "active_timer",
                        kind = AtAGlanceCardKind.TIMER,
                        headline = input.timerTitle.trim(),
                        subtitle = input.timerDetail,
                        priority = PRIORITY_LIVE + 3 + cb,
                        iconKey = "timer",
                        actionKind = AtAGlanceActionKind.OPEN_ALARM,
                        providerId = SmartSpaceProviderId.CALENDAR_ALARM,
                    ),
                )
            }
        }

        // 5. Live Updates & Packages
        if (enabled(SmartSpaceProviderId.LIVE_UPDATES_PACKAGES)) {
            val lb = boost(SmartSpaceProviderId.LIVE_UPDATES_PACKAGES)
            input.liveUpdates.take(2).forEach { live ->
                if (live.title.isNotBlank()) {
                    val subtitle = listOf(live.appLabel, live.text).filter(String::isNotBlank).joinToString(" · ")
                    addUnique(
                        AtAGlanceCard(
                            id = "live_${live.key}",
                            kind = AtAGlanceCardKind.LIVE_UPDATE,
                            headline = live.title.trim(),
                            subtitle = subtitle,
                            priority = (if (live.isPromoted) PRIORITY_LIVE + 4 else PRIORITY_LIVE) + lb,
                            iconKey = "live",
                            progress = live.progress,
                            progressIndeterminate = live.progressIndeterminate,
                            chipLabel = live.shortCriticalText.trim(),
                            actionLabel = live.primaryActionTitle.trim(),
                            secondaryPendingIntent = live.primaryActionIntent,
                            actionKind = AtAGlanceActionKind.OPEN_PENDING_INTENT,
                            pendingIntent = live.pendingIntent,
                            providerId = SmartSpaceProviderId.LIVE_UPDATES_PACKAGES,
                        ),
                    )
                }
            }
            if (input.packageDeliveryTitle.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "pkg_delivery",
                        kind = AtAGlanceCardKind.PACKAGE_DELIVERY,
                        headline = input.packageDeliveryTitle.trim(),
                        subtitle = input.packageDeliveryDetail.ifBlank { SmartSpaceCopy.packageTitle(de) },
                        priority = PRIORITY_CONTEXT + 12 + lb,
                        iconKey = "package",
                        actionKind = AtAGlanceActionKind.OPEN_AT_A_GLANCE,
                        providerId = SmartSpaceProviderId.LIVE_UPDATES_PACKAGES,
                    ),
                )
            }
        }

        // 6. Regular Calendar & Next Alarm
        if (enabled(SmartSpaceProviderId.CALENDAR_ALARM)) {
            val cb = boost(SmartSpaceProviderId.CALENDAR_ALARM)
            if (input.calendarTitle.isNotBlank() && !input.calendarIsUrgent) {
                addUnique(
                    AtAGlanceCard(
                        id = "cal_next",
                        kind = AtAGlanceCardKind.CALENDAR,
                        headline = input.calendarTitle.trim(),
                        subtitle = listOf(input.calendarDetail, input.weatherTempLabel).filter(String::isNotBlank).joinToString(" · "),
                        priority = PRIORITY_CONTEXT + 5 + cb,
                        iconKey = "calendar",
                        actionKind = AtAGlanceActionKind.OPEN_CALENDAR,
                        providerId = SmartSpaceProviderId.CALENDAR_ALARM,
                    ),
                )
            }
            if (input.nextAlarmLabel.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "next_alarm",
                        kind = AtAGlanceCardKind.ALARM,
                        headline = SmartSpaceCopy.nextAlarm(input.nextAlarmLabel, de),
                        subtitle = input.dateLabel,
                        priority = PRIORITY_CONTEXT - 2 + cb,
                        iconKey = "alarm",
                        actionKind = AtAGlanceActionKind.OPEN_ALARM,
                        providerId = SmartSpaceProviderId.CALENDAR_ALARM,
                    ),
                )
            }
        }

        // 7. Commute / Transit & Fitness
        if (enabled(SmartSpaceProviderId.COMMUTE_FITNESS)) {
            val tb = boost(SmartSpaceProviderId.COMMUTE_FITNESS)
            if (input.commuteSummary.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "commute_next",
                        kind = AtAGlanceCardKind.COMMUTE,
                        headline = input.commuteSummary.trim(),
                        subtitle = if (input.stepsCount > 500) SmartSpaceCopy.steps(input.stepsCount, de) else "",
                        priority = PRIORITY_CONTEXT + 4 + tb,
                        iconKey = "transit",
                        actionKind = AtAGlanceActionKind.OPEN_OVERVIEW_SHEET,
                        providerId = SmartSpaceProviderId.COMMUTE_FITNESS,
                    ),
                )
            }
        }

        // 8. Device & System status (Flashlight, Low Battery, BT, DND)
        if (enabled(SmartSpaceProviderId.DEVICE_SYSTEM)) {
            val db = boost(SmartSpaceProviderId.DEVICE_SYSTEM)
            if (input.flashlightOn) {
                addUnique(
                    AtAGlanceCard(
                        id = "flashlight_on",
                        kind = AtAGlanceCardKind.DEVICE_STATUS,
                        headline = SmartSpaceCopy.flashlightOn(de),
                        subtitle = SmartSpaceCopy.tapToTurnOff(de),
                        priority = PRIORITY_LIVE + 1 + db,
                        iconKey = "flashlight",
                        actionLabel = SmartSpaceCopy.turnOffAction(de),
                        actionKind = AtAGlanceActionKind.TOGGLE_FLASHLIGHT,
                        providerId = SmartSpaceProviderId.DEVICE_SYSTEM,
                    ),
                )
            } else if (input.batteryPct in 1..SmartSpaceSignalsBridge.LOW_BATTERY_CHIP_THRESHOLD && !input.isCharging) {
                addUnique(
                    AtAGlanceCard(
                        id = "low_battery",
                        kind = AtAGlanceCardKind.DEVICE_STATUS,
                        headline = SmartSpaceCopy.lowBattery(input.batteryPct, de),
                        priority = PRIORITY_LIVE - 2 + db,
                        iconKey = "battery",
                        actionKind = AtAGlanceActionKind.OPEN_OVERVIEW_SHEET,
                        isUrgent = input.batteryPct <= SmartSpaceSignalsBridge.CRITICAL_BATTERY_THRESHOLD,
                        providerId = SmartSpaceProviderId.DEVICE_SYSTEM,
                    ),
                )
            } else if (input.isCharging && input.chargeEtaMin > 0 && input.batteryPct in 1..99) {
                addUnique(
                    AtAGlanceCard(
                        id = "charging_eta",
                        kind = AtAGlanceCardKind.DEVICE_STATUS,
                        headline = SmartSpaceCopy.chargingEta(input.batteryPct, input.chargeEtaMin, de),
                        priority = PRIORITY_CONTEXT - 8 + db,
                        iconKey = "battery",
                        actionKind = AtAGlanceActionKind.OPEN_OVERVIEW_SHEET,
                        providerId = SmartSpaceProviderId.DEVICE_SYSTEM,
                    ),
                )
            }
            if (input.btDeviceName.isNotBlank() && input.btDeviceBatteryPct in 0..100) {
                addUnique(
                    AtAGlanceCard(
                        id = "bt_device",
                        kind = AtAGlanceCardKind.DEVICE_STATUS,
                        headline = SmartSpaceCopy.btConnected(input.btDeviceName, input.btDeviceBatteryPct),
                        priority = PRIORITY_CONTEXT - 10 + db,
                        iconKey = "bluetooth",
                        actionKind = AtAGlanceActionKind.OPEN_OVERVIEW_SHEET,
                        providerId = SmartSpaceProviderId.DEVICE_SYSTEM,
                    ),
                )
            }
        }

        val hasWeather = input.weatherTempLabel.isNotBlank() && enabled(SmartSpaceProviderId.WEATHER)
        val anchorChips = SmartSpaceSignalsBridge.buildInlineChips(input, de, maxChips = 3)
        val chipLabelsLower = anchorChips.map { it.label.trim().lowercase() }.toSet()
        val anchorSub = buildList {
            when {
                hasWeather -> {
                    add(input.weatherTempLabel)
                    if (input.weatherConditionLabel.isNotBlank()) add(input.weatherConditionLabel)
                    if (input.weatherHighLowLabel.isNotBlank()) add(input.weatherHighLowLabel)
                }
                enabled(SmartSpaceProviderId.CALENDAR_ALARM) && input.calendarTitle.isNotBlank() -> {
                    add(input.calendarTitle.trim())
                }
                enabled(SmartSpaceProviderId.CALENDAR_ALARM) && input.nextAlarmLabel.isNotBlank() -> {
                    add(if (de) "Wecker ${input.nextAlarmLabel}" else "Alarm ${input.nextAlarmLabel}")
                }
                enabled(SmartSpaceProviderId.DEVICE_SYSTEM) && input.isCharging && input.batteryPct in 1..100 -> {
                    val eta = if (input.chargeEtaMin > 0) " · ${input.chargeEtaMin}m" else ""
                    add("${input.batteryPct}%$eta")
                }
                enabled(SmartSpaceProviderId.DEVICE_SYSTEM) && input.batteryPct in 1..100 -> {
                    add("${input.batteryPct}%")
                }
                else -> {
                    add(SmartSpaceSignalsBridge.timeOfDayGreeting(input.hourOfDay, de))
                }
            }
            if (input.haConfigured && input.showSmartHomeInlineChip && enabled(SmartSpaceProviderId.SMART_HOME)) {
                if (input.climateTempLabel.isNotBlank() && input.climateTempLabel.trim().lowercase() !in chipLabelsLower) {
                    add(input.climateTempLabel)
                }
            }
        }.filter { part -> part.isNotBlank() && part.trim().lowercase() !in chipLabelsLower }
            .joinToString(" · ")

        val anchorIconKey = SmartSpaceSignalsBridge.smartAnchorIconKey(
            hasWeather = hasWeather,
            hourOfDay = input.hourOfDay,
            airplaneMode = input.airplaneMode,
            lightsOnCount = if (input.haConfigured && enabled(SmartSpaceProviderId.SMART_HOME)) input.lightsOnCount else 0,
        )

        addUnique(
            AtAGlanceCard(
                id = "anchor_date",
                kind = AtAGlanceCardKind.DATE_WEATHER,
                headline = input.dateLabel.ifBlank { input.timeLabel },
                subtitle = anchorSub,
                priority = PRIORITY_CONTEXT + 1,
                iconKey = anchorIconKey,
                actionKind = AtAGlanceActionKind.OPEN_AT_A_GLANCE,
                providerId = SmartSpaceProviderId.WEATHER,
                chips = anchorChips,
            ),
        )

        if (input.unreadNotificationCount > 0 && input.aiDigestHeadline.isBlank() && enabled(SmartSpaceProviderId.MEDIA_CONTINUITY_AI)) {
            addUnique(
                AtAGlanceCard(
                    id = "unread_messages",
                    kind = AtAGlanceCardKind.AI_DIGEST,
                    headline = SmartSpaceCopy.unreadHeadline(input.unreadNotificationCount, input.unreadAppLabels, de),
                    subtitle = if (de) "Tippen zum Öffnen" else "Tap to review",
                    priority = PRIORITY_CONTEXT - 1 + boost(SmartSpaceProviderId.MEDIA_CONTINUITY_AI),
                    iconKey = "notifications",
                    actionKind = AtAGlanceActionKind.OPEN_AI_DIGEST,
                    providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                ),
            )
        }

        // 10. Media / AI Digest / Hermes Tasks
        if (enabled(SmartSpaceProviderId.MEDIA_CONTINUITY_AI)) {
            val mb = boost(SmartSpaceProviderId.MEDIA_CONTINUITY_AI)
            if (input.aiDigestHeadline.isNotBlank()) {
                val extra = if (input.aiDigestExtraCount > 0) " · ${SmartSpaceCopy.moreDigest(input.aiDigestExtraCount, de)}" else ""
                addUnique(
                    AtAGlanceCard(
                        id = "ai_digest",
                        kind = AtAGlanceCardKind.AI_DIGEST,
                        headline = input.aiDigestHeadline.trim(),
                        subtitle = (input.aiDigestDetail.trim() + extra).trim(),
                        priority = PRIORITY_CONTEXT - 3 + mb,
                        iconKey = "digest",
                        actionKind = AtAGlanceActionKind.OPEN_AI_DIGEST,
                        providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                    ),
                )
            }
            if (input.catchUpNewEpisodesCount > 0 || input.catchUpNewEpisodeTitle.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "catch_up_new_ep",
                        kind = AtAGlanceCardKind.MEDIA_PLAYING,
                        headline = SmartSpaceCopy.newEpisodes(input.catchUpNewEpisodesCount.coerceAtLeast(1), input.catchUpNewEpisodeTitle.trim(), de),
                        subtitle = if (de) "Jellyfin · Neue Folge" else "Jellyfin · Catch Up",
                        priority = PRIORITY_CONTEXT - 3 + mb,
                        iconKey = "media",
                        actionKind = AtAGlanceActionKind.OPEN_MEDIA,
                        providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                    ),
                )
            }
            if (input.mediaNowPlayingTitle.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "media_now",
                        kind = AtAGlanceCardKind.MEDIA_PLAYING,
                        headline = input.mediaNowPlayingTitle.trim(),
                        subtitle = input.mediaNowPlayingSubtitle.trim(),
                        priority = PRIORITY_CONTEXT - 4 + mb,
                        iconKey = "media",
                        actionKind = AtAGlanceActionKind.OPEN_MEDIA,
                        providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                    ),
                )
            }
            if (input.hermesActiveTasks > 0) {
                addUnique(
                    AtAGlanceCard(
                        id = "hermes_tasks",
                        kind = AtAGlanceCardKind.HERMES_AGY,
                        headline = SmartSpaceCopy.hermesTasks(input.hermesActiveTasks, de),
                        subtitle = input.aiStatusLabel.ifBlank { "Hermes" },
                        priority = PRIORITY_CONTEXT - 5 + mb,
                        iconKey = "hermes",
                        actionKind = AtAGlanceActionKind.OPEN_HERMES,
                        providerId = SmartSpaceProviderId.MEDIA_CONTINUITY_AI,
                    ),
                )
            }
        }

        // 11. Breaking News & Finance threshold alerts
        if (enabled(SmartSpaceProviderId.NEWS_FINANCE)) {
            val nb = boost(SmartSpaceProviderId.NEWS_FINANCE)
            if (input.financeAlertSymbol.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "finance_alert_${input.financeAlertSymbol}",
                        kind = AtAGlanceCardKind.FINANCE_ALERT,
                        headline = SmartSpaceCopy.financeAlert(input.financeAlertSymbol, de),
                        subtitle = input.financeAlertDetail,
                        priority = PRIORITY_CONTEXT + 3 + nb,
                        iconKey = "finance",
                        actionKind = AtAGlanceActionKind.OPEN_OVERVIEW_SHEET,
                        providerId = SmartSpaceProviderId.NEWS_FINANCE,
                    ),
                )
            }
            if (input.breakingNewsTitle.isNotBlank()) {
                addUnique(
                    AtAGlanceCard(
                        id = "breaking_news",
                        kind = AtAGlanceCardKind.BREAKING_NEWS,
                        headline = input.breakingNewsTitle.trim(),
                        subtitle = listOf(SmartSpaceCopy.breakingNews(de), input.breakingNewsSource).filter(String::isNotBlank).joinToString(" · "),
                        priority = PRIORITY_CONTEXT - 9 + nb,
                        iconKey = "news",
                        actionKind = AtAGlanceActionKind.OPEN_NEWS_ARTICLE,
                        actionTarget = input.breakingNewsUrl,
                        providerId = SmartSpaceProviderId.NEWS_FINANCE,
                    ),
                )
            }
        }

        return candidates.sortedByDescending { it.priority }.take(input.maxCards.coerceIn(1, 8))
    }
}
