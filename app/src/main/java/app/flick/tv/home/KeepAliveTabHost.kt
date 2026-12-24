// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.ComponentCallbacks2
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.flow.SharedFlow

/**
 * Memory-bounded LRU keep-alive tab stack (max 2 live tabs: active + previous):
 * - Smooth spring crossfade + directional slide (`graphicsLayer`-only)
 * - Inactive tabs keep `canFocus = false` so D-Pad focus never bleeds through
 * - Evicts inactive non-ForYou tabs on `TRIM_MEMORY_RUNNING_LOW`
 */
@Composable
fun KeepAliveTabHost(
    selectedTab: LauncherTab,
    trimMemoryEvents: SharedFlow<Int>? = null,
    modifier: Modifier = Modifier,
    content: @Composable (tab: LauncherTab, isActive: Boolean) -> Unit,
) {
    val visited = remember { mutableStateListOf(LauncherTab.ForYou) }
    var lastOrdinal by remember { mutableIntStateOf(selectedTab.ordinal) }
    var direction by remember { mutableIntStateOf(1) }

    LaunchedEffect(selectedTab) {
        direction = if (selectedTab.ordinal >= lastOrdinal) 1 else -1
        lastOrdinal = selectedTab.ordinal
        visited.remove(selectedTab)
        visited.add(selectedTab)
        // Retain at most active + 1 previous tab to keep TV RAM tight.
        while (visited.size > 2) {
            val evictIdx = visited.indexOfFirst { it != selectedTab }
            if (evictIdx >= 0) visited.removeAt(evictIdx) else break
        }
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
            val alpha by animateFloatAsState(
                targetValue = if (isActive) 1f else 0f,
                animationSpec = FaserfMotion.focusGlide(),
                label = "tab_alpha_${tab.name}",
            )
            val tx by animateFloatAsState(
                targetValue = if (isActive) 0f else (-direction * 32f),
                animationSpec = FaserfMotion.focusGlide(),
                label = "tab_tx_${tab.name}",
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isActive) 1f else 0f)
                    .graphicsLayer {
                        this.alpha = alpha
                        translationX = tx
                    }
                    .focusProperties { canFocus = isActive },
            ) {
                content(tab, isActive)
            }
        }
    }
}
