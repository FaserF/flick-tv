package de.faserf.common

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class ActionableHaAlert(
    val entityId: String,
    val whatHappened: String,
    val whatItMeans: String,
    val whatToDo: String,
    val severity: String, // "critical" | "warning" | "info"
    val iconKey: String = "alert",
    val accentHex: String = "#FB7185",
    val quickActionLabel: String = "In HA öffnen",
    val quickActionType: String = "tab_ha",
)

/**
 * Translates raw Home Assistant alert/problem binary_sensors & sensors into clear,
 * human-readable German/English actionable guidance:
 *  - What happened?
 *  - What does it mean?
 *  - What should I do?
 * Includes a lightweight 2-hour local snooze store.
 */
object HaAlertInterpreter {
    private const val SNOOZE_DURATION_MS = 2 * 60 * 60 * 1000L
    private val snoozedUntil = ConcurrentHashMap<String, Long>()

    fun snooze(entityId: String, nowMs: Long = System.currentTimeMillis(), durationMs: Long = SNOOZE_DURATION_MS) {
        if (entityId.isBlank()) return
        snoozedUntil[entityId] = nowMs + durationMs
    }

    fun isSnoozed(entityId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = snoozedUntil[entityId] ?: return false
        if (nowMs >= until) {
            snoozedUntil.remove(entityId)
            return false
        }
        return true
    }

    fun clearSnoozes() {
        snoozedUntil.clear()
    }

    private val smokeCoRegex = Regex("""(?:^|[^a-z0-9])(smoke|rauch|carbon_monoxide|kohlenmonoxid|co_alarm|co_sensor)(?:$|[^a-z0-9])""")

    fun interpret(entityId: String, friendlyName: String, state: String): ActionableHaAlert {
        val rawName = friendlyName.ifBlank { entityId.substringAfter('.') }.trim()
        val combined = "$entityId $rawName $state".lowercase(Locale.ROOT)
        val deviceHint = rawName.split(" ").firstOrNull().orEmpty().ifBlank { "Gerät" }

        return when {
            combined.contains("water tank") || combined.contains("wassertank") ||
                (combined.contains("tank") && combined.contains("attachment")) -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Saugroboter $deviceHint: Wassertank nicht eingesetzt oder leer",
                whatItMeans = "Wischfunktion ist pausiert, bis der Tank wieder sitzt.",
                whatToDo = "Tank prüfen/auffüllen, hörbar einrasten & in HA bestätigen.",
                severity = "warning",
                accentHex = "#F59E0B",
            )
            combined.contains("dustbin") || combined.contains("staubbehälter") || combined.contains("mop") -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Saugroboter $deviceHint: Behälter/Mopp-Hinweis ($rawName)",
                whatItMeans = "Reinigung könnte eingeschränkt oder pausiert sein.",
                whatToDo = "Staubbehälter leeren bzw. Mopp-Aufsatz prüfen.",
                severity = "warning",
                accentHex = "#F59E0B",
            )
            smokeCoRegex.containsMatchIn(combined) -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Alarm: Rauch/CO erkannt ($rawName)",
                whatItMeans = "Potenziell kritischer Sicherheitsalarm im Haus!",
                whatToDo = "Sofort Bereich kontrollieren und lüften.",
                severity = "critical",
                accentHex = "#EF4444",
            )
            combined.contains("moisture") || combined.contains("water_leak") || combined.contains("leck") -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Wasseralarm: Feuchtigkeit erkannt ($rawName)",
                whatItMeans = "Mögliches Leck oder ausgetretenes Wasser.",
                whatToDo = "Quelle prüfen & ggf. Wasserzufuhr schließen.",
                severity = "critical",
                accentHex = "#EF4444",
            )
            combined.contains("battery") || combined.contains("akku") -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Akku niedrig: $rawName",
                whatItMeans = "Gerät könnte bald offline gehen.",
                whatToDo = "Batterie wechseln oder aufladen.",
                severity = "info",
                accentHex = "#FBBF24",
            )
            combined.contains("window") || combined.contains("fenster") || combined.contains("door") || combined.contains("tür") -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Offen: $rawName",
                whatItMeans = "Raum könnte auskühlen oder ungesichert sein.",
                whatToDo = "Kurz prüfen und bei Bedarf schließen.",
                severity = "info",
                accentHex = "#38BDF8",
            )
            combined.contains("connectivity") || combined.contains("offline") || combined.contains("unreachable") -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Verbindung unterbrochen: $rawName",
                whatItMeans = "Home Assistant erhält aktuell keine Daten vom Gerät.",
                whatToDo = "Strom/WLAN prüfen oder Gerät in HA neu laden.",
                severity = "warning",
                accentHex = "#FB7185",
            )
            else -> ActionableHaAlert(
                entityId = entityId,
                whatHappened = "Hinweis: $rawName",
                whatItMeans = "Zustand ist aktiv ($state).",
                whatToDo = "Details kurz in Home Assistant prüfen.",
                severity = "info",
                accentHex = "#FB7185",
            )
        }
    }
}
