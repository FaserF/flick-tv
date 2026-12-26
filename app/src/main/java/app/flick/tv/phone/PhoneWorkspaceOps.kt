// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import java.util.UUID

/**
 * Pure 2D cell-grid workspace operations (unit-tested on JVM with zero Android deps).
 */
object PhoneWorkspaceOps {
    fun migrateFromLists(
        homePackages: List<String>,
        dockPackages: List<String>,
        cols: Int,
        rows: Int,
        dockSlots: Int = DOCK_SLOT_COUNT,
    ): PhoneWorkspaceState {
        val c = cols.coerceIn(4, 8)
        val r = rows.coerceIn(4, 10)
        val slotLimit = dockSlots.coerceIn(4, MAX_DOCK_SLOT_COUNT)
        val dock = MutableList<PhoneDockItem>(MAX_DOCK_SLOT_COUNT) { PhoneDockItem.Empty }
        dockPackages.distinct().take(slotLimit).forEachIndexed { idx, pkg ->
            dock[idx] = PhoneDockItem.App(pkg)
        }
        val perPage = c * r
        val items = homePackages.distinct().mapIndexed { idx, pkg ->
            val page = idx / perPage
            val slot = idx % perPage
            PhoneGridItem.AppTile(
                id = "app_$pkg",
                packageName = pkg,
                page = page,
                cellX = slot % c,
                cellY = slot / c,
            )
        }
        val pages = ((items.maxOfOrNull { it.page } ?: 0) + 1).coerceAtLeast(1)
        return PhoneWorkspaceState(pages, items, dock, defaultHomePage = 0, gridCols = c, gridRows = r).normalized()
    }

    fun isAreaFree(
        items: List<PhoneGridItem>,
        page: Int,
        cellX: Int,
        cellY: Int,
        spanX: Int,
        spanY: Int,
        cols: Int,
        rows: Int,
        ignoreId: String? = null,
    ): Boolean {
        if (cellX < 0 || cellY < 0 || cellX + spanX > cols || cellY + spanY > rows) return false
        return items.none { other ->
            if (other.id == ignoreId || other.page != page) return@none false
            val oxOverlap = cellX < other.cellX + other.spanX && cellX + spanX > other.cellX
            val oyOverlap = cellY < other.cellY + other.spanY && cellY + spanY > other.cellY
            oxOverlap && oyOverlap
        }
    }

    fun findFirstFreeSlot(
        state: PhoneWorkspaceState,
        spanX: Int,
        spanY: Int,
        cols: Int,
        rows: Int,
        preferredPage: Int = 0,
    ): Triple<Int, Int, Int> {
        val sx = spanX.coerceIn(1, cols)
        val sy = spanY.coerceIn(1, rows)
        val pagesToScan = (listOf(preferredPage) + (0 until state.pageCount)).distinct().filter { it >= 0 }
        for (p in pagesToScan) {
            for (y in 0..(rows - sy)) {
                for (x in 0..(cols - sx)) {
                    if (isAreaFree(state.items, p, x, y, sx, sy, cols, rows)) {
                        return Triple(p, x, y)
                    }
                }
            }
        }
        return Triple(state.pageCount, 0, 0)
    }

    fun addAppToHome(
        state: PhoneWorkspaceState,
        packageName: String,
        cols: Int,
        rows: Int,
        preferredPage: Int = 0,
        userSerial: Long = 0L,
    ): PhoneWorkspaceState {
        val us = userSerial.coerceAtLeast(0L)
        val (page, x, y) = findFirstFreeSlot(state, 1, 1, cols, rows, preferredPage)
        val suffix = if (us > 0L) "_u$us" else ""
        val tile = PhoneGridItem.AppTile("app_${packageName}${suffix}_${shortId()}", packageName, page, x, y, userSerial = us)
        return state.copy(pageCount = maxOf(state.pageCount, page + 1), items = state.items + tile).normalized()
    }

    fun pinShortcutToHome(
        state: PhoneWorkspaceState,
        packageName: String,
        shortcutId: String,
        label: String,
        intentUri: String,
        cols: Int,
        rows: Int,
        preferredPage: Int = 0,
        userSerial: Long = 0L,
    ): PhoneWorkspaceState {
        val us = userSerial.coerceAtLeast(0L)
        val (page, x, y) = findFirstFreeSlot(state, 1, 1, cols, rows, preferredPage)
        val tile = PhoneGridItem.ShortcutTile("sc_${packageName}_${shortcutId}_${shortId()}", packageName, shortcutId, label, intentUri, page, x, y, userSerial = us)
        return state.copy(pageCount = maxOf(state.pageCount, page + 1), items = state.items + tile).normalized()
    }

