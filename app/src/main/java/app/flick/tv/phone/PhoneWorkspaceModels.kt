// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import app.flick.tv.apps.AppEntry
import app.flick.tv.home.PixelPhoneDefaults
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val DOCK_SLOT_COUNT = 5
const val MAX_DOCK_SLOT_COUNT = 7

sealed interface PhoneGridItem {
    val id: String
    val page: Int
    val cellX: Int
    val cellY: Int
    val spanX: Int
    val spanY: Int

    data class AppTile(
        override val id: String,
        val packageName: String,
        override val page: Int,
        override val cellX: Int,
        override val cellY: Int,
        val swipeShortcutId: String? = null,
        val userSerial: Long = 0L,
    ) : PhoneGridItem {
        override val spanX: Int get() = 1
        override val spanY: Int get() = 1
    }

    data class ShortcutTile(
        override val id: String,
        val packageName: String,
        val shortcutId: String,
        val label: String,
        val intentUri: String,
        override val page: Int,
        override val cellX: Int,
        override val cellY: Int,
        val userSerial: Long = 0L,
    ) : PhoneGridItem {
        override val spanX: Int get() = 1
        override val spanY: Int get() = 1
    }

    data class FolderTile(
        override val id: String,
        val title: String,
        val packages: List<String>,
        override val page: Int,
        override val cellX: Int,
        override val cellY: Int,
        val swipeFirstApp: Boolean = true,
    ) : PhoneGridItem {
        override val spanX: Int get() = 1
        override val spanY: Int get() = 1
    }

    data class WidgetTile(
        override val id: String,
        val appWidgetId: Int,
        val provider: String,
        override val page: Int,
        override val cellX: Int,
        override val cellY: Int,
        override val spanX: Int,
        override val spanY: Int,
    ) : PhoneGridItem

    /** Declarative native Launcher Smart Widget (zero OS bind permissions required). */
    data class SmartWidgetTile(
        override val id: String,
        val widgetId: String,
        val titleOverride: String = "",
        val configJson: String = "{}",
        override val page: Int,
        override val cellX: Int,
        override val cellY: Int,
        override val spanX: Int,
        override val spanY: Int,
    ) : PhoneGridItem
}

sealed interface PhoneDockItem {
    data class App(val packageName: String, val userSerial: Long = 0L) : PhoneDockItem
    data class Folder(
        val id: String,
        val title: String,
        val packages: List<String>,
        val swipeFirstApp: Boolean = true,
    ) : PhoneDockItem
    data class Shortcut(
        val packageName: String,
        val shortcutId: String,
        val label: String,
        val intentUri: String,
        val userSerial: Long = 0L,
    ) : PhoneDockItem
    data object Empty : PhoneDockItem
}

data class PhoneWorkspaceState(
    val pageCount: Int = 1,
    val items: List<PhoneGridItem> = emptyList(),
    val dock: List<PhoneDockItem> = List(MAX_DOCK_SLOT_COUNT) { PhoneDockItem.Empty },
    val defaultHomePage: Int = 0,
    val gridCols: Int = 0,
    val gridRows: Int = 0,
) {
    fun normalized(): PhoneWorkspaceState {
        val paddedDock = if (dock.size >= MAX_DOCK_SLOT_COUNT) dock.take(MAX_DOCK_SLOT_COUNT)
        else dock + List(MAX_DOCK_SLOT_COUNT - dock.size) { PhoneDockItem.Empty }
        val maxPage = items.maxOfOrNull { it.page + 1 } ?: 1
        val nextCount = maxOf(1, pageCount, maxPage)
        val clampedHome = defaultHomePage.coerceIn(0, nextCount - 1)
        return copy(pageCount = nextCount, dock = paddedDock, defaultHomePage = clampedHome)
    }
}

