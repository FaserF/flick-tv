// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

/** Real-time departure entry parsed from DBF JSON (`/{station}.json`). */
data class DbfDeparture(
    val train: String,
    val destination: String,
    val platform: String,
    val scheduledDeparture: String,
    val scheduledArrival: String,
    val delayDepartureMinutes: Int = 0,
    val delayArrivalMinutes: Int = 0,
    val isCancelled: Boolean = false,
    val messages: List<String> = emptyList(),
) {
    val effectiveDelayMinutes: Int
        get() = maxOf(delayDepartureMinutes, delayArrivalMinutes)
}

data class DbfStationBoard(
    val station: String,
    val departures: List<DbfDeparture>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    fun nextAlertDeparture(minDelayMinutes: Int = 5): DbfDeparture? =
        departures.firstOrNull { it.isCancelled || it.effectiveDelayMinutes >= minDelayMinutes }
}
