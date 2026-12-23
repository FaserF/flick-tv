package app.flick.tv.home

import android.content.Context

internal object SmartWidgetPrefsStore {
    private const val PREFS_NAME = "smart_widget_prefs"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_HIDDEN = "hidden_ids"
    private const val KEY_ORDER = "manual_order"

    fun load(context: Context): SmartWidgetPrefs {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pinned = parseIds(sp.getString(KEY_PINNED, "").orEmpty()).toSet()
        val hidden = parseIds(sp.getString(KEY_HIDDEN, "").orEmpty()).toSet()
        val order = parseIds(sp.getString(KEY_ORDER, "").orEmpty())
        return SmartWidgetPrefs(pinnedIds = pinned, hiddenIds = hidden, manualOrder = order)
    }

    fun save(context: Context, prefs: SmartWidgetPrefs) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PINNED, prefs.pinnedIds.joinToString(",") { it.name })
            .putString(KEY_HIDDEN, prefs.hiddenIds.joinToString(",") { it.name })
            .putString(KEY_ORDER, prefs.manualOrder.joinToString(",") { it.name })
            .apply()
    }

    fun reset(context: Context): SmartWidgetPrefs {
        val empty = SmartWidgetPrefs()
        save(context, empty)
        return empty
    }

    private fun parseIds(csv: String): List<SmartWidgetId> =
        csv.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { name -> SmartWidgetId.entries.firstOrNull { it.name == name } }
}
