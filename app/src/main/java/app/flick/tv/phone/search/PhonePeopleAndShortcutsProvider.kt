// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.flick.tv.phone.LocalCalendarAndContactsProvider
import app.flick.tv.phone.PhoneContactMatch
import app.flick.tv.phone.PhoneShortcutMatch
import app.flick.tv.phone.PhoneShortcuts
import de.faserf.plugin.PluginSearchHit
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SearchSecondaryAction
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider

/** On-device Contacts (with Call/SMS quick actions), App Shortcuts & Plugin Search provider. */
class PhonePeopleAndShortcutsProvider(
    private val context: Context,
    private val contactsProvider: () -> List<PhoneContactMatch>,
    private val shortcutsProvider: () -> List<PhoneShortcutMatch>,
    private val pluginHitsProvider: () -> List<PluginSearchHit>,
    private val onCloseDrawer: () -> Unit,
    private val onOpenPluginHit: ((PluginSearchHit) -> Unit)?,
) : UniversalSearchProvider {
    override val id: String = "people_shortcuts_plugins"
    override val scope: SearchScope = SearchScope.PEOPLE
    override val isAsync: Boolean = false

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        if (q.length < 2 && !query.isExplicitCommand) return emptyList()
        val out = mutableListOf<UniversalSearchItem>()

        contactsProvider().take(4).forEachIndexed { idx, contact ->
            val phoneActions = listOf(
                SearchSecondaryAction("call", "Anrufen", "call") {
                    onCloseDrawer()
                    LocalCalendarAndContactsProvider.openContact(context, contact)
                },
                SearchSecondaryAction("sms", "Nachricht", "sms") {
                    onCloseDrawer()
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("sms:"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            )
            out += UniversalSearchItem(
                id = "contact:${contact.id}",
                kind = SearchResultKind.CONTACT,
                scope = SearchScope.PEOPLE,
                title = contact.displayName,
                subtitle = "Kontakt",
                iconKey = "person",
                baseScore = 68.0 - idx * 2.0,
                inlineControl = InlineControl.QuickActions(phoneActions),
                onPrimaryAction = {
                    onCloseDrawer()
                    LocalCalendarAndContactsProvider.openContact(context, contact)
                },
            )
        }

        shortcutsProvider().take(4).forEachIndexed { idx, sc ->
            out += UniversalSearchItem(
                id = "shortcut:${sc.packageName}:${sc.shortcutId}",
                kind = SearchResultKind.APP_SHORTCUT,
                scope = SearchScope.PEOPLE,
                title = sc.label,
                subtitle = "App-Shortcut",
                iconKey = "shortcut",
                baseScore = 64.0 - idx * 2.0,
                onPrimaryAction = {
                    onCloseDrawer()
                    PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, null)
                },
            )
        }

        pluginHitsProvider().take(4).forEachIndexed { idx, hit ->
            out += UniversalSearchItem(
                id = "plugin:${hit.pluginSlug}:${hit.id}",
                kind = SearchResultKind.PLUGIN_HIT,
                scope = SearchScope.PEOPLE,
                title = hit.title,
                subtitle = hit.subtitle.orEmpty().ifBlank { hit.pluginSlug },
                badge = "Plugin",
                iconKey = "open",
                baseScore = 62.0 - idx * 2.0,
                onPrimaryAction = {
                    onCloseDrawer()
                    onOpenPluginHit?.invoke(hit)
                },
            )
        }
        return out
    }
}
