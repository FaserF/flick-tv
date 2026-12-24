// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.handoff

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Compact reusable Handoff / Cast action button wired across Desktop views. */
@Composable
fun HandoffActionButton(
    onClick: () -> Unit,
    label: String = "Handoff",
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (compact) {
        IconButton(onClick = onClick, modifier = modifier) {
            Icon(Icons.Default.Cast, contentDescription = label, modifier = Modifier.size(18.dp))
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) {
            Icon(Icons.Default.Cast, contentDescription = label, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label)
        }
    }
}
