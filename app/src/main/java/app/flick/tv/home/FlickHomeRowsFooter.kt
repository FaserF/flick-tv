// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun LazyListScope.flickHomePluginAndFooterItems(ctx: FlickHomeRowContext) {
    ctx.pluginQuickBar?.let { bar -> item(key = "plugin-quick-bar", contentType = "plugin_quick_bar") { bar() } }
    if (ctx.pluginShelves.isNotEmpty()) {
        item(key = "plugin-shelves", contentType = "plugin_shelves") {
            app.flick.tv.PluginShelvesSection(
                shelves = ctx.pluginShelves,
                isTv = true,
                horizontalPadding = ctx.rowStartPad,
                onOpenDeepLink = ctx.onOpenPluginLink,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    item(key = "customize-channels-footer", contentType = "footer") {
        CustomizeChannelsFooterButton(
            enabled = ctx.backgroundEnabled,
            modifier = ctx.homeFocus("customize-channels", false, false, null, 0),
            onClick = { ctx.onOpenChannelManager(null) },
        )
    }
}