    fun removeItem(
        state: PhoneWorkspaceState,
        itemId: String,
        pruneTrailing: Boolean = true,
    ): PhoneWorkspaceState {
        val next = state.copy(items = state.items.filterNot { it.id == itemId }).normalized()
        return if (pruneTrailing) pruneEmptyTrailingPages(next) else next
    }

    fun moveItemOrMergeFolder(
        state: PhoneWorkspaceState,
        itemId: String,
        targetPage: Int,
        targetX: Int,
        targetY: Int,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val moving = state.items.firstOrNull { it.id == itemId } ?: return state
        val tx = targetX.coerceIn(0, (cols - moving.spanX).coerceAtLeast(0))
        val ty = targetY.coerceIn(0, (rows - moving.spanY).coerceAtLeast(0))
        val tp = targetPage.coerceAtLeast(0)

        if (isAreaFree(state.items, tp, tx, ty, moving.spanX, moving.spanY, cols, rows, ignoreId = itemId)) {
            val moved = relocate(moving, tp, tx, ty)
            val nextItems = state.items.map { if (it.id == itemId) moved else it }
            return state.copy(pageCount = maxOf(state.pageCount, tp + 1), items = nextItems).normalized()
        }

        // Folder creation / addition when dropping a single AppTile onto another AppTile or FolderTile.
        if (moving is PhoneGridItem.AppTile) {
            val movingRef = PhoneAppRef(moving.packageName, moving.userSerial).encode()
            val target = state.items.firstOrNull {
                it.id != itemId && it.page == tp && it.cellX == tx && it.cellY == ty
            }
            if (target is PhoneGridItem.AppTile) {
                val targetRef = PhoneAppRef(target.packageName, target.userSerial).encode()
                val folder = PhoneGridItem.FolderTile(
                    id = "folder_${shortId()}",
                    title = "Folder",
                    packages = listOf(targetRef, movingRef).distinct(),
                    page = tp,
                    cellX = tx,
                    cellY = ty,
                )
                val nextItems = state.items.filterNot { it.id == itemId || it.id == target.id } + folder
                return pruneEmptyTrailingPages(state.copy(items = nextItems).normalized())
            }
            if (target is PhoneGridItem.FolderTile) {
                val updated = target.copy(packages = (target.packages + movingRef).distinct())
                val nextItems = state.items.filterNot { it.id == itemId }.map { if (it.id == target.id) updated else it }
                return pruneEmptyTrailingPages(state.copy(items = nextItems).normalized())
            }
        }
        return state
    }

    fun extractFromFolder(
        state: PhoneWorkspaceState,
        folderId: String,
        encodedRef: String,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val folder = state.items.firstOrNull { it.id == folderId } as? PhoneGridItem.FolderTile ?: return state
        val extractedRef = PhoneAppRef.parse(encodedRef)
        val remaining = folder.packages.filterNot { it == encodedRef || PhoneAppRef.matches(extractedRef.packageName, extractedRef.userSerial, it) }
        val baseItems = when {
            remaining.isEmpty() -> state.items.filterNot { it.id == folderId }
            remaining.size == 1 -> {
                val remRef = PhoneAppRef.parse(remaining.first())
                state.items.map {
                    if (it.id == folderId) {
                        PhoneGridItem.AppTile(
                            id = "app_${remRef.packageName}_${shortId()}",
                            packageName = remRef.packageName,
                            page = folder.page,
                            cellX = folder.cellX,
                            cellY = folder.cellY,
                            userSerial = remRef.userSerial,
                        )
                    } else it
                }
            }
            else -> state.items.map { if (it.id == folderId) folder.copy(packages = remaining) else it }
        }
        val intermediate = state.copy(items = baseItems)
        return addAppToHome(
            state = intermediate,
            packageName = extractedRef.packageName,
            cols = cols,
            rows = rows,
            preferredPage = folder.page,
            userSerial = extractedRef.userSerial,
        )
    }

