// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import app.flick.tv.apps.AppEntry
import app.flick.tv.home.PixelPhoneDefaults
import de.faserf.hamqtt.PhoneNotificationBadge

data class PhonePopupTarget(val app: AppEntry, val anchor: Rect?)

sealed interface PhoneOpenFolderTarget {
    data class Grid(val tile: PhoneGridItem.FolderTile) : PhoneOpenFolderTarget
    data class Dock(val slot: PhoneDockItem.Folder, val index: Int) : PhoneOpenFolderTarget
}

/**
 * Extracted overlay host for the smartphone launcher shell (shortcut popup,
 * folder sheet, widget picker, settings sheet, and double-tap lock opt-in).
 */
@Composable
fun PhoneShellOverlays(
    context: Context,
    view: View,
    apps: List<AppEntry>,
    appsByPkg: Map<String, AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    phoneCfg: PhoneLauncherConfig,
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    popupTarget: PhonePopupTarget?,
    openFolder: PhoneOpenFolderTarget?,
    showWidgetPicker: Boolean,
    widgetFilterPkg: String?,
    showPhoneSettings: Boolean,
    showLockOptIn: Boolean,
    prefsStore: PhoneLauncherPrefsStore,
    workspaceStore: PhoneWorkspaceStore,
    onSetPopup: (PhonePopupTarget?) -> Unit,
    onSetFolder: (PhoneOpenFolderTarget?) -> Unit,
    onOpenWidgetsForApp: (String?) -> Unit,
    onDismissWidgetPicker: () -> Unit,
    onPickWidget: (AppWidgetProviderInfo, Int, Int) -> Unit,
    onDismissSettings: () -> Unit,
    onOpenFullSettings: () -> Unit,
    onOpenUpdates: () -> Unit = onOpenFullSettings,
    onDismissLockOptIn: () -> Unit,
    onLaunchWithReveal: (AppEntry, Rect?) -> Unit,
) {
    popupTarget?.let { target ->
        val isHome = workspace.items.any { it is PhoneGridItem.AppTile && it.packageName == target.app.packageName }
        val isDock = workspace.dock.any { it is PhoneDockItem.App && it.packageName == target.app.packageName }
        PhoneAnchoredShortcutPopup(
            app = target.app,
            anchorBounds = target.anchor,
            badge = badges[target.app.packageName],
            isPinnedHome = isHome,
            isPinnedDock = isDock,
            onLaunchShortcut = { sc -> PhoneShortcuts.launch(context, sc, view, target.anchor) },
            onPinShortcut = { sc ->
                workspaceStore.update {
                    PhoneWorkspaceOps.pinShortcutToHome(
                        state = it,
                        packageName = sc.packageName,
                        shortcutId = sc.id,
                        label = sc.shortLabel,
                        intentUri = sc.intentUri,
                        cols = phoneCfg.gridColumns,
                        rows = phoneCfg.gridRows,
                        preferredPage = currentWorkspacePage,
                    )
                }
            },
            onToggleHome = {
                workspaceStore.update { st ->
                    val existing = st.items.firstOrNull { it is PhoneGridItem.AppTile && it.packageName == target.app.packageName }
                    if (existing != null) PhoneWorkspaceOps.removeItem(st, existing.id)
                    else PhoneWorkspaceOps.addAppToHome(st, target.app.packageName, phoneCfg.gridColumns, phoneCfg.gridRows, currentWorkspacePage)
                }
            },
            onToggleDock = { workspaceStore.update { PhoneWorkspaceOps.toggleDockPin(it, target.app.packageName) } },
            onOpenWidgetsForApp = { onOpenWidgetsForApp(target.app.packageName) },
            onHideApp = { prefsStore.update { it.copy(hiddenPackages = it.hiddenPackages + target.app.packageName) } },
            onAppInfo = { PixelPhoneDefaults.openAppInfo(context, target.app.packageName) },
            onUninstall = { PixelPhoneDefaults.uninstallApp(context, target.app.packageName) },
            onDismiss = { onSetPopup(null) },
        )
    }

    AnimatedVisibility(
        visible = openFolder != null,
        enter = fadeIn() + slideInVertically { it / 8 },
        exit = fadeOut() + slideOutVertically { it / 8 },
    ) {
        when (val folder = openFolder) {
            is PhoneOpenFolderTarget.Grid -> PhoneFolderSheet(
                title = folder.tile.title,
                packages = folder.tile.packages,
                swipeFirstApp = folder.tile.swipeFirstApp,
                allApps = apps,
                appsByPkg = appsByPkg,
                badges = badges,
                config = phoneCfg,
                onRename = { t ->
                    workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(title = t) else it }) }
                    onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(title = t)))
                },
                onToggleSwipeFirst = { v ->
                    workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(swipeFirstApp = v) else it }) }
                    onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(swipeFirstApp = v)))
                },
                onToggleMember = { pkg ->
                    val next = if (pkg in folder.tile.packages) folder.tile.packages - pkg else folder.tile.packages + pkg
                    if (next.isNotEmpty()) {
                        workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(packages = next) else it }) }
                        onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(packages = next)))
                    }
                },
                onLaunchApp = onLaunchWithReveal,
                onExtractApp = { pkg ->
                    workspaceStore.update { PhoneWorkspaceOps.extractFromFolder(it, folder.tile.id, pkg, phoneCfg.gridColumns, phoneCfg.gridRows) }
                    onSetFolder(null)
                },
                onDismiss = { onSetFolder(null) },
            )
            is PhoneOpenFolderTarget.Dock -> PhoneFolderSheet(
                title = folder.slot.title,
                packages = folder.slot.packages,
                swipeFirstApp = folder.slot.swipeFirstApp,
                allApps = apps,
                appsByPkg = appsByPkg,
                badges = badges,
                config = phoneCfg,
                onRename = { t ->
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        if (folder.index in d.indices) d[folder.index] = folder.slot.copy(title = t)
                        st.copy(dock = d)
                    }
                    onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(title = t), folder.index))
                },
                onToggleSwipeFirst = { v ->
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        if (folder.index in d.indices) d[folder.index] = folder.slot.copy(swipeFirstApp = v)
                        st.copy(dock = d)
                    }
                    onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(swipeFirstApp = v), folder.index))
                },
                onToggleMember = { pkg ->
                    val next = if (pkg in folder.slot.packages) folder.slot.packages - pkg else folder.slot.packages + pkg
                    if (next.isNotEmpty()) {
                        workspaceStore.update { st ->
                            val d = st.dock.toMutableList()
                            if (folder.index in d.indices) d[folder.index] = folder.slot.copy(packages = next)
                            st.copy(dock = d)
                        }
                        onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(packages = next), folder.index))
                    }
                },
                onLaunchApp = onLaunchWithReveal,
                onExtractApp = { pkg ->
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        val rem = folder.slot.packages - pkg
                        d[folder.index] = when {
                            rem.size == 1 -> PhoneDockItem.App(rem.first())
                            rem.isEmpty() -> PhoneDockItem.Empty
                            else -> folder.slot.copy(packages = rem)
                        }
                        PhoneWorkspaceOps.addAppToHome(st.copy(dock = d), pkg, phoneCfg.gridColumns, phoneCfg.gridRows)
                    }
                    onSetFolder(null)
                },
                onDismiss = { onSetFolder(null) },
            )
            null -> Unit
        }
    }

    if (showWidgetPicker) {
        PhoneWidgetPickerSheet(
            initialFilterPackage = widgetFilterPkg,
            gridColumns = phoneCfg.gridColumns,
            gridRows = phoneCfg.gridRows,
            onPickWidget = onPickWidget,
            onDismiss = onDismissWidgetPicker,
        )
    }
    if (showPhoneSettings) {
        PhoneSettingsSheet(
            config = phoneCfg,
            allApps = apps,
            onUpdate = { fn -> prefsStore.update(fn) },
            onOpenFullSettings = onOpenFullSettings,
            onOpenUpdates = onOpenUpdates,
            onDismiss = onDismissSettings,
        )
    }
    if (showLockOptIn) {
        PhoneLockOptInSheet(
            onEnableAccessibility = { PhoneSystemActions.openAccessibilitySettings(context) },
            onUseAiInstead = { prefsStore.update { it.copy(doubleTapAction = PhoneDoubleTapAction.HERMES_AI) } },
            onDismiss = onDismissLockOptIn,
        )
    }
}
