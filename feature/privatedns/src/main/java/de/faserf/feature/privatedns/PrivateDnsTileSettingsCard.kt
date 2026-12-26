// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.privatedns.PrivateDnsApplyResult

/** Settings card configuring Quick Settings tile & widget toggle behavior. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivateDnsTileSettingsCard(
    tileController: PrivateDnsTileController,
    onToggleResult: (PrivateDnsApplyResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedMode by remember { mutableStateOf(tileController.tileMode()) }
    val effectiveHost = tileController.effectiveHostname()

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.pdns_tile_settings_title),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.pdns_tile_settings_desc),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tileModeOption(PrivateDnsTileMode.OFF_ON, R.string.pdns_tile_mode_off_on).let { (mode, labelRes) ->
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = {
                            selectedMode = mode
                            tileController.setTileMode(mode)
                        },
                        label = { Text(stringResource(labelRes)) },
                        colors = tileChipColors(),
                    )
                }
                tileModeOption(PrivateDnsTileMode.OFF_ON_AUTO, R.string.pdns_tile_mode_off_on_auto).let { (mode, labelRes) ->
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = {
                            selectedMode = mode
                            tileController.setTileMode(mode)
                        },
                        label = { Text(stringResource(labelRes)) },
                        colors = tileChipColors(),
                    )
                }
                tileModeOption(PrivateDnsTileMode.CYCLE_ALL, R.string.pdns_tile_mode_cycle_all).let { (mode, labelRes) ->
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = {
                            selectedMode = mode
                            tileController.setTileMode(mode)
                        },
                        label = { Text(stringResource(labelRes)) },
                        colors = tileChipColors(),
                    )
                }
            }
            Text(
                text = if (effectiveHost.isNotBlank()) {
                    stringResource(R.string.pdns_tile_detected_host, effectiveHost)
                } else {
                    stringResource(R.string.pdns_tile_no_host)
                },
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = { onToggleResult(tileController.toggleNext()) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            ) {
                Text(stringResource(R.string.pdns_tile_test_toggle))
            }
        }
    }
}

private fun tileModeOption(mode: PrivateDnsTileMode, labelRes: Int): Pair<PrivateDnsTileMode, Int> = mode to labelRes

@Composable
private fun tileChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
