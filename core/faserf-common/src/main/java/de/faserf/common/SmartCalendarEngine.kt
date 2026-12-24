package de.faserf.common

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class CalendarEventItem(
    val title: String,
    val description: String = "",
    val location: String = "",
    val startEpochMs: Long,
    val endEpochMs: Long = startEpochMs,
    val isAllDay: Boolean = false,
)

data class SmartCalendarSummary(
    val primaryTitle: String,
    val primaryDetail: String,
    val badge: String,
    val accentHex: String,
    val upcomingLines: List<String> = emptyList(),
    val isUrgent: Boolean = false,
)

/**
 * Intelligent calendar filter & formatter shared by Launcher Smart Feed, Universal Widgets,
 * and Screensaver:
 *  - Hides today's all-day waste collection events after 09:00 local time (already collected)
 *  - Highlights tomorrow's waste collection actively starting at 17:00 ("Morgen früh: Tonne rausstellen")
 *  - Shows descriptions, locations, and the next 2–3 upcoming events for all-day / regular entries
 */
object SmartCalendarEngine {
    private val wasteKeywords = listOf(
        "restmüll", "restmuell", "gelber sack", "gelbe tonne", "papier", "papiertonne",
        "biomüll", "biomuell", "biotonne", "müll", "muell", "abfuhr", "sperrmüll", "tonne",
    )

    fun isWasteEvent(title: String): Boolean {
        val lower = title.trim().lowercase(Locale.ROOT)
        return wasteKeywords.any { lower.contains(it) }
    }

    fun summarize(
        events: List<CalendarEventItem>,
        nowEpochMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.GERMANY,
    ): SmartCalendarSummary? {
        val nowCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = nowEpochMs }
        val hour = nowCal.get(Calendar.HOUR_OF_DAY)
        val todayKey = dayKey(nowCal)
        val tomorrowCal = Calendar.getInstance(timeZone, locale).apply {
            timeInMillis = nowEpochMs
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val tomorrowKey = dayKey(tomorrowCal)

        val relevant = events
            .filter { ev ->
                if (ev.title.isBlank()) return@filter false
                val evCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = ev.startEpochMs }
                val evDay = dayKey(evCal)
                // Already collected waste this morning? Skip after 09:00!
                if (isWasteEvent(ev.title) && evDay == todayKey && hour >= 9) return@filter false
                // Past non-all-day or past day events
                if (evDay < todayKey) return@filter false
                if (!ev.isAllDay && ev.endEpochMs < nowEpochMs) return@filter false
                true
            }
            .sortedBy { it.startEpochMs }

        val primary = relevant.firstOrNull() ?: return null
        val primaryCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = primary.startEpochMs }
        val primaryDay = dayKey(primaryCal)
        val waste = isWasteEvent(primary.title)

        val dateFmt = SimpleDateFormat(if (locale.language.equals("de", true)) "EEE, dd.MM." else "EEE, MMM d", locale).apply { this.timeZone = timeZone }
        val timeFmt = SimpleDateFormat("HH:mm", locale).apply { this.timeZone = timeZone }
        val isDe = locale.language.equals("de", ignoreCase = true)

        val (badge, detail, accent, urgent) = when {
            waste && primaryDay == todayKey && hour < 9 -> Quad(
                if (isDe) "HEUTE FRÜH" else "THIS MORNING",
                if (isDe) "Abholung heute Morgen — Tonne draußen prüfen!" else "Collection this morning — check bin outside!",
                "#F97316",
                true,
            )
            waste && primaryDay == tomorrowKey && hour >= 17 -> Quad(
                if (isDe) "MORGEN FRÜH" else "TOMORROW AM",
                if (isDe) "Tonne rausstellen — ${primary.title}" else "Put bin out — ${primary.title}",
                "#FB923C",
                true,
            )
            primary.isAllDay -> {
                val baseDetail = listOf(primary.description.trim(), primary.location.trim())
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifBlank {
                        if (primaryDay == todayKey) (if (isDe) "Ganztägig heute" else "All day today")
                        else dateFmt.format(Date(primary.startEpochMs))
                    }
                Quad(if (isDe) "KALENDER · GANZTÄGIG" else "CALENDAR · ALL DAY", baseDetail, "#A78BFA", false)
            }
            else -> {
                val todayPrefix = if (isDe) "Heute" else "Today"
                val whenStr = if (primaryDay == todayKey) "$todayPrefix ${timeFmt.format(Date(primary.startEpochMs))}"
                else "${dateFmt.format(Date(primary.startEpochMs))} ${timeFmt.format(Date(primary.startEpochMs))}"
                val extra = listOf(primary.location.trim(), primary.description.trim())
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                Quad(if (isDe) "KALENDER" else "CALENDAR", if (extra.isNotBlank()) "$whenStr · $extra" else whenStr, "#818CF8", false)
            }
        }

        val upcoming = relevant.drop(1).take(3).map { ev ->
            val cal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = ev.startEpochMs }
            val prefix = when (dayKey(cal)) {
                todayKey -> if (isDe) "Heute" else "Today"
                tomorrowKey -> if (isDe) "Morgen" else "Tomorrow"
                else -> dateFmt.format(Date(ev.startEpochMs))
            }
            val desc = ev.description.trim().take(36)
            if (desc.isNotBlank()) "$prefix: ${ev.title} ($desc)" else "$prefix: ${ev.title}"
        }

        return SmartCalendarSummary(
            primaryTitle = primary.title,
            primaryDetail = detail,
            badge = badge,
            accentHex = accent,
            upcomingLines = upcoming,
            isUrgent = urgent,
        )
    }

    private fun dayKey(cal: Calendar): Int =
        cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)

    private data class Quad(val a: String, val b: String, val c: String, val d: Boolean)
}
