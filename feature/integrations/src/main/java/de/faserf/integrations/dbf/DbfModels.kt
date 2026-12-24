// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitSeverity
import de.faserf.integration.transit.TransitStationBoard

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
    val scheduledPlatform: String = "",
    val minutesUntilDeparture: Int? = null,
    val via: List<String> = emptyList(),
    val occupancy: String = "",
) {
    val effectiveDelayMinutes: Int
        get() = maxOf(delayDepartureMinutes, delayArrivalMinutes)

    val platformChanged: Boolean
        get() = scheduledPlatform.isNotBlank() && platform.isNotBlank() && scheduledPlatform != platform

    val severity: TransitSeverity
        get() = toTransitDeparture().severity

    val primaryMessage: String?
        get() = messages.firstOrNull { it.isNotBlank() }

    fun toTransitDeparture(): TransitDeparture = TransitDeparture(
        train = train,
        destination = destination,
        platform = platform,
        scheduledPlatform = scheduledPlatform,
        scheduledDeparture = scheduledDeparture,
        scheduledArrival = scheduledArrival,
        delayDepartureMinutes = delayDepartureMinutes,
        delayArrivalMinutes = delayArrivalMinutes,
        minutesUntilDeparture = minutesUntilDeparture,
        isCancelled = isCancelled,
        via = via,
        messages = messages,
        occupancy = occupancy,
    )
}

data class DbfStationBoard(
    val station: String,
    val departures: List<DbfDeparture>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    fun nextAlertDeparture(minDelayMinutes: Int = 5): DbfDeparture? =
        departures.firstOrNull { it.isCancelled || it.effectiveDelayMinutes >= minDelayMinutes }

    fun toTransitBoard(): TransitStationBoard = TransitStationBoard(
        station = station,
        departures = departures.map(DbfDeparture::toTransitDeparture),
        fetchedAtMs = fetchedAtMs,
    )
}
