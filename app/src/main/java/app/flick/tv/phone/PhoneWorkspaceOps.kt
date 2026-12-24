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
    ): PhoneWorkspaceState {
        val c = cols.coerceIn(4, 8)
        val r = rows.coerceIn(4, 10)
        val dock = MutableList<PhoneDockItem>(DOCK_SLOT_COUNT) { PhoneDockItem.Empty }
        dockPackages.distinct().take(DOCK_SLOT_COUNT).forEachIndexed { idx, pkg ->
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
        return PhoneWorkspaceState(pages, items, dock).normalized()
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
    ): PhoneWorkspaceState {
        val (page, x, y) = findFirstFreeSlot(state, 1, 1, cols, rows, preferredPage)
        val tile = PhoneGridItem.AppTile("app_${packageName}_${shortId()}", packageName, page, x, y)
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
    ): PhoneWorkspaceState {
        val (page, x, y) = findFirstFreeSlot(state, 1, 1, cols, rows, preferredPage)
        val tile = PhoneGridItem.ShortcutTile("sc_${packageName}_${shortcutId}_${shortId()}", packageName, shortcutId, label, intentUri, page, x, y)
        return state.copy(pageCount = maxOf(state.pageCount, page + 1), items = state.items + tile).normalized()
    }

    fun removeItem(state: PhoneWorkspaceState, itemId: String): PhoneWorkspaceState =
        state.copy(items = state.items.filterNot { it.id == itemId }).normalized()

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
            val target = state.items.firstOrNull {
                it.id != itemId && it.page == tp && it.cellX == tx && it.cellY == ty
            }
            if (target is PhoneGridItem.AppTile) {
                val folder = PhoneGridItem.FolderTile(
                    id = "folder_${shortId()}",
                    title = "Folder",
                    packages = listOf(target.packageName, moving.packageName).distinct(),
                    page = tp,
                    cellX = tx,
                    cellY = ty,
                )
                val nextItems = state.items.filterNot { it.id == itemId || it.id == target.id } + folder
                return state.copy(items = nextItems).normalized()
            }
            if (target is PhoneGridItem.FolderTile) {
                val updated = target.copy(packages = (target.packages + moving.packageName).distinct())
                val nextItems = state.items.filterNot { it.id == itemId }.map { if (it.id == target.id) updated else it }
                return state.copy(items = nextItems).normalized()
            }
        }
        return state
    }

    fun extractFromFolder(
        state: PhoneWorkspaceState,
        folderId: String,
        packageName: String,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val folder = state.items.firstOrNull { it.id == folderId } as? PhoneGridItem.FolderTile ?: return state
        val remaining = folder.packages.filterNot { it == packageName }
        val baseItems = when {
            remaining.isEmpty() -> state.items.filterNot { it.id == folderId }
            remaining.size == 1 -> state.items.map {
                if (it.id == folderId) PhoneGridItem.AppTile("app_${remaining.first()}_${shortId()}", remaining.first(), folder.page, folder.cellX, folder.cellY)
                else it
            }
            else -> state.items.map { if (it.id == folderId) folder.copy(packages = remaining) else it }
        }
        val intermediate = state.copy(items = baseItems)
        return addAppToHome(intermediate, packageName, cols, rows, preferredPage = folder.page)
    }

    fun resizeWidgetClamped(
        state: PhoneWorkspaceState,
        widgetId: String,
        newSpanX: Int,
        newSpanY: Int,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val widget = state.items.firstOrNull { it.id == widgetId } as? PhoneGridItem.WidgetTile ?: return state
        val sx = newSpanX.coerceIn(1, cols)
        val sy = newSpanY.coerceIn(1, rows)
        val cx = widget.cellX.coerceIn(0, cols - sx)
        val cy = widget.cellY.coerceIn(0, rows - sy)
        if (!isAreaFree(state.items, widget.page, cx, cy, sx, sy, cols, rows, ignoreId = widgetId)) {
            return state
        }
        val resized = widget.copy(cellX = cx, cellY = cy, spanX = sx, spanY = sy)
        return state.copy(items = state.items.map { if (it.id == widgetId) resized else it }).normalized()
    }

    fun toggleDockPin(state: PhoneWorkspaceState, packageName: String): PhoneWorkspaceState {
        val dock = state.normalized().dock.toMutableList()
        val existing = dock.indexOfFirst { it is PhoneDockItem.App && it.packageName == packageName }
        if (existing >= 0) {
            dock[existing] = PhoneDockItem.Empty
            return state.copy(dock = dock).normalized()
        }
        val free = dock.indexOfFirst { it == PhoneDockItem.Empty }
        if (free >= 0) dock[free] = PhoneDockItem.App(packageName)
        else dock[DOCK_SLOT_COUNT - 1] = PhoneDockItem.App(packageName)
        return state.copy(dock = dock).normalized()
    }

    fun moveItemToDockSlot(state: PhoneWorkspaceState, itemId: String, slotIndex: Int): PhoneWorkspaceState {
        val idx = slotIndex.coerceIn(0, DOCK_SLOT_COUNT - 1)
        val item = state.items.firstOrNull { it.id == itemId } ?: return state
        val dock = state.normalized().dock.toMutableList()
        val dockItem = when (item) {
            is PhoneGridItem.AppTile -> PhoneDockItem.App(item.packageName)
            is PhoneGridItem.FolderTile -> PhoneDockItem.Folder(item.id, item.title, item.packages, item.swipeFirstApp)
            is PhoneGridItem.ShortcutTile -> PhoneDockItem.Shortcut(item.packageName, item.shortcutId, item.label, item.intentUri)
            is PhoneGridItem.WidgetTile -> return state
        }
        dock[idx] = dockItem
        return state.copy(items = state.items.filterNot { it.id == itemId }, dock = dock).normalized()
    }

    private fun relocate(item: PhoneGridItem, page: Int, x: Int, y: Int): PhoneGridItem = when (item) {
        is PhoneGridItem.AppTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.ShortcutTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.FolderTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.WidgetTile -> item.copy(page = page, cellX = x, cellY = y)
    }

    private fun shortId(): String = UUID.randomUUID().toString().take(6)
}
