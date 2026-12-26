package app.flick.tv.home

internal enum class SmartWidgetId {
    AT_A_GLANCE,
    WEATHER,
    CALENDAR,
    HOME_CONTROLS,
    MEDIA_NOW_PLAYING,
    QUICK_ACTIONS,
    PRIVATE_DNS,
    TAILSCALE,
    DBF_DEPARTURES,
    FINANCE_HUB,
    OPENWRT,
    SHIELD_DNS,
    AEGIS_BOT,
    PAPERLESS_NGX,
    HERMES_AI,
    JELLYFIN_PICKS,
    LIVE_UPDATES,
    FLEET_STATUS,
}

internal data class SmartWidgetContext(
    val hourOfDay: Int,
    val hasActiveAlert: Boolean = false,
    val hasUpcomingEvent: Boolean = false,
    val isMediaPlaying: Boolean = false,
    val activeLightsCount: Int = 0,
)

internal data class SmartWidgetPrefs(
    val pinnedIds: Set<SmartWidgetId> = emptySet(),
    val hiddenIds: Set<SmartWidgetId> = emptySet(),
    val manualOrder: List<SmartWidgetId> = emptyList(),
)

/**
 * Context-aware ranking engine for Pixel-style Smart Widgets:
 * - Honors hidden widgets and explicit user pinning/manual order first.
 * - Dynamically boosts alerts, live playback, upcoming events, and evening lighting.
 */
internal fun rankSmartWidgets(
    ctx: SmartWidgetContext,
    prefs: SmartWidgetPrefs = SmartWidgetPrefs(),
): List<SmartWidgetId> {
    val visible = SmartWidgetId.entries.filter { it !in prefs.hiddenIds }
    if (visible.isEmpty()) return emptyList()

    val manualIndex = prefs.manualOrder.withIndex().associate { (i, id) -> id to i }
    return visible.sortedWith(
        compareByDescending<SmartWidgetId> { it in prefs.pinnedIds }
            .thenBy { manualIndex[it] ?: Int.MAX_VALUE }
            .thenByDescending { it == SmartWidgetId.AT_A_GLANCE }
            .thenByDescending { contextualPriorityScore(it, ctx) }
            .thenBy { it.ordinal },
    )
}

internal fun contextualPriorityScore(id: SmartWidgetId, ctx: SmartWidgetContext): Int = when (id) {
    SmartWidgetId.AT_A_GLANCE -> 100
    SmartWidgetId.HOME_CONTROLS -> when {
        ctx.hasActiveAlert -> 90
        ctx.hourOfDay in 18..23 || ctx.activeLightsCount > 0 -> 55
        else -> 35
    }
    SmartWidgetId.MEDIA_NOW_PLAYING -> if (ctx.isMediaPlaying) 85 else 30
    SmartWidgetId.CALENDAR -> when {
        ctx.hasUpcomingEvent -> 75
        ctx.hourOfDay in 6..11 -> 60
        else -> 25
    }
    SmartWidgetId.WEATHER -> if (ctx.hourOfDay in 6..18) 65 else 20
    SmartWidgetId.QUICK_ACTIONS -> 15
    SmartWidgetId.DBF_DEPARTURES -> if (ctx.hourOfDay in 6..9 || ctx.hourOfDay in 16..19) 78 else 32
    SmartWidgetId.PRIVATE_DNS -> 48
    SmartWidgetId.TAILSCALE -> 46
    SmartWidgetId.SHIELD_DNS -> 44
    SmartWidgetId.OPENWRT -> 38
    SmartWidgetId.AEGIS_BOT -> if (ctx.hasActiveAlert) 82 else 36
    SmartWidgetId.FINANCE_HUB -> if (ctx.hourOfDay in 18..22) 34 else 22
    SmartWidgetId.PAPERLESS_NGX -> 28
    SmartWidgetId.HERMES_AI -> 72
    SmartWidgetId.JELLYFIN_PICKS -> if (ctx.hourOfDay in 19..23) 68 else 30
    SmartWidgetId.LIVE_UPDATES -> if (ctx.hasActiveAlert) 92 else 58
    SmartWidgetId.FLEET_STATUS -> 40
}

internal fun greetingResKey(hourOfDay: Int): String = when (hourOfDay.mod(24)) {
    in 5..11 -> "morning"
    in 12..17 -> "afternoon"
    in 18..22 -> "evening"
    else -> "night"
}
