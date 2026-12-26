package app.flick.tv.backup

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Restore
import androidx.compose.runtime.*
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.profiles.FourDigitPin
import app.flick.tv.ui.components.TvPanel
import app.flick.tv.ui.components.TvSettingRow

@Composable
fun BackupPanel(state: BackupState, onPrepare: () -> Unit, onSave: () -> Unit, onChoose: () -> Unit,
    onRestore: (String?, (Result<Unit>) -> Unit) -> Unit, onDiscard: () -> Unit, onBack: () -> Unit,
    onServerBackupNow: (() -> Unit)? = null, onServerRestoreLatest: (() -> Unit)? = null) {
    var enteringPin by remember(state.preview) { mutableStateOf(false) }
    val back = { if (state.preview != null && !state.busy) onDiscard() else onBack() }
    TvPanel("Backup & restore", onBack = back, focusKey = state.preview to state.busy) {
        if (state.busy) Text(stringResource(R.string.ui_please_wait), style = MaterialTheme.typography.bodyMedium)
        else if (state.preview == null) {
            Text(stringResource(R.string.ui_backup_hint),
                style = MaterialTheme.typography.bodySmall)
            TvSettingRow("Back up", icon = Icons.Default.FileUpload, onClick = onPrepare)
            TvSettingRow("Restore", icon = Icons.Default.FileDownload, onClick = onChoose)
            if (onServerBackupNow != null) {
                TvSettingRow("Back up latest to server (24h sync)", icon = Icons.Default.FileUpload, onClick = onServerBackupNow)
            }
            if (onServerRestoreLatest != null) {
                TvSettingRow("Restore latest from server", icon = Icons.Default.Restore, onClick = onServerRestoreLatest)
            }
        } else {
            state.summary?.let { summary ->
                val profiles = if (summary.profileCount == 1) "profile" else "profiles"
                val photos = if (summary.photoCount == 1) "wallpaper" else "wallpapers"
                val images = if (summary.embeddedImages == 1) "saved image" else "saved images"
                Text("${summary.profileCount} $profiles\n${summary.photoCount} $photos\n${summary.embeddedImages} $images",
                    style = MaterialTheme.typography.bodyMedium)
                summary.notices.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (state.preview == BackupPreview.Export) TvSettingRow("Save backup", icon = Icons.Default.FileUpload, onClick = onSave)
            else {
                Text(stringResource(R.string.ui_restore_profiles_confirm),
                    style = MaterialTheme.typography.bodySmall)
                if (state.needsParentPin) Text(stringResource(R.string.ui_set_new_parent_pin), style = MaterialTheme.typography.bodySmall)
                TvSettingRow("Restore backup", icon = Icons.Default.Restore,
                    onClick = { if (state.needsParentPin) enteringPin = true else onRestore(null) { } })
            }
            TvSettingRow("Cancel", icon = Icons.Default.Close, onClick = onDiscard)
        }
        state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (enteringPin) FourDigitPin("New parent PIN", "backup-restore", null,
        onBack = { enteringPin = false }, onSuccess = { enteringPin = false },
        onConfirm = { pin, complete -> onRestore(pin, complete) })
}