    fun resizeWidgetClamped(
        state: PhoneWorkspaceState,
        widgetId: String,
        newSpanX: Int,
        newSpanY: Int,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val target = state.items.firstOrNull { it.id == widgetId } ?: return state
        if (target !is PhoneGridItem.WidgetTile && target !is PhoneGridItem.SmartWidgetTile) return state
        val sx = newSpanX.coerceIn(1, cols)
        val sy = newSpanY.coerceIn(1, rows)
        val cx = target.cellX.coerceIn(0, cols - sx)
        val cy = target.cellY.coerceIn(0, rows - sy)
        if (!isAreaFree(state.items, target.page, cx, cy, sx, sy, cols, rows, ignoreId = widgetId)) {
            return state
        }
        val resized = when (target) {
            is PhoneGridItem.WidgetTile -> target.copy(cellX = cx, cellY = cy, spanX = sx, spanY = sy)
            is PhoneGridItem.SmartWidgetTile -> target.copy(cellX = cx, cellY = cy, spanX = sx, spanY = sy)
            else -> return state
        }
        return state.copy(items = state.items.map { if (it.id == widgetId) resized else it }).normalized()
    }

    fun toggleDockPin(
        state: PhoneWorkspaceState,
        packageName: String,
        userSerial: Long = 0L,
        maxDockSlots: Int = MAX_DOCK_SLOT_COUNT,
    ): PhoneWorkspaceState {
        val us = userSerial.coerceAtLeast(0L)
        val limit = maxDockSlots.coerceIn(4, MAX_DOCK_SLOT_COUNT)
        val dock = state.normalized().dock.toMutableList()
        val existing = dock.indexOfFirst { it is PhoneDockItem.App && it.packageName == packageName && it.userSerial == us }
        if (existing >= 0) {
            dock[existing] = PhoneDockItem.Empty
            return state.copy(dock = dock).normalized()
        }
        val free = (0 until limit).firstOrNull { dock[it] == PhoneDockItem.Empty }
        if (free != null) dock[free] = PhoneDockItem.App(packageName, us)
        else dock[limit - 1] = PhoneDockItem.App(packageName, us)
        return state.copy(dock = dock).normalized()
    }

    fun moveItemToDockSlot(
        state: PhoneWorkspaceState,
        itemId: String,
        slotIndex: Int,
        maxDockSlots: Int = MAX_DOCK_SLOT_COUNT,
    ): PhoneWorkspaceState {
        val limit = maxDockSlots.coerceIn(4, MAX_DOCK_SLOT_COUNT)
        val idx = slotIndex.coerceIn(0, limit - 1)
        val item = state.items.firstOrNull { it.id == itemId } ?: return state
        val dock = state.normalized().dock.toMutableList()
        val dockItem = when (item) {
            is PhoneGridItem.AppTile -> PhoneDockItem.App(item.packageName, item.userSerial)
            is PhoneGridItem.FolderTile -> PhoneDockItem.Folder(item.id, item.title, item.packages, item.swipeFirstApp)
            is PhoneGridItem.ShortcutTile -> PhoneDockItem.Shortcut(item.packageName, item.shortcutId, item.label, item.intentUri, item.userSerial)
            is PhoneGridItem.WidgetTile, is PhoneGridItem.SmartWidgetTile -> return state
        }
        dock[idx] = dockItem
        return pruneEmptyTrailingPages(state.copy(items = state.items.filterNot { it.id == itemId }, dock = dock).normalized())
    }

    fun addPage(state: PhoneWorkspaceState): PhoneWorkspaceState =
        state.normalized().let { norm -> norm.copy(pageCount = norm.pageCount + 1) }

    fun setDefaultHomePage(state: PhoneWorkspaceState, pageIndex: Int): PhoneWorkspaceState =
        state.normalized().let { norm -> norm.copy(defaultHomePage = pageIndex.coerceIn(0, norm.pageCount - 1)) }

    fun pruneEmptyTrailingPages(
        state: PhoneWorkspaceState,
        keepMinPageCount: Int = 1,
    ): PhoneWorkspaceState {
        val norm = state.normalized()
        val occupiedPages = norm.items.maxOfOrNull { it.page + 1 } ?: 1
        val targetCount = maxOf(keepMinPageCount.coerceAtLeast(1), occupiedPages)
        return norm.copy(
            pageCount = targetCount,
            defaultHomePage = norm.defaultHomePage.coerceIn(0, targetCount - 1),
        )
    }

