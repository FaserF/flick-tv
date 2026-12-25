// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Isolated focus state holder so D-Pad UP/DOWN/LEFT/RIGHT moves never trigger a
 * `FlickScreen` root recomposition.
 *
 * - [returnFocus], [focusedIndexInRow], and [lastFocusedKeyByRow] are plain non-snapshot
 *   fields (zero recompositions on horizontal navigation).
 * - [activeRowKey] is observed strictly inside each individual row item's composable
 *   scope via `derivedStateOf { focusState.activeRowKey == rowKey }`.
 */
@Stable
internal class TvHomeFocusState(initialRow: String = "your_apps") {
    var activeRowKey: String by mutableStateOf(initialRow)
    var returnFocus: String = ""
    var focusedIndexInRow: Int = 0
    val lastFocusedKeyByRow: HashMap<String, String> = HashMap()

    fun onItemFocused(rowKey: String?, id: String, itemIndex: Int, recordReturn: Boolean) {
        if (rowKey != null) {
            if (activeRowKey != rowKey) activeRowKey = rowKey
            focusedIndexInRow = itemIndex
            lastFocusedKeyByRow[rowKey] = id
        }
        if (recordReturn) returnFocus = id
    }
}