object PhoneWorkspaceCodec {
    fun encode(state: PhoneWorkspaceState): String {
        val norm = state.normalized()
        val itemsArr = JSONArray()
        norm.items.forEach { item ->
            val o = JSONObject()
                .put("id", item.id)
                .put("page", item.page)
                .put("x", item.cellX)
                .put("y", item.cellY)
            when (item) {
                is PhoneGridItem.AppTile -> o.put("type", "app")
                    .put("pkg", item.packageName)
                    .put("swipe", item.swipeShortcutId.orEmpty())
                    .apply { if (item.userSerial > 0L) put("us", item.userSerial) }
                is PhoneGridItem.ShortcutTile -> o.put("type", "shortcut")
                    .put("pkg", item.packageName)
                    .put("sid", item.shortcutId)
                    .put("label", item.label)
                    .put("uri", item.intentUri)
                    .apply { if (item.userSerial > 0L) put("us", item.userSerial) }
                is PhoneGridItem.FolderTile -> o.put("type", "folder")
                    .put("title", item.title)
                    .put("pkgs", JSONArray(item.packages))
                    .put("swipeFirst", item.swipeFirstApp)
                is PhoneGridItem.WidgetTile -> o.put("type", "widget")
                    .put("wid", item.appWidgetId)
                    .put("provider", item.provider)
                    .put("sx", item.spanX)
                    .put("sy", item.spanY)
                is PhoneGridItem.SmartWidgetTile -> o.put("type", "smart_widget")
                    .put("swid", item.widgetId)
                    .apply {
                        if (item.titleOverride.isNotBlank()) put("title", item.titleOverride)
                        if (item.configJson.isNotBlank() && item.configJson != "{}") {
                            runCatching { JSONObject(item.configJson) }.getOrNull()?.let { put("cfg", it) }
                        }
                    }
                    .put("sx", item.spanX)
                    .put("sy", item.spanY)
            }
            itemsArr.put(o)
        }
        val dockArr = JSONArray()
        norm.dock.forEach { slot ->
            val o = JSONObject()
            when (slot) {
                is PhoneDockItem.App -> o.put("type", "app")
                    .put("pkg", slot.packageName)
                    .apply { if (slot.userSerial > 0L) put("us", slot.userSerial) }
                is PhoneDockItem.Folder -> o.put("type", "folder")
                    .put("id", slot.id)
                    .put("title", slot.title)
                    .put("pkgs", JSONArray(slot.packages))
                    .put("swipeFirst", slot.swipeFirstApp)
                is PhoneDockItem.Shortcut -> o.put("type", "shortcut")
                    .put("pkg", slot.packageName)
                    .put("sid", slot.shortcutId)
                    .put("label", slot.label)
                    .put("uri", slot.intentUri)
                    .apply { if (slot.userSerial > 0L) put("us", slot.userSerial) }
                PhoneDockItem.Empty -> o.put("type", "empty")
            }
            dockArr.put(o)
        }
        return JSONObject()
            .put("version", 5)
            .put("pageCount", norm.pageCount)
            .put("gridCols", norm.gridCols)
            .put("gridRows", norm.gridRows)
            .apply { if (norm.defaultHomePage > 0) put("defaultPage", norm.defaultHomePage) }
            .put("items", itemsArr)
            .put("dock", dockArr)
            .toString()
    }

