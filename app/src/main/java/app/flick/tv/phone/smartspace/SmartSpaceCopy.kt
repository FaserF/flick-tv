// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

/**
 * Localized DE/EN string helpers for SmartSpace Pro (At a Glance).
 */
object SmartSpaceCopy {
    fun approvals(count: Int, german: Boolean): String = when {
        german && count == 1 -> "1 Freigabe wartet"
        german -> "$count Freigaben warten"
        count == 1 -> "1 approval waiting"
        else -> "$count approvals waiting"
    }

    fun lightsOn(count: Int, german: Boolean): String = when {
        german && count == 1 -> "1 Licht an"
        german -> "$count Lichter an"
        count == 1 -> "1 light on"
        else -> "$count lights on"
    }

    fun hermesTasks(count: Int, german: Boolean): String = when {
        german && count == 1 -> "1 aktiver Hermes-Task"
        german -> "$count aktive Hermes-Tasks"
        count == 1 -> "1 active Hermes task"
        else -> "$count active Hermes tasks"
    }

    fun nextAlarm(timeLabel: String, german: Boolean): String =
        if (german) "Wecker $timeLabel" else "Alarm $timeLabel"

    fun flashlightOn(german: Boolean): String =
        if (german) "Taschenlampe an" else "Flashlight on"

    fun tapToTurnOff(german: Boolean): String =
        if (german) "Tippen zum Ausschalten" else "Tap to turn off"

    fun dndActive(german: Boolean): String =
        if (german) "Nicht stören aktiv" else "Do Not Disturb"

    fun chargingEta(pct: Int, etaMin: Int, german: Boolean): String = when {
        etaMin > 0 && german -> "Lädt $pct% · noch ~${etaMin} Min."
        etaMin > 0 -> "Charging $pct% · ~${etaMin}m left"
        german -> "Lädt ($pct%)"
        else -> "Charging ($pct%)"
    }

    fun lowBattery(pct: Int, german: Boolean): String =
        if (german) "Akku niedrig ($pct%)" else "Low battery ($pct%)"

    fun btConnected(name: String, batteryPct: Int): String =
        if (batteryPct in 0..100) "$name · $batteryPct%" else name

    fun breakingNews(german: Boolean): String =
        if (german) "Eilmeldung" else "Breaking News"

    fun financeAlert(symbol: String, german: Boolean): String =
        if (german) "Kurs-Alert: $symbol" else "Price alert: $symbol"

    fun packageTitle(german: Boolean): String =
        if (german) "Lieferung" else "Delivery"

    fun moreDigest(count: Int, german: Boolean): String =
        if (german) "+$count weitere" else "+$count more"

    fun smartHomeSubtitle(german: Boolean): String =
        if (german) "Smart Home" else "Home Assistant"

    fun fleetSubtitle(german: Boolean): String =
        if (german) "Antigravity Fleet" else "Antigravity Fleet"

    fun turnOffAction(german: Boolean): String =
        if (german) "Aus" else "Off"

    fun steps(count: Int, german: Boolean): String =
        if (german) "$count Schritte" else "$count steps"
}
