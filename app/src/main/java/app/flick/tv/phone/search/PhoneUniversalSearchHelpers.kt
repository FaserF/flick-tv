// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneDrawerMotion
import app.flick.tv.phone.PhoneSearchEngine
import app.flick.tv.phone.PhoneSystemActions
import de.faserf.search.SearchResultKind
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchPersonalizer
import de.faserf.search.UniversalSearchState

/** Explicitly draggable top grab handle closing the drawer/search sheet cleanly even while scrolled. */
@Composable
internal fun PhoneDrawerDragHandle(
    motion: PhoneDrawerMotion,
    onDismissKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(motion) {
                var velY = 0f
                detectVerticalDragGestures(
                    onDragStart = { onDismissKeyboard() },
                    onVerticalDrag = { _, dragAmount ->
                        velY = dragAmount * 24f
                        motion.snapDrag(dragAmount)
                    },
                    onDragEnd = { motion.settle(velY) },
                    onDragCancel = { motion.settle(0f) },
                )
            }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.width(42.dp).height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)),
        )
    }
}

/** Handles keyboard IME Enter submission: runs Top Hit, strong app match, or Google AI Search. */
internal fun handleUniversalSearchSubmit(
    context: Context,
    searchQuery: String,
    universalState: UniversalSearchState,
    topApp: AppEntry?,
    personalizer: UniversalSearchPersonalizer,
    onRecentsUpdated: (List<String>) -> Unit,
    onHideKeyboard: () -> Unit,
    onLaunchApp: (AppEntry) -> Unit,
) {
    val topItem: UniversalSearchItem? = universalState.topHit
    when {
        topItem != null -> {
            personalizer.recordSelection(topItem, searchQuery)
            onRecentsUpdated(personalizer.recentQueries())
            if (topItem.kind != SearchResultKind.HA_DEVICE && topItem.kind != SearchResultKind.LAUNCHER_SETTING) {
                onHideKeyboard()
            }
            topItem.onPrimaryAction()
        }
        topApp != null && PhoneSearchEngine.isStrongAppMatch(searchQuery, topApp) -> {
            onHideKeyboard()
            onLaunchApp(topApp)
        }
        searchQuery.isNotBlank() -> {
            onHideKeyboard()
            PhoneSystemActions.openGoogleAiSearch(context, universalState.parsed.cleanQuery.ifBlank { searchQuery })
        }
    }
}

@Composable
internal fun PhoneDrawerVaultHost(
    openVaultKind: de.faserf.designsystem.launcher.AppVaultKind?,
    allApps: List<AppEntry>,
    config: app.flick.tv.phone.PhoneLauncherConfig,
    prefsStore: app.flick.tv.phone.PhoneLauncherPrefsStore,
    onLaunchApp: (AppEntry, androidx.compose.ui.geometry.Rect?) -> Unit,
    onDismiss: () -> Unit,
) {
    openVaultKind?.let { kind ->
        app.flick.tv.phone.PhoneAppVaultModal(
            kind = kind,
            allApps = allApps,
            config = config,
            onLaunchApp = onLaunchApp,
            onUpdatePackages = { next ->
                prefsStore.update { cur ->
                    if (kind == de.faserf.designsystem.launcher.AppVaultKind.HIDDEN) cur.copy(hiddenPackages = next)
                    else cur.copy(lockedPackages = next)
                }
            },
            onToggleHiddenAuth = { req -> prefsStore.update { it.copy(hiddenAppsAuthRequired = req) } },
            onDismiss = onDismiss,
        )
    }
}
