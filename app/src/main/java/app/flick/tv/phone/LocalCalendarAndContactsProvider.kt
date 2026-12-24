// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import de.faserf.common.CalendarEventItem
import de.faserf.common.FaserfLogger
import de.faserf.common.SmartCalendarEngine
import de.faserf.common.SmartCalendarSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class PhoneContactMatch(
    val id: Long,
    val displayName: String,
    val lookupUri: Uri,
)

data class PhoneShortcutMatch(
    val packageName: String,
    val shortcutId: String,
    val label: String,
    val intentUri: String = "",
)

/**
 * Local Android Calendar (`CalendarContract.Instances`), Contacts (`ContactsContract`),
 * and Launcher shortcut deep-search provider. Gracefully returns empty results when
 * runtime permissions are not yet granted.
 */
object LocalCalendarAndContactsProvider {
    fun hasCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    suspend fun loadUpcomingEvents(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        horizonDays: Int = 7,
    ): List<CalendarEventItem> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermission(context)) return@withContext emptyList()
        val endMs = nowMs + horizonDays * 86_400_000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, nowMs - 3_600_000L)
        ContentUris.appendId(builder, endMs)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
        )
        runCatching {
            val out = mutableListOf<CalendarEventItem>()
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext() && out.size < 40) {
                    val title = c.getString(0).orEmpty().trim()
                    if (title.isBlank()) continue
                    val start = c.getLong(3)
                    val end = c.getLong(4).coerceAtLeast(start)
                    out.add(
                        CalendarEventItem(
                            title = title,
                            description = c.getString(1).orEmpty().trim(),
                            location = c.getString(2).orEmpty().trim(),
                            startEpochMs = start,
                            endEpochMs = end,
                            isAllDay = c.getInt(5) == 1,
                        ),
                    )
                }
            }
            out
        }.onFailure {
            FaserfLogger.d("LocalCalendar", "Calendar query failed: ${it.message}")
        }.getOrDefault(emptyList())
    }

    suspend fun summarizeCombinedCalendar(
        context: Context,
        extraEvents: List<CalendarEventItem> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        locale: Locale = Locale.getDefault(),
    ): SmartCalendarSummary? {
        val local = loadUpcomingEvents(context, nowMs)
        val merged = (local + extraEvents).distinctBy { "${it.title.lowercase(Locale.ROOT)}:${it.startEpochMs}" }
        if (merged.isEmpty()) return null
        return SmartCalendarEngine.summarize(merged, nowEpochMs = nowMs, locale = locale)
    }

    suspend fun searchContacts(
        context: Context,
        query: String,
        limit: Int = 4,
    ): List<PhoneContactMatch> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2 || !hasContactsPermission(context)) return@withContext emptyList()
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q))
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.LOOKUP_KEY,
        )
        runCatching {
            val out = mutableListOf<PhoneContactMatch>()
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(0)
                    val name = c.getString(1).orEmpty().trim()
                    val lookupKey = c.getString(2).orEmpty()
                    if (name.isBlank() || lookupKey.isBlank()) continue
                    val lookupUri = ContactsContract.Contacts.getLookupUri(id, lookupKey) ?: continue
                    out.add(PhoneContactMatch(id = id, displayName = name, lookupUri = lookupUri))
                }
            }
            out
        }.onFailure {
            FaserfLogger.d("LocalContacts", "Contacts query failed: ${it.message}")
        }.getOrDefault(emptyList())
    }

    suspend fun searchShortcuts(
        context: Context,
        query: String,
        packages: List<String>,
        limit: Int = 4,
    ): List<PhoneShortcutMatch> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.length < 2) return@withContext emptyList()
        val out = mutableListOf<PhoneShortcutMatch>()
        for (pkg in packages.take(30)) {
            if (out.size >= limit) break
            val shortcuts = PhoneShortcuts.loadForPackage(context, pkg, limit = 4)
            for (sc in shortcuts) {
                val lbl = sc.shortLabel.ifBlank { sc.longLabel }
                if (lbl.lowercase(Locale.ROOT).contains(q)) {
                    out.add(
                        PhoneShortcutMatch(
                            packageName = pkg,
                            shortcutId = sc.id,
                            label = lbl,
                            intentUri = sc.intentUri,
                        ),
                    )
                    if (out.size >= limit) break
                }
            }
        }
        out
    }

    fun openContact(context: Context, contact: PhoneContactMatch) {
        val intent = Intent(Intent.ACTION_VIEW, contact.lookupUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { FaserfLogger.w("LocalContacts", "Failed opening contact ${contact.id}", it) }
    }
}
