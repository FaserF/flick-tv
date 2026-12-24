// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PhoneIconShape(val label: String) {
    CIRCLE("Circle"),
    SQUIRCLE("Squircle"),
    ROUNDED_SQUARE("Rounded"),
    TEARDROP("Teardrop"),
}

enum class PhoneSwipeDownAction(val label: String) {
    NOTIFICATIONS("Notifications"),
    UNIVERSAL_SEARCH("Universal Search"),
    QUICK_SETTINGS("Quick Settings"),
    SMART_HOME("Smart Home"),
}

enum class PhoneDoubleTapAction(val label: String) {
    LOCK_SCREEN("Lock Screen"),
    HERMES_AI("Ask Hermes / Gemini"),
    HA_QUICK_CONTROL("Smart Home"),
    NONE("Disabled"),
}

@Immutable
data class PhoneLauncherConfig(
    val autoDpiGrid: Boolean = true,
    val gridColumns: Int = 4,
    val gridRows: Int = 5,
    val dockSlots: Int = 5,
    val compactMargins: Boolean = false,
    val oneHandReachability: Boolean = true,
    val iconShape: PhoneIconShape = PhoneIconShape.SQUIRCLE,
    val themedIcons: Boolean = false,
    val iconScale: Float = 1.0f,
    val showHomeLabels: Boolean = true,
    val showDrawerLabels: Boolean = true,
    val showNotificationDots: Boolean = true,
    val hybridHotseatEnabled: Boolean = true,
    val drawerAutoKeyboard: Boolean = false,
    val drawerCategoryChips: Boolean = true,
    val drawerAiCategorization: Boolean = true,
    val hiddenPackages: Set<String> = emptySet(),
    val swipeDownAction: PhoneSwipeDownAction = PhoneSwipeDownAction.NOTIFICATIONS,
    val doubleTapAction: PhoneDoubleTapAction = PhoneDoubleTapAction.LOCK_SCREEN,
    val swipeOnIconEnabled: Boolean = true,
    val qsbShowVoice: Boolean = true,
    val qsbShowLensQr: Boolean = true,
    val qsbShowAi: Boolean = true,
    val lockPromptShown: Boolean = false,
)

class PhoneLauncherPrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<PhoneLauncherConfig> = _state.asStateFlow()

    val current: PhoneLauncherConfig get() = _state.value

    private fun load(): PhoneLauncherConfig = PhoneLauncherConfig(
        autoDpiGrid = prefs.getBoolean(K_AUTO_DPI, true),
        gridColumns = prefs.getInt(K_COLS, 4).coerceIn(4, 8),
        gridRows = prefs.getInt(K_ROWS, 5).coerceIn(4, 10),
        dockSlots = prefs.getInt(K_DOCK_SLOTS, 5).coerceIn(4, 7),
        compactMargins = prefs.getBoolean(K_COMPACT_MARGINS, false),
        oneHandReachability = prefs.getBoolean(K_REACHABILITY, true),
        iconShape = parseEnum(prefs.getString(K_SHAPE, null), PhoneIconShape.SQUIRCLE),
        themedIcons = prefs.getBoolean(K_THEMED, false),
        iconScale = prefs.getFloat(K_SCALE, 1.0f).coerceIn(0.75f, 1.25f),
        showHomeLabels = prefs.getBoolean(K_HOME_LABELS, true),
        showDrawerLabels = prefs.getBoolean(K_DRAWER_LABELS, true),
        showNotificationDots = prefs.getBoolean(K_DOTS, true),
        hybridHotseatEnabled = prefs.getBoolean(K_HYBRID_DOCK, true),
        drawerAutoKeyboard = prefs.getBoolean(K_AUTO_KB, false),
        drawerCategoryChips = prefs.getBoolean(K_CAT_CHIPS, true),
        drawerAiCategorization = prefs.getBoolean(K_AI_CAT, true),
        hiddenPackages = prefs.getStringSet(K_HIDDEN, emptySet()).orEmpty().toSet(),
        swipeDownAction = parseEnum(prefs.getString(K_SWIPE_DOWN, null), PhoneSwipeDownAction.NOTIFICATIONS),
        doubleTapAction = parseEnum(prefs.getString(K_DOUBLE_TAP, null), PhoneDoubleTapAction.LOCK_SCREEN),
        swipeOnIconEnabled = prefs.getBoolean(K_SWIPE_ICON, true),
        qsbShowVoice = prefs.getBoolean(K_QSB_VOICE, true),
        qsbShowLensQr = prefs.getBoolean(K_QSB_QR, true),
        qsbShowAi = prefs.getBoolean(K_QSB_AI, true),
        lockPromptShown = prefs.getBoolean(K_LOCK_PROMPT, false),
    )

    fun update(transform: (PhoneLauncherConfig) -> PhoneLauncherConfig) {
        val next = transform(_state.value).let { cfg ->
            cfg.copy(
                gridColumns = cfg.gridColumns.coerceIn(4, 8),
                gridRows = cfg.gridRows.coerceIn(4, 10),
                dockSlots = cfg.dockSlots.coerceIn(4, 7),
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
            .putFloat(K_SCALE, next.iconScale)
            .putBoolean(K_HOME_LABELS, next.showHomeLabels)
            .putBoolean(K_DRAWER_LABELS, next.showDrawerLabels)
            .putBoolean(K_DOTS, next.showNotificationDots)
            .putBoolean(K_HYBRID_DOCK, next.hybridHotseatEnabled)
            .putBoolean(K_AUTO_KB, next.drawerAutoKeyboard)
            .putBoolean(K_CAT_CHIPS, next.drawerCategoryChips)
            .putBoolean(K_AI_CAT, next.drawerAiCategorization)
            .putStringSet(K_HIDDEN, next.hiddenPackages)
            .putString(K_SWIPE_DOWN, next.swipeDownAction.name)
            .putString(K_DOUBLE_TAP, next.doubleTapAction.name)
            .putBoolean(K_SWIPE_ICON, next.swipeOnIconEnabled)
            .putBoolean(K_QSB_VOICE, next.qsbShowVoice)
            .putBoolean(K_QSB_QR, next.qsbShowLensQr)
            .putBoolean(K_QSB_AI, next.qsbShowAi)
            .putBoolean(K_LOCK_PROMPT, next.lockPromptShown)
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
            .put("phone_home_labels", c.showHomeLabels)
            .put("phone_drawer_labels", c.showDrawerLabels)
            .put("phone_notif_dots", c.showNotificationDots)
            .put("phone_hybrid_dock", c.hybridHotseatEnabled)
            .put("phone_drawer_ai_cat", c.drawerAiCategorization)
            .put("phone_swipe_down", c.swipeDownAction.name)
            .put("phone_double_tap", c.doubleTapAction.name)
            .put("phone_qsb_voice", c.qsbShowVoice)
            .put("phone_qsb_qr", c.qsbShowLensQr)
            .put("phone_qsb_ai", c.qsbShowAi)
    }

    fun applySyncPatch(obj: org.json.JSONObject) = update { cur ->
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
            showHomeLabels = if (obj.has("phone_home_labels")) obj.optBoolean("phone_home_labels", cur.showHomeLabels) else cur.showHomeLabels,
            showDrawerLabels = if (obj.has("phone_drawer_labels")) obj.optBoolean("phone_drawer_labels", cur.showDrawerLabels) else cur.showDrawerLabels,
            showNotificationDots = if (obj.has("phone_notif_dots")) obj.optBoolean("phone_notif_dots", cur.showNotificationDots) else cur.showNotificationDots,
            hybridHotseatEnabled = if (obj.has("phone_hybrid_dock")) obj.optBoolean("phone_hybrid_dock", cur.hybridHotseatEnabled) else cur.hybridHotseatEnabled,
            drawerAiCategorization = if (obj.has("phone_drawer_ai_cat")) obj.optBoolean("phone_drawer_ai_cat", cur.drawerAiCategorization) else cur.drawerAiCategorization,
            swipeDownAction = if (obj.has("phone_swipe_down")) parseEnum(obj.optString("phone_swipe_down"), cur.swipeDownAction) else cur.swipeDownAction,
            doubleTapAction = if (obj.has("phone_double_tap")) parseEnum(obj.optString("phone_double_tap"), cur.doubleTapAction) else cur.doubleTapAction,
            qsbShowVoice = if (obj.has("phone_qsb_voice")) obj.optBoolean("phone_qsb_voice", cur.qsbShowVoice) else cur.qsbShowVoice,
            qsbShowLensQr = if (obj.has("phone_qsb_qr")) obj.optBoolean("phone_qsb_qr", cur.qsbShowLensQr) else cur.qsbShowLensQr,
            qsbShowAi = if (obj.has("phone_qsb_ai")) obj.optBoolean("phone_qsb_ai", cur.qsbShowAi) else cur.qsbShowAi,
        )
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
        private const val K_SCALE = "icon_scale"
        private const val K_HOME_LABELS = "home_labels"
        private const val K_DRAWER_LABELS = "drawer_labels"
        private const val K_DOTS = "notif_dots"
        private const val K_HYBRID_DOCK = "hybrid_dock"
        private const val K_AUTO_KB = "drawer_auto_kb"
        private const val K_CAT_CHIPS = "drawer_cat_chips"
        private const val K_AI_CAT = "drawer_ai_categorization"
        private const val K_HIDDEN = "hidden_pkgs"
        private const val K_SWIPE_DOWN = "swipe_down"
        private const val K_DOUBLE_TAP = "double_tap"
        private const val K_SWIPE_ICON = "swipe_icon"
        private const val K_QSB_VOICE = "qsb_voice"
        private const val K_QSB_QR = "qsb_qr"
        private const val K_QSB_AI = "qsb_ai"
        private const val K_LOCK_PROMPT = "lock_prompt_shown"

        @Volatile
        private var cached: PhoneLauncherPrefsStore? = null

        fun get(context: Context): PhoneLauncherPrefsStore =
            cached ?: synchronized(this) {
                cached ?: PhoneLauncherPrefsStore(context.applicationContext).also { cached = it }
            }
    }
}
