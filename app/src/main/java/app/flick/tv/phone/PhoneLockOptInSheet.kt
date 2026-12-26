// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R

/**
 * Accessibility service opt-in bottom sheet for home-screen recent apps & double-tap lock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneLockOptInSheet(
    onEnableAccessibility: () -> Unit,
    onUseAiInstead: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_lock_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            Text(
                "Enables Home-Screen Swipe-Up-&-Hold Recent Apps and Double-Tap Screen Lock (keeping fingerprint/face unlock intact) via the SmartHome Launcher Accessibility Service.",
                color = scheme.onSurfaceVariant,
                fontSize = 13.5.sp,
            )
            Button(onClick = { onEnableAccessibility(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.phone_lock_open_accessibility))
            }
            TextButton(onClick = { onUseAiInstead(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.phone_lock_use_ai))
            }
        }
    }
}
