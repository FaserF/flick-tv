// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.flow.SharedFlow

/**
 * Memory-bounded LRU keep-alive tab stack:
 * - Retains at most 2 tabs (active + previous) on normal devices, or 1 tab on low-RAM / ARMv7 TVs
 * - Smooth spring crossfade + directional slide (`graphicsLayer`-only)
 * - Inactive tabs keep `canFocus = false` so D-Pad focus never bleeds through
 * - Evicts all inactive tabs (keeping only [selectedTab]) under `TRIM_MEMORY_RUNNING_MODERATE`+
 */
@Composable
fun KeepAliveTabHost(
    selectedTab: LauncherTab,
    trimMemoryEvents: SharedFlow<Int>? = null,
    modifier: Modifier = Modifier,
    content: @Composable (tab: LauncherTab, isActive: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val maxTabs = remember(context) { computeMaxKeepAliveTabs(context) }
    val visited = remember { mutableStateListOf(selectedTab) }
    var lastOrdinal by remember { mutableIntStateOf(selectedTab.ordinal) }
    var direction by remember { mutableIntStateOf(1) }

    LaunchedEffect(selectedTab, maxTabs) {
        direction = if (selectedTab.ordinal >= lastOrdinal) 1 else -1
        lastOrdinal = selectedTab.ordinal
        visited.remove(selectedTab)
        visited.add(selectedTab)
        if (visited.size > maxTabs) {
            kotlinx.coroutines.delay(250L)
            while (visited.size > maxTabs) {
                val evictIdx = visited.indexOfFirst { it != selectedTab }
                if (evictIdx >= 0) visited.removeAt(evictIdx) else break
            }
        }
    }

    LaunchedEffect(trimMemoryEvents, selectedTab) {
        trimMemoryEvents?.collect { level ->
            if (shouldEvictInactiveTabs(level)) {
                val keep = setOf(selectedTab)
                visited.removeAll { it !in keep }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        visited.forEach { tab ->
            androidx.compose.runtime.key(tab) {
                val isActive = tab == selectedTab
                var mountedActive by remember { androidx.compose.runtime.mutableStateOf(isActive && visited.size == 1) }
                LaunchedEffect(isActive) { mountedActive = isActive }
                val alpha by animateFloatAsState(
                    targetValue = if (mountedActive) 1f else 0f,
                    animationSpec = androidx.compose.animation.core.tween(220, easing = FaserfMotion.EaseEmphasized),
                    label = "tab_alpha_${tab.name}",
                )
                val tx by animateFloatAsState(
                    targetValue = if (mountedActive) 0f else (direction * 28f),
                    animationSpec = FaserfMotion.focusGlide(),
                    label = "tab_tx_${tab.name}",
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .let { m -> if (visited.size > 1) m.zIndex(if (isActive) 1f else 0f) else m }
                        .let { m ->
                            if (visited.size > 1 || alpha < 0.999f || tx != 0f) {
                                m.graphicsLayer {
                                    this.alpha = alpha
                                    translationX = tx
                                }
                            } else m
                        }
                        .focusProperties { canFocus = isActive },
                ) {
                    content(tab, isActive)
                }
            }
        }
    }
}

internal fun shouldEvictInactiveTabs(trimLevel: Int): Boolean =
    trimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE

private fun computeMaxKeepAliveTabs(context: Context): Int {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val isLowRam = am?.isLowRamDevice == true
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTv = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    val isArm32Only = Build.SUPPORTED_ABIS.orEmpty().none { it.contains("64") }
    return if (isLowRam || (isTv && isArm32Only)) 1 else 2
}
