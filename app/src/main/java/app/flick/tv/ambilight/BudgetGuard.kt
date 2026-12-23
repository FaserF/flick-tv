package app.flick.tv.ambilight

import android.content.Context
import java.time.LocalDate

enum class BudgetMode { FullSegments, WholeFallback, Paused }

interface BudgetBackingStore {
    fun getString(key: String, default: String): String
    fun getInt(key: String, default: Int): Int
    fun save(day: String, used: Int)
}

private class PrefsBudgetStore(context: Context) : BudgetBackingStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("faserf_ambilight_budget", Context.MODE_PRIVATE)

    override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun save(day: String, used: Int) {
        prefs.edit().putString("day", day).putInt("used", used).apply()
    }
}

/**
 * Daily HA segment command budget guard (protects cloud-backed strips like Govee ~10k cmds/day).
 * Resets automatically at local midnight.
 * - remaining >= 20% of budget -> [BudgetMode.FullSegments]
 * - 0 < remaining < 20%       -> [BudgetMode.WholeFallback] (1 command for parent entity)
 * - remaining == 0            -> [BudgetMode.Paused]
 */
class BudgetGuard internal constructor(
    private val store: BudgetBackingStore,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
) {
    constructor(context: Context) : this(PrefsBudgetStore(context), { LocalDate.now() })

    private var currentDay: String = store.getString("day", "")
    private var usedCount: Int = store.getInt("used", 0)

    @Synchronized
    private fun rollIfNewDay() {
        val today = todayProvider().toString()
        if (currentDay != today) {
            currentDay = today
            usedCount = 0
            store.save(currentDay, 0)
        }
    }

    @Synchronized
    fun used(): Int {
        rollIfNewDay()
        return usedCount
    }

    @Synchronized
    fun remaining(dailyBudget: Int): Int {
        rollIfNewDay()
        if (dailyBudget <= 0) return 0
        return (dailyBudget - usedCount).coerceAtLeast(0)
    }

    @Synchronized
    fun mode(dailyBudget: Int): BudgetMode {
        rollIfNewDay()
        if (dailyBudget <= 0) return BudgetMode.Paused
        val rem = (dailyBudget - usedCount).coerceAtLeast(0)
        return when {
            rem <= 0 -> BudgetMode.Paused
            rem * 5 < dailyBudget -> BudgetMode.WholeFallback
            else -> BudgetMode.FullSegments
        }
    }

    @Synchronized
    fun canConsume(dailyBudget: Int, cost: Int): Boolean {
        rollIfNewDay()
        if (dailyBudget <= 0) return false
        return usedCount + cost <= dailyBudget
    }

    @Synchronized
    fun record(cost: Int) {
        if (cost <= 0) return
        rollIfNewDay()
        usedCount += cost
        store.save(currentDay, usedCount)
    }
}