    fun movePage(state: PhoneWorkspaceState, fromIndex: Int, toIndex: Int): PhoneWorkspaceState {
        val norm = state.normalized()
        if (fromIndex == toIndex || fromIndex !in 0 until norm.pageCount || toIndex !in 0 until norm.pageCount) {
            return norm
        }
        val mapped = norm.items.map { item ->
            val newPage = when {
                item.page == fromIndex -> toIndex
                fromIndex < toIndex && item.page in (fromIndex + 1)..toIndex -> item.page - 1
                fromIndex > toIndex && item.page in toIndex until fromIndex -> item.page + 1
                else -> item.page
            }
            if (newPage == item.page) item else relocate(item, newPage, item.cellX, item.cellY)
        }
        val newDefault = when {
            norm.defaultHomePage == fromIndex -> toIndex
            fromIndex < toIndex && norm.defaultHomePage in (fromIndex + 1)..toIndex -> norm.defaultHomePage - 1
            fromIndex > toIndex && norm.defaultHomePage in toIndex until fromIndex -> norm.defaultHomePage + 1
            else -> norm.defaultHomePage
        }
        return norm.copy(items = mapped, defaultHomePage = newDefault).normalized()
    }

    fun removePage(
        state: PhoneWorkspaceState,
        pageIndex: Int,
        cols: Int,
        rows: Int,
        moveItemsToAdjacent: Boolean = true,
    ): PhoneWorkspaceState {
        val norm = state.normalized()
        if (norm.pageCount <= 1 || pageIndex !in 0 until norm.pageCount) return norm
        val orphaned = norm.items.filter { it.page == pageIndex }
        val shifted = norm.items
            .filterNot { it.page == pageIndex }
            .map { if (it.page > pageIndex) relocate(it, it.page - 1, it.cellX, it.cellY) else it }
        val nextCount = (norm.pageCount - 1).coerceAtLeast(1)
        val nextDefault = when {
            norm.defaultHomePage == pageIndex -> (pageIndex - 1).coerceIn(0, nextCount - 1)
            norm.defaultHomePage > pageIndex -> norm.defaultHomePage - 1
            else -> norm.defaultHomePage
        }
        var result = norm.copy(pageCount = nextCount, items = shifted, defaultHomePage = nextDefault).normalized()
        if (moveItemsToAdjacent && orphaned.isNotEmpty()) {
            val preferred = (pageIndex - 1).coerceIn(0, result.pageCount - 1)
            for (item in orphaned) {
                val (tp, tx, ty) = findFirstFreeSlot(result, item.spanX, item.spanY, cols, rows, preferredPage = preferred)
                val placed = relocate(item, tp, tx, ty)
                result = result.copy(pageCount = maxOf(result.pageCount, tp + 1), items = result.items + placed).normalized()
            }
        }
        return pruneEmptyTrailingPages(result)
    }

    fun moveItemToPage(
        state: PhoneWorkspaceState,
        itemId: String,
        targetPage: Int,
        cols: Int,
        rows: Int,
        pruneTrailing: Boolean = true,
    ): PhoneWorkspaceState {
        val norm = state.normalized()
        val moving = norm.items.firstOrNull { it.id == itemId } ?: return norm
        val tp = targetPage.coerceAtLeast(0)
        if (moving.page == tp) return norm
        val without = norm.items.filterNot { it.id == itemId }
        val tempState = norm.copy(pageCount = maxOf(norm.pageCount, tp + 1), items = without)
        val (resolvedPage, x, y) = findFirstFreeSlot(tempState, moving.spanX, moving.spanY, cols, rows, preferredPage = tp)
        val placed = relocate(moving, resolvedPage, x, y)
        val updated = tempState.copy(pageCount = maxOf(tempState.pageCount, resolvedPage + 1), items = without + placed).normalized()
        return if (pruneTrailing) pruneEmptyTrailingPages(updated) else updated
    }

