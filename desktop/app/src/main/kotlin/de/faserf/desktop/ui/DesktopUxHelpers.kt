// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.faserfPointerHand
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * Safely copies plain UTF-8 text to the OS clipboard without crashing in headless/dcomp environments.
 */
internal fun copyTextToDesktopClipboard(text: String): Boolean {
    if (text.isEmpty()) return false
    return runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        clipboard.setContents(StringSelection(text), null)
        true
    }.getOrDefault(false)
}

/**
 * Builds standard right-click [ContextMenuItem] entries for Copy / Open / Refresh actions.
 */
internal fun desktopContextMenuItems(
    copyLabel: String? = null,
    copyText: String? = null,
    openLabel: String? = null,
    onOpen: (() -> Unit)? = null,
    refreshLabel: String? = null,
    onRefresh: (() -> Unit)? = null,
    extra: List<ContextMenuItem> = emptyList(),
): List<ContextMenuItem> = buildList {
    if (copyLabel != null && !copyText.isNullOrBlank()) {
        add(ContextMenuItem(copyLabel) { copyTextToDesktopClipboard(copyText) })
    }
    if (openLabel != null && onOpen != null) {
        add(ContextMenuItem(openLabel, onOpen))
    }
    if (refreshLabel != null && onRefresh != null) {
        add(ContextMenuItem(refreshLabel, onRefresh))
    }
    addAll(extra)
}

/**
 * Desktop [IconButton] enhanced with [FaserfTooltipBox] hover hint and native hand cursor.
 */
@Composable
internal fun TooltipIconButton(
    icon: ImageVector,
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    FaserfTooltipBox(text = tooltip) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.faserfPointerHand(),
        ) {
            if (tint == Color.Unspecified) {
                Icon(imageVector = icon, contentDescription = tooltip)
            } else {
                Icon(imageVector = icon, contentDescription = tooltip, tint = tint)
            }
        }
    }
}
