// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class PhoneLauncherConfig(
    val autoDpiGrid: Boolean = true,
    val gridColumns: Int = 4,
    val gridRows: Int = 5,
    val dockSlots: Int = 5,
    val compactMargins: Boolean = false,
    val oneHandReachability: Boolean = true,
    val iconShape: PhoneIconShape = PhoneIconShape.SQUIRCLE,
    val themedIcons: Boolean = true,
    val themedDrawerIcons: Boolean = false,
    val iconScale: Float = 1.0f,
    val iconSpacing: PhoneIconSpacing = PhoneIconSpacing.PIXEL,
    val showHomeLabels: Boolean = true,
    val showDrawerLabels: Boolean = true,
    val drawerAlphabetHeaders: Boolean = false,
    val showNotificationDots: Boolean = true,
    val hybridHotseatEnabled: Boolean = true,
    /** Number of rightmost dock slots reserved for AI suggestions (0=off, 1..7=count, -1=all). */
    val dockSuggestedCount: Int = 2,
    val dockSuggestionRingEnabled: Boolean = true,
    val pixelOnDeviceAiEnabled: Boolean = true,
    val drawerAutoKeyboard: Boolean = true,
    val drawerCategoryChips: Boolean = false,
    val drawerAiCategorization: Boolean = true,
    val homeAtAGlanceCompact: Boolean = true,
    val popupShowDiagnostics: Boolean = false,
    val popupShowBubbleAction: Boolean = true,
    val minusOneCalmMode: Boolean = true,
    val liveSearchGoogle: Boolean = true,
    val liveSearchMedia: Boolean = true,
    val liveSearchStore: Boolean = true,
    val liveSearchFinance: Boolean = true,
    val liveSearchPaperless: Boolean = true,
    val liveSearchInlineAi: Boolean = true,
    val hiddenPackages: Set<String> = emptySet(),
    val hiddenAppsAuthRequired: Boolean = false,
    val lockedPackages: Set<String> = emptySet(),
    val lockedFolderIds: Set<String> = emptySet(),
    val swipeDownAction: PhoneSwipeDownAction = PhoneSwipeDownAction.NOTIFICATIONS,
    val gestureSensitivity: PhoneGestureSensitivity = PhoneGestureSensitivity.BALANCED,
    val doubleTapAction: PhoneDoubleTapAction = PhoneDoubleTapAction.LOCK_SCREEN,
    val swipeOnIconEnabled: Boolean = true,
    val qsbShowVoice: Boolean = true,
    val qsbShowLensQr: Boolean = true,
    val qsbShowAi: Boolean = true,
    val qsbAiTarget: PhoneQsbAiTarget = PhoneQsbAiTarget.HERMES_AI,
    val qsbPosition: PhoneSearchBarPosition = PhoneSearchBarPosition.BOTTOM,
    val drawerSearchPosition: PhoneSearchBarPosition = PhoneSearchBarPosition.BOTTOM,
    val liveClockIconEnabled: Boolean = true,
    val liveUpdatesEnabled: Boolean = true,
    val publishLauncherLiveUpdates: Boolean = true,
    val lockPromptShown: Boolean = false,
    val clockStyle: PhoneClockStyle = PhoneClockStyle.AT_A_GLANCE,
    val dockStyle: PhoneDockStyle = PhoneDockStyle.PIXEL_TRANSPARENT,
    val folderStyle: PhoneFolderStyle = PhoneFolderStyle.MONET_TINTED,
    val folderColumns: Int = 3,
    val folderAutoClose: Boolean = true,
    val badgeStyle: PhoneBadgeStyle = PhoneBadgeStyle.DOT,
    val drawerOpacity: Float = 0.78f,
    val drawerColumns: Int = 4,
    val lockLayout: Boolean = false,
    val iconPackPackage: String = "",
) {
    /** Packages hidden or locked out of normal App Drawer, Search, and Suggestions. */
    val excludedPackages: Set<String> get() = hiddenPackages + lockedPackages
}