    /**
     * Packs movable 1x1 tiles on [pageIndex] into top-to-bottom, left-to-right free slots
     * around anchored widgets so accidental gaps are closed in one tap.
     */
    fun compactPage(
        state: PhoneWorkspaceState,
        pageIndex: Int,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val norm = state.normalized()
        if (pageIndex !in 0 until norm.pageCount) return norm
        val otherItems = norm.items.filter { it.page != pageIndex }
        val widgets = norm.items.filter { it.page == pageIndex && (it is PhoneGridItem.WidgetTile || it is PhoneGridItem.SmartWidgetTile) }
        val movable = norm.items
            .filter { it.page == pageIndex && it !is PhoneGridItem.WidgetTile && it !is PhoneGridItem.SmartWidgetTile }
            .sortedWith(compareBy({ it.cellY }, { it.cellX }))
        val placed = widgets.toMutableList()
        for (item in movable) {
            var target: Pair<Int, Int>? = null
            outer@ for (y in 0 until rows) {
                for (x in 0 until cols) {
                    if (isAreaFree(placed, pageIndex, x, y, item.spanX, item.spanY, cols, rows)) {
                        target = x to y
                        break@outer
                    }
                }
            }
            val (tx, ty) = target ?: (item.cellX to item.cellY)
            placed.add(relocate(item, pageIndex, tx, ty))
        }
        return norm.copy(items = otherItems + placed).normalized()
    }

    /**
     * Reflows every widget and movable 1x1 tile cleanly when grid dimensions change so:
     * - expanding (e.g. 4x5 -> 5x6) fills the newly available columns/rows,
     * - shrinking (e.g. 5x6 -> 4x4) keeps every widget and icon strictly inside bounds.
     */
    fun reflowForGrid(state: PhoneWorkspaceState, cols: Int, rows: Int): PhoneWorkspaceState {
        val c = cols.coerceIn(4, 8)
        val r = rows.coerceIn(4, 10)
        val norm = state.normalized()
        val widgets = norm.items
            .filter { it is PhoneGridItem.WidgetTile || it is PhoneGridItem.SmartWidgetTile }
            .sortedWith(compareBy({ it.page }, { it.cellY }, { it.cellX }))
        val movable = norm.items
            .filterNot { it is PhoneGridItem.WidgetTile || it is PhoneGridItem.SmartWidgetTile }
            .sortedWith(compareBy({ it.page }, { it.cellY }, { it.cellX }))

        val placed = mutableListOf<PhoneGridItem>()
        for (w in widgets) {
            val sx = w.spanX.coerceIn(1, c)
            val sy = w.spanY.coerceIn(1, r)
            val prefX = w.cellX.coerceIn(0, c - sx)
            val prefY = w.cellY.coerceIn(0, r - sy)
            val (tp, tx, ty) = if (isAreaFree(placed, w.page, prefX, prefY, sx, sy, c, r)) {
                Triple(w.page, prefX, prefY)
            } else {
                findFirstFreeSlot(PhoneWorkspaceState(maxOf(norm.pageCount, w.page + 1), placed, norm.dock), sx, sy, c, r, w.page)
            }
            val resized = when (w) {
                is PhoneGridItem.WidgetTile -> w.copy(page = tp, cellX = tx, cellY = ty, spanX = sx, spanY = sy)
                is PhoneGridItem.SmartWidgetTile -> w.copy(page = tp, cellX = tx, cellY = ty, spanX = sx, spanY = sy)
                else -> relocate(w, tp, tx, ty)
            }
            placed.add(resized)
        }
        var nextPages = maxOf(1, norm.pageCount, (placed.maxOfOrNull { it.page + 1 } ?: 1))
        for (item in movable) {
            val (tp, tx, ty) = findFirstFreeSlot(PhoneWorkspaceState(nextPages, placed, norm.dock), 1, 1, c, r, preferredPage = 0)
            placed.add(relocate(item, tp, tx, ty))
            if (tp + 1 > nextPages) nextPages = tp + 1
        }
        return pruneEmptyTrailingPages(
            norm.copy(pageCount = nextPages, items = placed, gridCols = c, gridRows = r).normalized(),
        )
    }

    private fun relocate(item: PhoneGridItem, page: Int, x: Int, y: Int): PhoneGridItem = when (item) {
        is PhoneGridItem.AppTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.ShortcutTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.FolderTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.WidgetTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.SmartWidgetTile -> item.copy(page = page, cellX = x, cellY = y)
    }

    private fun shortId(): String = UUID.randomUUID().toString().take(6)
}
