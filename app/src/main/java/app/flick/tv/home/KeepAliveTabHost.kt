// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.ComponentCallbacks2
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.SharedFlow

/**
 * Lazy keep-alive tab stack:
 * - Only tabs the user has visited are composed (zero cold-start cost for unvisited tabs).
 * - Switching back to any visited tab is instant (0 ms teardown/rebuild).
 * - Inactive tabs keep `alpha = 0f` and `canFocus = false` so D-Pad navigation never bleeds through.
 * - On `TRIM_MEMORY_RUNNING_LOW`, evicts inactive non-ForYou tabs while preserving hoisted SWR caches.
 */
@Composable
fun KeepAliveTabHost(
    selectedTab: LauncherTab,
    trimMemoryEvents: SharedFlow<Int>? = null,
    modifier: Modifier = Modifier,
    content: @Composable (tab: LauncherTab, isActive: Boolean) -> Unit,
) {
    val visited = remember { mutableStateListOf(LauncherTab.ForYou) }

    LaunchedEffect(selectedTab) {
        if (selectedTab !in visited) visited.add(selectedTab)
    }

    LaunchedEffect(trimMemoryEvents, selectedTab) {
        trimMemoryEvents?.collect { level ->
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                val keep = setOf(LauncherTab.ForYou, selectedTab)
                visited.removeAll { it !in keep }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        visited.forEach { tab ->
            val isActive = tab == selectedTab
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isActive) 1f else 0f)
                    .graphicsLayer { alpha = if (isActive) 1f else 0f }
                    .focusProperties { canFocus = isActive },
            ) {
                content(tab, isActive)
            }
        }
    }
}