class PhoneLauncherPrefsStore(context: Context) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<PhoneLauncherConfig> = _state.asStateFlow()

    val current: PhoneLauncherConfig get() = _state.value

    fun resetToDefaults() {
        val defaults = PhoneLauncherConfig()
        prefs.edit()
            .clear()
            .putBoolean(K_UPDATES_TILE_DEFAULT_HIDDEN_V1, true)
            .putStringSet(K_HIDDEN, DEFAULT_HIDDEN_UPDATES_PACKAGES)
            .apply()
        _state.value = defaults.copy(hiddenPackages = DEFAULT_HIDDEN_UPDATES_PACKAGES)
    }

    private fun load(): PhoneLauncherConfig {
        val loadedHidden = prefs.getStringSet(K_HIDDEN, emptySet()).orEmpty().toSet()
        val migratedHidden = if (!prefs.getBoolean(K_UPDATES_TILE_DEFAULT_HIDDEN_V1, false)) {
            val withUpdates = loadedHidden + DEFAULT_HIDDEN_UPDATES_PACKAGES
            prefs.edit()
                .putStringSet(K_HIDDEN, withUpdates)
                .putBoolean(K_UPDATES_TILE_DEFAULT_HIDDEN_V1, true)
                .apply()
            withUpdates
        } else {
            loadedHidden
        }
        return PhoneLauncherConfig(
        autoDpiGrid = prefs.getBoolean(K_AUTO_DPI, true),
        gridColumns = prefs.getInt(K_COLS, 4).coerceIn(4, 8),
        gridRows = prefs.getInt(K_ROWS, 5).coerceIn(4, 10),
        dockSlots = prefs.getInt(K_DOCK_SLOTS, 5).coerceIn(4, 7),
        compactMargins = prefs.getBoolean(K_COMPACT_MARGINS, false),
        oneHandReachability = prefs.getBoolean(K_REACHABILITY, true),
        iconShape = parseEnum(prefs.getString(K_SHAPE, null), PhoneIconShape.SQUIRCLE),
        themedIcons = prefs.getBoolean(K_THEMED, true),
        themedDrawerIcons = prefs.getBoolean(K_THEMED_DRAWER, false),
        iconScale = prefs.getFloat(K_SCALE, 1.0f).coerceIn(0.75f, 1.25f),
        iconSpacing = parseEnum(prefs.getString(K_ICON_SPACING, null), PhoneIconSpacing.PIXEL),
        showHomeLabels = prefs.getBoolean(K_HOME_LABELS, true),
        showDrawerLabels = prefs.getBoolean(K_DRAWER_LABELS, true),
        drawerAlphabetHeaders = prefs.getBoolean(K_DRAWER_ALPHA_HEADERS, false),
        showNotificationDots = prefs.getBoolean(K_DOTS, true),
        hybridHotseatEnabled = prefs.getBoolean(K_HYBRID_DOCK, true),
        dockSuggestedCount = prefs.getInt(K_DOCK_SUGGESTED, 2).coerceIn(-1, 7),
        dockSuggestionRingEnabled = prefs.getBoolean(K_DOCK_RING, true),
        pixelOnDeviceAiEnabled = prefs.getBoolean(K_PIXEL_ON_DEVICE_AI, true),
        drawerAutoKeyboard = prefs.getBoolean(K_AUTO_KB, true),
        drawerCategoryChips = prefs.getBoolean(K_CAT_CHIPS, false),
        drawerAiCategorization = prefs.getBoolean(K_AI_CAT, true),
        homeAtAGlanceCompact = prefs.getBoolean(K_AAG_COMPACT, true),
        popupShowDiagnostics = prefs.getBoolean(K_POPUP_DIAG, false),
        popupShowBubbleAction = prefs.getBoolean(K_POPUP_BUBBLE, true),
        minusOneCalmMode = prefs.getBoolean(K_MINUS_ONE_CALM, true),
        liveSearchGoogle = prefs.getBoolean(K_LIVE_GOOGLE, true),
        liveSearchMedia = prefs.getBoolean(K_LIVE_MEDIA, true),
        liveSearchStore = prefs.getBoolean(K_LIVE_STORE, true),
        liveSearchFinance = prefs.getBoolean(K_LIVE_FINANCE, true),
        liveSearchPaperless = prefs.getBoolean(K_LIVE_PAPERLESS, true),
        liveSearchInlineAi = prefs.getBoolean(K_LIVE_INLINE_AI, true),
        hiddenPackages = migratedHidden,
        hiddenAppsAuthRequired = prefs.getBoolean(K_HIDDEN_AUTH, false),
        lockedPackages = prefs.getStringSet(K_LOCKED_PKGS, emptySet()).orEmpty().toSet(),
        lockedFolderIds = prefs.getStringSet(K_LOCKED_FOLDERS, emptySet()).orEmpty().toSet(),
        swipeDownAction = parseEnum(prefs.getString(K_SWIPE_DOWN, null), PhoneSwipeDownAction.NOTIFICATIONS),
        gestureSensitivity = parseEnum(prefs.getString(K_GESTURE_SENSITIVITY, null), PhoneGestureSensitivity.BALANCED),
        doubleTapAction = parseEnum(prefs.getString(K_DOUBLE_TAP, null), PhoneDoubleTapAction.LOCK_SCREEN),
        swipeOnIconEnabled = prefs.getBoolean(K_SWIPE_ICON, true),
        qsbShowVoice = prefs.getBoolean(K_QSB_VOICE, true),
        qsbShowLensQr = prefs.getBoolean(K_QSB_QR, true),
        qsbShowAi = prefs.getBoolean(K_QSB_AI, true),
        qsbAiTarget = parseEnum(prefs.getString(K_QSB_AI_TARGET, null), PhoneQsbAiTarget.HERMES_AI),
        qsbPosition = parseEnum(prefs.getString(K_QSB_POSITION, null), PhoneSearchBarPosition.BOTTOM),
        drawerSearchPosition = parseEnum(prefs.getString(K_DRAWER_SEARCH_POS, null), PhoneSearchBarPosition.BOTTOM),
        liveClockIconEnabled = prefs.getBoolean(K_LIVE_CLOCK_ICON, true),
        liveUpdatesEnabled = prefs.getBoolean(K_LIVE_UPDATES, true),
        publishLauncherLiveUpdates = prefs.getBoolean(K_PUBLISH_LIVE_UPDATES, true),
        lockPromptShown = prefs.getBoolean(K_LOCK_PROMPT, false),
        clockStyle = parseEnum(prefs.getString(K_CLOCK_STYLE, null), PhoneClockStyle.AT_A_GLANCE),
        dockStyle = parseEnum(prefs.getString(K_DOCK_STYLE, null), PhoneDockStyle.PIXEL_TRANSPARENT),
        folderStyle = parseEnum(prefs.getString(K_FOLDER_STYLE, null), PhoneFolderStyle.MONET_TINTED),
        folderColumns = prefs.getInt(K_FOLDER_COLS, 3).coerceIn(3, 4),
        folderAutoClose = prefs.getBoolean(K_FOLDER_AUTO_CLOSE, true),
        badgeStyle = parseEnum(prefs.getString(K_BADGE_STYLE, null), PhoneBadgeStyle.DOT),
        drawerOpacity = prefs.getFloat(K_DRAWER_OPACITY, 0.78f).coerceIn(0.45f, 1.0f),
        drawerColumns = prefs.getInt(K_DRAWER_COLS, 4).coerceIn(3, 6),
        lockLayout = prefs.getBoolean(K_LOCK_LAYOUT, false),
        iconPackPackage = prefs.getString(K_ICON_PACK, "").orEmpty(),
    )
    }

    fun update(transform: (PhoneLauncherConfig) -> PhoneLauncherConfig) {
        val next = transform(_state.value).let { cfg ->
            cfg.copy(
                gridColumns = cfg.gridColumns.coerceIn(4, 8),
                gridRows = cfg.gridRows.coerceIn(4, 10),
                dockSlots = cfg.dockSlots.coerceIn(4, 7),
                folderColumns = cfg.folderColumns.coerceIn(3, 4),
                iconScale = cfg.iconScale.coerceIn(0.75f, 1.25f),
            )
        }
        prefs.edit()
            .putBoolean(K_AUTO_DPI, next.autoDpiGrid)
            .putInt(K_COLS, next.gridColumns)
            .putInt(K_ROWS, next.gridRows)
            .putInt(K_DOCK_SLOTS, next.dockSlots)
            .putBoolean(K_COMPACT_MARGINS, next.compactMargins)
            .putBoolean(K_REACHABILITY, next.oneHandReachability)
            .putString(K_SHAPE, next.iconShape.name)
            .putBoolean(K_THEMED, next.themedIcons)
            .putBoolean(K_THEMED_DRAWER, next.themedDrawerIcons)
            .putFloat(K_SCALE, next.iconScale)
            .putString(K_ICON_SPACING, next.iconSpacing.name)
            .putBoolean(K_HOME_LABELS, next.showHomeLabels)
            .putBoolean(K_DRAWER_LABELS, next.showDrawerLabels)
            .putBoolean(K_DRAWER_ALPHA_HEADERS, next.drawerAlphabetHeaders)
            .putBoolean(K_DOTS, next.showNotificationDots)
            .putBoolean(K_HYBRID_DOCK, next.hybridHotseatEnabled)
            .putInt(K_DOCK_SUGGESTED, next.dockSuggestedCount.coerceIn(-1, 7))
            .putBoolean(K_DOCK_RING, next.dockSuggestionRingEnabled)
            .putBoolean(K_PIXEL_ON_DEVICE_AI, next.pixelOnDeviceAiEnabled)
            .putBoolean(K_AUTO_KB, next.drawerAutoKeyboard)
            .putBoolean(K_CAT_CHIPS, next.drawerCategoryChips)
            .putBoolean(K_AI_CAT, next.drawerAiCategorization)
            .putBoolean(K_AAG_COMPACT, next.homeAtAGlanceCompact)
            .putBoolean(K_POPUP_DIAG, next.popupShowDiagnostics)
            .putBoolean(K_POPUP_BUBBLE, next.popupShowBubbleAction)
            .putBoolean(K_MINUS_ONE_CALM, next.minusOneCalmMode)
            .putString(K_QSB_POSITION, next.qsbPosition.name)
            .putString(K_DRAWER_SEARCH_POS, next.drawerSearchPosition.name)
            .putBoolean(K_LIVE_GOOGLE, next.liveSearchGoogle)
            .putBoolean(K_LIVE_MEDIA, next.liveSearchMedia)
            .putBoolean(K_LIVE_STORE, next.liveSearchStore)
            .putBoolean(K_LIVE_FINANCE, next.liveSearchFinance)
            .putBoolean(K_LIVE_PAPERLESS, next.liveSearchPaperless)
            .putBoolean(K_LIVE_INLINE_AI, next.liveSearchInlineAi)
            .putStringSet(K_HIDDEN, next.hiddenPackages)
            .putBoolean(K_HIDDEN_AUTH, next.hiddenAppsAuthRequired)
            .putStringSet(K_LOCKED_PKGS, next.lockedPackages)
            .putStringSet(K_LOCKED_FOLDERS, next.lockedFolderIds)
            .putString(K_SWIPE_DOWN, next.swipeDownAction.name)
            .putString(K_GESTURE_SENSITIVITY, next.gestureSensitivity.name)
            .putString(K_DOUBLE_TAP, next.doubleTapAction.name)
            .putBoolean(K_SWIPE_ICON, next.swipeOnIconEnabled)
            .putBoolean(K_QSB_VOICE, next.qsbShowVoice)
            .putBoolean(K_QSB_QR, next.qsbShowLensQr)
            .putBoolean(K_QSB_AI, next.qsbShowAi)
            .putString(K_QSB_AI_TARGET, next.qsbAiTarget.name)
            .putBoolean(K_LIVE_CLOCK_ICON, next.liveClockIconEnabled)
            .putBoolean(K_LIVE_UPDATES, next.liveUpdatesEnabled)
            .putBoolean(K_PUBLISH_LIVE_UPDATES, next.publishLauncherLiveUpdates)
            .putBoolean(K_LOCK_PROMPT, next.lockPromptShown)
            .putString(K_CLOCK_STYLE, next.clockStyle.name)
            .putString(K_DOCK_STYLE, next.dockStyle.name)
            .putString(K_FOLDER_STYLE, next.folderStyle.name)
            .putInt(K_FOLDER_COLS, next.folderColumns.coerceIn(3, 4))
            .putBoolean(K_FOLDER_AUTO_CLOSE, next.folderAutoClose)
            .putString(K_BADGE_STYLE, next.badgeStyle.name)
            .putFloat(K_DRAWER_OPACITY, next.drawerOpacity.coerceIn(0.45f, 1.0f))
            .putInt(K_DRAWER_COLS, next.drawerColumns.coerceIn(3, 6))
            .putBoolean(K_LOCK_LAYOUT, next.lockLayout)
            .putString(K_ICON_PACK, next.iconPackPackage)
            .apply()
        _state.value = next
    }

    fun exportSyncJson(): org.json.JSONObject = current.let { c ->
        org.json.JSONObject()
            .put("phone_auto_dpi_grid", c.autoDpiGrid)
            .put("phone_grid_cols", c.gridColumns)
            .put("phone_grid_rows", c.gridRows)
            .put("phone_dock_slots", c.dockSlots)
            .put("phone_compact_margins", c.compactMargins)
            .put("phone_one_hand_reachability", c.oneHandReachability)
            .put("phone_icon_shape", c.iconShape.name)
            .put("phone_themed_icons", c.themedIcons)
            .put("phone_icon_scale", c.iconScale.toDouble())
            .put("phone_icon_spacing", c.iconSpacing.name)
            .put("phone_home_labels", c.showHomeLabels)
            .put("phone_drawer_labels", c.showDrawerLabels)
            .put("phone_drawer_alphabet_headers", c.drawerAlphabetHeaders)
            .put("phone_notif_dots", c.showNotificationDots)
            .put("phone_hybrid_dock", c.hybridHotseatEnabled)
            .put("phone_dock_suggested_count", c.dockSuggestedCount)
            .put("phone_pixel_on_device_ai", c.pixelOnDeviceAiEnabled)
            .put("phone_drawer_auto_keyboard", c.drawerAutoKeyboard)
            .put("phone_drawer_ai_cat", c.drawerAiCategorization)
            .put("phone_swipe_down", c.swipeDownAction.name)
            .put("phone_gesture_sensitivity", c.gestureSensitivity.name)
            .put("phone_double_tap", c.doubleTapAction.name)
            .put("phone_qsb_voice", c.qsbShowVoice)
            .put("phone_qsb_qr", c.qsbShowLensQr)
            .put("phone_qsb_ai", c.qsbShowAi)
            .put("phone_qsb_ai_target", c.qsbAiTarget.name)
            .put("phone_live_clock_icon", c.liveClockIconEnabled)
            .put("phone_live_updates", c.liveUpdatesEnabled)
            .put("phone_publish_live_updates", c.publishLauncherLiveUpdates)
            .put("phone_clock_style", c.clockStyle.name)
            .put("phone_dock_style", c.dockStyle.name)
            .put("phone_folder_style", c.folderStyle.name)
            .put("phone_folder_cols", c.folderColumns)
            .put("phone_folder_auto_close", c.folderAutoClose)
            .put("phone_badge_style", c.badgeStyle.name)
            .put("phone_drawer_opacity", c.drawerOpacity.toDouble())
            .put("phone_drawer_cols", c.drawerColumns)
            .put("phone_lock_layout", c.lockLayout)
            .put("phone_icon_pack", c.iconPackPackage)
            .put("phone_live_search_google", c.liveSearchGoogle)
            .put("phone_live_search_media", c.liveSearchMedia)
            .put("phone_live_search_store", c.liveSearchStore)
            .put("phone_live_search_finance", c.liveSearchFinance)
            .put("phone_live_search_paperless", c.liveSearchPaperless)
            .put("phone_live_search_inline_ai", c.liveSearchInlineAi)
            .put("discover_smartspace_v1", DiscoverAndSmartSpaceStore.get(appContext).exportSyncJson())
    }

    /** Full lossless export of every [PhoneLauncherConfig] property for v2 config backups. */
    fun exportFullJson(): org.json.JSONObject {
        val c = current
        return exportSyncJson()
            .put("phone_drawer_category_chips", c.drawerCategoryChips)
            .put("phone_swipe_on_icon", c.swipeOnIconEnabled)
            .put("phone_hidden_packages", org.json.JSONArray(c.hiddenPackages.sorted()))
            .put("phone_hidden_apps_auth_required", c.hiddenAppsAuthRequired)
            .put("phone_locked_packages", org.json.JSONArray(c.lockedPackages.sorted()))
            .put("phone_locked_folder_ids", org.json.JSONArray(c.lockedFolderIds.sorted()))
    }

    /** Applies a full or partial JSON config patch onto [PhoneLauncherPrefsStore]. */
    fun applyFullJson(obj: org.json.JSONObject) {
        applySyncPatch(obj)
        update { cur ->
            fun strSet(key: String, fallback: Set<String>): Set<String> {
                val arr = obj.optJSONArray(key) ?: return fallback
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
            }
            cur.copy(
                drawerCategoryChips = if (obj.has("phone_drawer_category_chips")) obj.optBoolean("phone_drawer_category_chips", cur.drawerCategoryChips) else cur.drawerCategoryChips,
                swipeOnIconEnabled = if (obj.has("phone_swipe_on_icon")) obj.optBoolean("phone_swipe_on_icon", cur.swipeOnIconEnabled) else cur.swipeOnIconEnabled,
                hiddenPackages = strSet("phone_hidden_packages", cur.hiddenPackages),
                hiddenAppsAuthRequired = if (obj.has("phone_hidden_apps_auth_required")) obj.optBoolean("phone_hidden_apps_auth_required", cur.hiddenAppsAuthRequired) else cur.hiddenAppsAuthRequired,
                lockedPackages = strSet("phone_locked_packages", cur.lockedPackages),
                lockedFolderIds = strSet("phone_locked_folder_ids", cur.lockedFolderIds),
            )
        }
    }

    fun applySyncPatch(obj: org.json.JSONObject) {
        obj.optJSONObject("discover_smartspace_v1")?.let { DiscoverAndSmartSpaceStore.get(appContext).applySyncPatch(it) }
        update { cur ->
        cur.copy(
            autoDpiGrid = if (obj.has("phone_auto_dpi_grid")) obj.optBoolean("phone_auto_dpi_grid", cur.autoDpiGrid) else cur.autoDpiGrid,
            gridColumns = if (obj.has("phone_grid_cols")) obj.optInt("phone_grid_cols", cur.gridColumns) else cur.gridColumns,
            gridRows = if (obj.has("phone_grid_rows")) obj.optInt("phone_grid_rows", cur.gridRows) else cur.gridRows,
            dockSlots = if (obj.has("phone_dock_slots")) obj.optInt("phone_dock_slots", cur.dockSlots) else cur.dockSlots,
            compactMargins = if (obj.has("phone_compact_margins")) obj.optBoolean("phone_compact_margins", cur.compactMargins) else cur.compactMargins,
            oneHandReachability = if (obj.has("phone_one_hand_reachability")) obj.optBoolean("phone_one_hand_reachability", cur.oneHandReachability) else cur.oneHandReachability,
            iconShape = if (obj.has("phone_icon_shape")) parseEnum(obj.optString("phone_icon_shape"), cur.iconShape) else cur.iconShape,
            themedIcons = if (obj.has("phone_themed_icons")) obj.optBoolean("phone_themed_icons", cur.themedIcons) else cur.themedIcons,
            iconScale = if (obj.has("phone_icon_scale")) obj.optDouble("phone_icon_scale", cur.iconScale.toDouble()).toFloat() else cur.iconScale,
            iconSpacing = if (obj.has("phone_icon_spacing")) parseEnum(obj.optString("phone_icon_spacing"), cur.iconSpacing) else cur.iconSpacing,
            showHomeLabels = if (obj.has("phone_home_labels")) obj.optBoolean("phone_home_labels", cur.showHomeLabels) else cur.showHomeLabels,
            showDrawerLabels = if (obj.has("phone_drawer_labels")) obj.optBoolean("phone_drawer_labels", cur.showDrawerLabels) else cur.showDrawerLabels,
            drawerAlphabetHeaders = if (obj.has("phone_drawer_alphabet_headers")) obj.optBoolean("phone_drawer_alphabet_headers", cur.drawerAlphabetHeaders) else cur.drawerAlphabetHeaders,
            showNotificationDots = if (obj.has("phone_notif_dots")) obj.optBoolean("phone_notif_dots", cur.showNotificationDots) else cur.showNotificationDots,
            hybridHotseatEnabled = if (obj.has("phone_hybrid_dock")) obj.optBoolean("phone_hybrid_dock", cur.hybridHotseatEnabled) else cur.hybridHotseatEnabled,
            dockSuggestedCount = if (obj.has("phone_dock_suggested_count")) obj.optInt("phone_dock_suggested_count", cur.dockSuggestedCount).coerceIn(-1, 7) else cur.dockSuggestedCount,
            pixelOnDeviceAiEnabled = if (obj.has("phone_pixel_on_device_ai")) obj.optBoolean("phone_pixel_on_device_ai", cur.pixelOnDeviceAiEnabled) else cur.pixelOnDeviceAiEnabled,
            drawerAutoKeyboard = if (obj.has("phone_drawer_auto_keyboard")) obj.optBoolean("phone_drawer_auto_keyboard", cur.drawerAutoKeyboard) else cur.drawerAutoKeyboard,
            drawerAiCategorization = if (obj.has("phone_drawer_ai_cat")) obj.optBoolean("phone_drawer_ai_cat", cur.drawerAiCategorization) else cur.drawerAiCategorization,
            swipeDownAction = if (obj.has("phone_swipe_down")) parseEnum(obj.optString("phone_swipe_down"), cur.swipeDownAction) else cur.swipeDownAction,
            gestureSensitivity = if (obj.has("phone_gesture_sensitivity")) parseEnum(obj.optString("phone_gesture_sensitivity"), cur.gestureSensitivity) else cur.gestureSensitivity,
            doubleTapAction = if (obj.has("phone_double_tap")) parseEnum(obj.optString("phone_double_tap"), cur.doubleTapAction) else cur.doubleTapAction,
            qsbShowVoice = if (obj.has("phone_qsb_voice")) obj.optBoolean("phone_qsb_voice", cur.qsbShowVoice) else cur.qsbShowVoice,
            qsbShowLensQr = if (obj.has("phone_qsb_qr")) obj.optBoolean("phone_qsb_qr", cur.qsbShowLensQr) else cur.qsbShowLensQr,
            qsbShowAi = if (obj.has("phone_qsb_ai")) obj.optBoolean("phone_qsb_ai", cur.qsbShowAi) else cur.qsbShowAi,
            qsbAiTarget = if (obj.has("phone_qsb_ai_target")) parseEnum(obj.optString("phone_qsb_ai_target"), cur.qsbAiTarget) else cur.qsbAiTarget,
            liveClockIconEnabled = if (obj.has("phone_live_clock_icon")) obj.optBoolean("phone_live_clock_icon", cur.liveClockIconEnabled) else cur.liveClockIconEnabled,
            liveUpdatesEnabled = if (obj.has("phone_live_updates")) obj.optBoolean("phone_live_updates", cur.liveUpdatesEnabled) else cur.liveUpdatesEnabled,
            publishLauncherLiveUpdates = if (obj.has("phone_publish_live_updates")) obj.optBoolean("phone_publish_live_updates", cur.publishLauncherLiveUpdates) else cur.publishLauncherLiveUpdates,
            clockStyle = if (obj.has("phone_clock_style")) parseEnum(obj.optString("phone_clock_style"), cur.clockStyle) else cur.clockStyle,
            dockStyle = if (obj.has("phone_dock_style")) parseEnum(obj.optString("phone_dock_style"), cur.dockStyle) else cur.dockStyle,
            folderStyle = if (obj.has("phone_folder_style")) parseEnum(obj.optString("phone_folder_style"), cur.folderStyle) else cur.folderStyle,
            folderColumns = if (obj.has("phone_folder_cols")) obj.optInt("phone_folder_cols", cur.folderColumns).coerceIn(3, 4) else cur.folderColumns,
            folderAutoClose = if (obj.has("phone_folder_auto_close")) obj.optBoolean("phone_folder_auto_close", cur.folderAutoClose) else cur.folderAutoClose,
            badgeStyle = if (obj.has("phone_badge_style")) parseEnum(obj.optString("phone_badge_style"), cur.badgeStyle) else cur.badgeStyle,
            drawerOpacity = if (obj.has("phone_drawer_opacity")) obj.optDouble("phone_drawer_opacity", cur.drawerOpacity.toDouble()).toFloat().coerceIn(0.45f, 1.0f) else cur.drawerOpacity,
            drawerColumns = if (obj.has("phone_drawer_cols")) obj.optInt("phone_drawer_cols", cur.drawerColumns).coerceIn(3, 6) else cur.drawerColumns,
            lockLayout = if (obj.has("phone_lock_layout")) obj.optBoolean("phone_lock_layout", cur.lockLayout) else cur.lockLayout,
            iconPackPackage = if (obj.has("phone_icon_pack")) obj.optString("phone_icon_pack", cur.iconPackPackage) else cur.iconPackPackage,
            liveSearchGoogle = if (obj.has("phone_live_search_google")) obj.optBoolean("phone_live_search_google", cur.liveSearchGoogle) else cur.liveSearchGoogle,
            liveSearchMedia = if (obj.has("phone_live_search_media")) obj.optBoolean("phone_live_search_media", cur.liveSearchMedia) else cur.liveSearchMedia,
            liveSearchStore = if (obj.has("phone_live_search_store")) obj.optBoolean("phone_live_search_store", cur.liveSearchStore) else cur.liveSearchStore,
            liveSearchFinance = if (obj.has("phone_live_search_finance")) obj.optBoolean("phone_live_search_finance", cur.liveSearchFinance) else cur.liveSearchFinance,
            liveSearchPaperless = if (obj.has("phone_live_search_paperless")) obj.optBoolean("phone_live_search_paperless", cur.liveSearchPaperless) else cur.liveSearchPaperless,
            liveSearchInlineAi = if (obj.has("phone_live_search_inline_ai")) obj.optBoolean("phone_live_search_inline_ai", cur.liveSearchInlineAi) else cur.liveSearchInlineAi,
        )
    }
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: fallback

    companion object {
        private const val PREFS_NAME = "phone_launcher_prefs_v2"
        private const val K_AUTO_DPI = "auto_dpi_grid"
        private const val K_COLS = "grid_cols"
        private const val K_ROWS = "grid_rows"
        private const val K_DOCK_SLOTS = "dock_slots"
        private const val K_COMPACT_MARGINS = "compact_margins"
        private const val K_REACHABILITY = "one_hand_reachability"
        private const val K_SHAPE = "icon_shape"
        private const val K_THEMED = "themed_icons"
        private const val K_THEMED_DRAWER = "themed_drawer_icons"
        private const val K_DOCK_RING = "dock_suggestion_ring"
        private const val K_AAG_COMPACT = "home_at_a_glance_compact"
        private const val K_POPUP_DIAG = "popup_show_diagnostics"
        private const val K_POPUP_BUBBLE = "popup_show_bubble"
        private const val K_MINUS_ONE_CALM = "minus_one_calm_mode"
        private const val K_QSB_POSITION = "qsb_position"
        private const val K_DRAWER_SEARCH_POS = "drawer_search_position"
        private const val K_SCALE = "icon_scale"
        private const val K_ICON_SPACING = "icon_spacing"
        private const val K_HOME_LABELS = "home_labels"
        private const val K_DRAWER_LABELS = "drawer_labels"
        private const val K_DRAWER_ALPHA_HEADERS = "drawer_alphabet_headers"
        private const val K_DOTS = "notif_dots"
        private const val K_HYBRID_DOCK = "hybrid_dock"
        private const val K_DOCK_SUGGESTED = "dock_suggested_count"
        private const val K_PIXEL_ON_DEVICE_AI = "pixel_on_device_ai"
        private const val K_AUTO_KB = "drawer_auto_kb"
        private const val K_CAT_CHIPS = "drawer_cat_chips"
        private const val K_AI_CAT = "drawer_ai_categorization"
        private const val K_HIDDEN = "hidden_pkgs"
        private const val K_UPDATES_TILE_DEFAULT_HIDDEN_V1 = "updates_tile_default_hidden_v1"
        private val DEFAULT_HIDDEN_UPDATES_PACKAGES = setOf(
            "de.faserf.virtual.updates",
            "virtual.faserf.updates",
        )
        private const val K_HIDDEN_AUTH = "hidden_apps_auth_required"
        private const val K_LOCKED_PKGS = "locked_pkgs"
        private const val K_LOCKED_FOLDERS = "locked_folder_ids"
        private const val K_SWIPE_DOWN = "swipe_down"
        private const val K_GESTURE_SENSITIVITY = "gesture_sensitivity"
        private const val K_DOUBLE_TAP = "double_tap"
        private const val K_SWIPE_ICON = "swipe_icon"
        private const val K_QSB_VOICE = "qsb_voice"
        private const val K_QSB_QR = "qsb_qr"
        private const val K_QSB_AI = "qsb_ai"
        private const val K_QSB_AI_TARGET = "qsb_ai_target"
        private const val K_LIVE_CLOCK_ICON = "live_clock_icon"
        private const val K_LIVE_UPDATES = "live_updates_enabled"
        private const val K_PUBLISH_LIVE_UPDATES = "publish_launcher_live_updates"
        private const val K_LOCK_PROMPT = "lock_prompt_shown"
        private const val K_CLOCK_STYLE = "clock_style"
        private const val K_DOCK_STYLE = "dock_style"
        private const val K_FOLDER_STYLE = "folder_style"
        private const val K_FOLDER_COLS = "folder_cols"
        private const val K_FOLDER_AUTO_CLOSE = "folder_auto_close"
        private const val K_BADGE_STYLE = "badge_style"
        private const val K_DRAWER_OPACITY = "drawer_opacity"
        private const val K_DRAWER_COLS = "drawer_cols"
        private const val K_LOCK_LAYOUT = "lock_layout"
        private const val K_ICON_PACK = "icon_pack_pkg"
        private const val K_LIVE_GOOGLE = "live_search_google"
        private const val K_LIVE_MEDIA = "live_search_media"
        private const val K_LIVE_STORE = "live_search_store"
        private const val K_LIVE_FINANCE = "live_search_finance"
        private const val K_LIVE_PAPERLESS = "live_search_paperless"
        private const val K_LIVE_INLINE_AI = "live_search_inline_ai"

        @Volatile
        private var cached: PhoneLauncherPrefsStore? = null

        fun get(context: Context): PhoneLauncherPrefsStore =
            cached ?: synchronized(this) {
                cached ?: PhoneLauncherPrefsStore(context.applicationContext).also { cached = it }
            }
    }
}
