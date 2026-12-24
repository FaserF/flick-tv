// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import de.faserf.cast.continuity.ClipboardFilterResult
import de.faserf.cast.continuity.ClipboardPrivacyFilter
import de.faserf.common.FaserfLogger
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Universal Clipboard 2.0 service enforcing [ClipboardPrivacyFilter], OS `EXTRA_IS_SENSITIVE`,
 * Kids mode blocking, and a bounded 20-item history synced via [ServerHandoffClient].
 */
class UniversalClipboardService(
    private val context: Context,
    private val serverClient: ServerHandoffClient,
    private val isKidsMode: () -> Boolean = { false },
    private val deviceNameProvider: () -> String = { "Android" },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clipboard = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val listening = AtomicBoolean(false)

    private val _syncEnabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val syncEnabled: StateFlow<Boolean> = _syncEnabled.asStateFlow()

    private val _history = MutableStateFlow<List<ClipboardEntry>>(emptyList())
    val history: StateFlow<List<ClipboardEntry>> = _history.asStateFlow()

    @Volatile
    private var lastSyncedText: String = ""

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!_syncEnabled.value) return@OnPrimaryClipChangedListener
        val clip = clipboard?.primaryClip ?: return@OnPrimaryClipChangedListener
        if (clip.itemCount == 0) return@OnPrimaryClipChangedListener
        val text = clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        val sensitive = isClipSensitive(clip.description)
        val decision = evaluateForSync(
            text = text,
            isSensitive = sensitive,
            kidsMode = isKidsMode(),
            syncEnabled = _syncEnabled.value,
        )
        if (!decision.allowed) {
            FaserfLogger.d(TAG, "Clipboard sync skipped (${decision.reason})")
            return@OnPrimaryClipChangedListener
        }
        if (text == lastSyncedText) return@OnPrimaryClipChangedListener
        lastSyncedText = text
        pushText(text, kind = if (text.startsWith("http://") || text.startsWith("https://")) "url" else "text")
    }

    fun start() {
        if (!listening.compareAndSet(false, true)) return
        runCatching { clipboard?.addPrimaryClipChangedListener(listener) }
            .onFailure {
                listening.set(false)
                FaserfLogger.w(TAG, "Clipboard listener failed: ${it.message}", it)
            }
        scope.launch { refreshHistory() }
    }

    fun stop() {
        if (!listening.compareAndSet(true, false)) return
        runCatching { clipboard?.removePrimaryClipChangedListener(listener) }
            .onFailure { FaserfLogger.d(TAG, "Clipboard listener remove ignored: ${it.message}") }
    }

    fun setEnabled(enabled: Boolean) {
        _syncEnabled.value = enabled
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun pushText(text: String, kind: String = "text", isSensitive: Boolean = false): ClipboardFilterResult {
        val decision = evaluateForSync(text, isSensitive = isSensitive, kidsMode = isKidsMode(), syncEnabled = _syncEnabled.value)
        if (!decision.allowed) return decision
        val entry = ClipboardEntry(
            entryId = "cb-${UUID.randomUUID().toString().take(8)}",
            text = text.take(MAX_TEXT_CHARS),
            kind = kind,
            sourceDevice = deviceNameProvider(),
            timestampMs = System.currentTimeMillis(),
        )
        prependHistory(entry)
        scope.launch {
            serverClient.postClipboard(text = entry.text, kind = entry.kind)
        }
        return decision
    }

    fun ingestRemoteEntry(entry: ClipboardEntry) {
        if (!_syncEnabled.value || isKidsMode()) return
        if (entry.text.isNotBlank() && !ClipboardPrivacyFilter.isAllowed(entry.text, kidsMode = isKidsMode())) return
        prependHistory(entry)
    }

    fun copyToLocal(entry: ClipboardEntry) {
        val mgr = clipboard ?: return
        lastSyncedText = entry.text
        runCatching {
            mgr.setPrimaryClip(ClipData.newPlainText("FaserF Handoff", entry.text))
        }.onFailure { FaserfLogger.w(TAG, "Local clipboard copy failed: ${it.message}", it) }
    }

    suspend fun refreshHistory() {
        val fetched = serverClient.fetchClipboardHistory(limit = MAX_HISTORY_ITEMS)
        if (fetched.isNotEmpty()) {
            _history.value = fetched.take(MAX_HISTORY_ITEMS)
        }
    }

    suspend fun deleteEntry(entryId: String) {
        _history.value = _history.value.filterNot { it.entryId == entryId }
        serverClient.deleteClipboardEntry(entryId)
    }

    private fun prependHistory(entry: ClipboardEntry) {
        val updated = buildList {
            add(entry)
            addAll(_history.value.filterNot { it.entryId == entry.entryId || (it.text == entry.text && it.fileUrl == entry.fileUrl) })
        }.take(MAX_HISTORY_ITEMS)
        _history.value = updated
    }

    private fun isClipSensitive(description: ClipDescription?): Boolean {
        val extras = description?.extras ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
        } else {
            extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
        }
    }

    companion object {
        private const val TAG = "UniversalClipboard"
        private const val PREFS_NAME = "faserf_universal_clipboard"
        private const val KEY_ENABLED = "sync_enabled"
        const val MAX_HISTORY_ITEMS = 20
        private const val MAX_TEXT_CHARS = 8_000

        /** Pure JVM-testable privacy & preference gate. */
        fun evaluateForSync(
            text: String,
            isSensitive: Boolean = false,
            kidsMode: Boolean = false,
            syncEnabled: Boolean = true,
        ): ClipboardFilterResult {
            if (!syncEnabled) return ClipboardFilterResult(allowed = false, reason = "sync_disabled")
            return ClipboardPrivacyFilter.evaluate(
                text = text,
                isSensitive = isSensitive,
                kidsMode = kidsMode,
            )
        }
    }
}