    fun decode(raw: String): PhoneWorkspaceState? = runCatching {
        val root = JSONObject(raw)
        val pageCount = root.optInt("pageCount", 1).coerceAtLeast(1)
        val defaultHomePage = root.optInt("defaultPage", 0).coerceAtLeast(0)
        val gridCols = root.optInt("gridCols", 0).coerceAtLeast(0)
        val gridRows = root.optInt("gridRows", 0).coerceAtLeast(0)
        val itemsArr = root.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until itemsArr.length()) {
                val o = itemsArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                val page = o.optInt("page", 0).coerceAtLeast(0)
                val x = o.optInt("x", 0).coerceAtLeast(0)
                val y = o.optInt("y", 0).coerceAtLeast(0)
                when (o.optString("type")) {
                    "app" -> o.optString("pkg").takeIf { it.isNotBlank() }?.let { pkg ->
                        add(
                            PhoneGridItem.AppTile(
                                id = id,
                                packageName = pkg,
                                page = page,
                                cellX = x,
                                cellY = y,
                                swipeShortcutId = o.optString("swipe").ifBlank { null },
                                userSerial = o.optLong("us", 0L).coerceAtLeast(0L),
                            ),
                        )
                    }
                    "shortcut" -> add(
                        PhoneGridItem.ShortcutTile(
                            id = id,
                            packageName = o.optString("pkg"),
                            shortcutId = o.optString("sid"),
                            label = o.optString("label"),
                            intentUri = o.optString("uri"),
                            page = page,
                            cellX = x,
                            cellY = y,
                            userSerial = o.optLong("us", 0L).coerceAtLeast(0L),
                        ),
                    )
                    "folder" -> {
                        val arr = o.optJSONArray("pkgs") ?: JSONArray()
                        val pkgs = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                        if (pkgs.isNotEmpty()) {
                            add(PhoneGridItem.FolderTile(id, o.optString("title", "Folder"), pkgs, page, x, y, o.optBoolean("swipeFirst", true)))
                        }
                    }
                    "widget" -> add(
                        PhoneGridItem.WidgetTile(
                            id = id,
                            appWidgetId = o.optInt("wid", -1),
                            provider = o.optString("provider"),
                            page = page,
                            cellX = x,
                            cellY = y,
                            spanX = o.optInt("sx", 2).coerceAtLeast(1),
                            spanY = o.optInt("sy", 1).coerceAtLeast(1),
                        ),
                    )
                    "smart_widget" -> o.optString("swid").takeIf { it.isNotBlank() }?.let { swid ->
                        add(
                            PhoneGridItem.SmartWidgetTile(
                                id = id,
                                widgetId = swid,
                                titleOverride = o.optString("title"),
                                configJson = o.optJSONObject("cfg")?.toString() ?: "{}",
                                page = page,
                                cellX = x,
                                cellY = y,
                                spanX = o.optInt("sx", 2).coerceIn(1, 8),
                                spanY = o.optInt("sy", 1).coerceIn(1, 10),
                            ),
                        )
                    }
                }
            }
        }
        val dockArr = root.optJSONArray("dock") ?: JSONArray()
        val dock = (0 until dockArr.length()).map { i ->
            val o = dockArr.optJSONObject(i) ?: return@map PhoneDockItem.Empty
            when (o.optString("type")) {
                "app" -> o.optString("pkg").takeIf { it.isNotBlank() }?.let { pkg ->
                    PhoneDockItem.App(pkg, o.optLong("us", 0L).coerceAtLeast(0L))
                } ?: PhoneDockItem.Empty
                "folder" -> {
                    val arr = o.optJSONArray("pkgs") ?: JSONArray()
                    val pkgs = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                    if (pkgs.isEmpty()) PhoneDockItem.Empty
                    else PhoneDockItem.Folder(o.optString("id", "dock_folder_$i"), o.optString("title", "Folder"), pkgs, o.optBoolean("swipeFirst", true))
                }
                "shortcut" -> PhoneDockItem.Shortcut(
                    packageName = o.optString("pkg"),
                    shortcutId = o.optString("sid"),
                    label = o.optString("label"),
                    intentUri = o.optString("uri"),
                    userSerial = o.optLong("us", 0L).coerceAtLeast(0L),
                )
                else -> PhoneDockItem.Empty
            }
        }
        PhoneWorkspaceState(pageCount, items, dock, defaultHomePage, gridCols, gridRows).normalized()
    }.getOrNull()
}

class PhoneWorkspaceStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var pendingSave: PhoneWorkspaceState? = null
    private val saveRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _state = MutableStateFlow(PhoneWorkspaceState())
    val state: StateFlow<PhoneWorkspaceState> = _state.asStateFlow()

    init {
        ioScope.launch {
            val loaded = readFromDisk()
            if (loaded != PhoneWorkspaceState() && _state.value == PhoneWorkspaceState()) {
                _state.value = loaded
            }
        }
    }

    val current: PhoneWorkspaceState get() = _state.value

    private fun readFromDisk(): PhoneWorkspaceState {
        if (!file.exists()) return PhoneWorkspaceState()
        return runCatching { PhoneWorkspaceCodec.decode(file.readText(Charsets.UTF_8)) }
            .onFailure { FaserfLogger.w("PhoneWorkspaceStore", "Read failed", it) }
            .getOrNull() ?: PhoneWorkspaceState()
    }

    fun ensureMigrated(apps: List<AppEntry>, cfg: FaserfRuntimeConfig, cols: Int, rows: Int) {
        syncGridLayout(apps, cfg, cols, rows, DOCK_SLOT_COUNT)
    }

    fun syncGridLayout(
        apps: List<AppEntry>,
        cfg: FaserfRuntimeConfig,
        cols: Int,
        rows: Int,
        dockSlots: Int = DOCK_SLOT_COUNT,
    ) {
        if (apps.isEmpty()) return
        val cur = _state.value
        val c = cols.coerceIn(4, 8)
        val r = rows.coerceIn(4, 10)
        if (cur.items.isEmpty() && cur.dock.all { it == PhoneDockItem.Empty }) {
            val hotseat = PixelPhoneDefaults.resolveHotseat(apps, cfg)
            val home = PixelPhoneDefaults.resolveHomeApps(apps, cfg, hotseat)
            save(
                PhoneWorkspaceOps.migrateFromLists(
                    homePackages = home.map { it.packageName },
                    dockPackages = hotseat.map { it.packageName },
                    cols = c,
                    rows = r,
                    dockSlots = dockSlots,
                ),
            )
            return
        }
        val hasOutOfBounds = cur.items.any { it.cellX + it.spanX > c || it.cellY + it.spanY > r }
        if (cur.gridCols != c || cur.gridRows != r || hasOutOfBounds) {
            save(PhoneWorkspaceOps.reflowForGrid(cur, c, r))
        }
    }

    fun update(transform: (PhoneWorkspaceState) -> PhoneWorkspaceState) {
        save(transform(_state.value).normalized())
    }

    /** Atomically replaces the entire workspace state (used by declarative config import/restore). */
    fun replaceState(next: PhoneWorkspaceState) {
        save(next.normalized())
    }

    fun reset(apps: List<AppEntry>, cfg: FaserfRuntimeConfig, cols: Int, rows: Int) {
        val hotseat = PixelPhoneDefaults.resolveHotseat(apps, cfg)
        val home = PixelPhoneDefaults.resolveHomeApps(apps, cfg, hotseat)
        save(PhoneWorkspaceOps.migrateFromLists(home.map { it.packageName }, hotseat.map { it.packageName }, cols, rows))
    }

    private fun save(next: PhoneWorkspaceState) {
        _state.value = next
        pendingSave = next
        startSaveWorkerIfNeeded()
    }

    private fun startSaveWorkerIfNeeded() {
        if (!saveRunning.compareAndSet(false, true)) return
        ioScope.launch {
            try {
                while (true) {
                    val snapshot = pendingSave ?: break
                    pendingSave = null
                    runCatching {
                        val encoded = PhoneWorkspaceCodec.encode(snapshot)
                        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
                        tmp.writeText(encoded, Charsets.UTF_8)
                        if (!tmp.renameTo(file)) {
                            file.writeText(encoded, Charsets.UTF_8)
                            tmp.delete()
                        }
                    }.onFailure { FaserfLogger.w("PhoneWorkspaceStore", "Save failed", it) }
                }
            } finally {
                saveRunning.set(false)
                if (pendingSave != null) {
                    startSaveWorkerIfNeeded()
                }
            }
        }
    }

    companion object {
        private const val FILE_NAME = "phone_workspace_v2.json"

        @Volatile
        private var cached: PhoneWorkspaceStore? = null

        fun get(context: Context): PhoneWorkspaceStore =
            cached ?: synchronized(this) {
                cached ?: PhoneWorkspaceStore(context.applicationContext).also { cached = it }
            }

        fun clearDisk(context: Context) {
            val store = get(context)
            runCatching { File(context.applicationContext.filesDir, FILE_NAME).delete() }
            store._state.value = PhoneWorkspaceState()
        }
    }
}
