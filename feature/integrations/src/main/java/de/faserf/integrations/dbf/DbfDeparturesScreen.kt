// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.feature.integrations.R
import org.json.JSONObject

@Composable
fun DbfDeparturesScreen(
    baseUrl: String,
    station: String,
    modifier: Modifier = Modifier,
) {
    val client = remember(baseUrl) { DbfApiClient(baseUrlProvider = { baseUrl }) }
    var board by remember { mutableStateOf<DbfStationBoard?>(null) }

    LaunchedEffect(baseUrl, station) {
        if (station.isNotBlank()) {
            board = client.fetchDepartures(station, limit = 15).getOrNull()
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().background(Color(0xFF0B1221)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = station.ifBlank { stringResource(R.string.int_dbf_title) },
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    val stateJson = JSONObject()
                        .put("station", station)
                        .put("stationName", board?.station.orEmpty().ifBlank { station })
                        .put("receiverDashboard", true)
                        .toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(
                            kind = HandoffContentKind.VIRTUAL_APP,
                            title = station.ifBlank { "Departures" },
                            virtualAppId = "dbf",
                            virtualAppRoute = "faserf-app://dbf",
                            virtualAppStateJson = stateJson,
                        ),
                        station.ifBlank { "Departures" },
                    )
                }) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast departures board", tint = Color(0xFF7DD3FC))
                }
            }
        }
        val list = board?.departures.orEmpty()
        if (list.isEmpty()) {
            item {
                Text(stringResource(R.string.int_dbf_no_departures), color = Color(0xFF94A3B8))
            }
        } else {
            items(list, key = { "${it.train}_${it.scheduledDeparture}_${it.destination}" }) { dep ->
                val delayColor = when {
                    dep.isCancelled -> Color(0xFFF87171)
                    dep.effectiveDelayMinutes >= 5 -> Color(0xFFFBBF24)
                    else -> Color(0xFF34D399)
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${dep.train} → ${dep.destination}", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Pl. ${dep.platform.ifBlank { "-" }}",
                                color = Color(0xFF94A3B8),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(dep.scheduledDeparture, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                text = when {
                                    dep.isCancelled -> "CANCELLED"
                                    dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes}m"
                                    else -> "On time"
                                },
                                color = delayColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
