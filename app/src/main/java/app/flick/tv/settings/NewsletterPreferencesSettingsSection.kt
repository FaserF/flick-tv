// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.NewsletterPreferencesHelper
import de.faserf.recommendation.NewsletterUserPreferencesDto
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Builds the native per-user Jellyfin Newsletter settings sub-page synced directly
 * with StreamHub `/StreamHub/Newsletter/Me`.
 */
internal fun buildNewsletterSettingsSubPage(
    configStore: EcosystemConfigStore,
    prefs: NewsletterUserPreferencesDto,
    statusLabel: String,
    coroutineScope: CoroutineScope,
    onPrefsChanged: (NewsletterUserPreferencesDto) -> Unit,
    onStatusChanged: (String) -> Unit,
    onEditEmail: () -> Unit,
    onMessage: (String) -> Unit,
): SettingsEntry.SubPage {
    fun persist(next: NewsletterUserPreferencesDto, okMessage: String) {
        onPrefsChanged(next)
        onStatusChanged("Saving…")
        coroutineScope.launch {
            NewsletterPreferencesHelper.updatePreferences(configStore.current, next)
                .onSuccess { saved ->
                    onPrefsChanged(saved)
                    onStatusChanged("Synced with StreamHub")
                    onMessage(okMessage)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Sync failed"
                    onStatusChanged("Offline / $msg")
                    onMessage("Newsletter sync failed: $msg")
                }
        }
    }

    val animeChoice = when (prefs.includeAnime) {
        true -> "on"
        false -> "off"
        null -> "auto"
    }
    val freqChoice = prefs.frequency.lowercase().takeIf { it == "weekly" || it == "monthly" } ?: "weekly"
    val langChoice = prefs.language?.lowercase().takeIf { it == "de" || it == "en" } ?: "de"

    return SettingsEntry.SubPage(
        id = "sub_jellyfin_newsletter",
        title = "Newsletter (StreamHub)",
        summary = "${if (prefs.enabled) "Aktiv" else "Aus"} · $freqChoice · $statusLabel",
        iconKey = "notifications",
        iconTint = SettingsTone.INFO,
        keywords = listOf("newsletter", "jellyfin", "streamhub", "email", "weekly", "monthly", "anime"),
        groups = listOf(
            SettingsCardGroup(
                id = "newsletter_sync_group",
                title = "Jellyfin Newsletter · Sync",
                entries = listOf(
                    SettingsEntry.StatusPill(
                        id = "newsletter_status_pill",
                        title = "StreamHub Newsletter Sync",
                        summary = "/StreamHub/Newsletter/Me",
                        statusLabel = statusLabel,
                        tone = if (statusLabel.contains("Synced", ignoreCase = true)) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.Action(
                        id = "newsletter_refresh",
                        title = "Einstellungen von Jellyfin laden",
                        summary = "Aktuellen Stand von /StreamHub/Newsletter/Me abrufen",
                        iconKey = "restore",
                        onClick = {
                            onStatusChanged("Loading…")
                            coroutineScope.launch {
                                NewsletterPreferencesHelper.getPreferences(configStore.current)
                                    .onSuccess { loaded ->
                                        onPrefsChanged(loaded)
                                        onStatusChanged("Synced with StreamHub")
                                        onMessage("Newsletter preferences loaded")
                                    }
                                    .onFailure { err ->
                                        val msg = err.message ?: "Load failed"
                                        onStatusChanged("Offline / $msg")
                                        onMessage("Could not load newsletter preferences: $msg")
                                    }
                            }
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "newsletter_preferences_group",
                title = "Inhalt & Zustellung",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "newsletter_enabled",
                        title = "Newsletter aktiviert",
                        summary = "Persönliche Übersicht für neue Jellyfin-Titel erhalten",
                        checked = prefs.enabled,
                        onCheckedChange = { enabled ->
                            persist(prefs.copy(enabled = enabled), if (enabled) "Newsletter aktiviert" else "Newsletter pausiert")
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "newsletter_include_watched",
                        title = "Bereits angefangene oder gesehene Titel trotzdem zeigen",
                        summary = "Opt-In, Standard: Aus — neue reguläre Folgen deiner Serien kommen immer rein",
                        checked = prefs.includeWatchedOrInProgress,
                        onCheckedChange = { include ->
                            persist(
                                prefs.copy(includeWatchedOrInProgress = include),
                                if (include) "Angefangene/gesehene Titel aktiviert" else "Nur ungesehene Titel + neue Folgen",
                            )
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "newsletter_anime_mode",
                        title = "Anime im Newsletter",
                        summary = "Automatisch anhand deines Profils oder fest ein-/ausschalten",
                        selectedId = animeChoice,
                        options = listOf(
                            SettingsChoiceOption("auto", "Auto", "Folgt deinem Sehverhalten"),
                            SettingsChoiceOption("on", "Ein", "Anime immer aufnehmen"),
                            SettingsChoiceOption("off", "Aus", "Anime ausblenden"),
                        ),
                        onSelect = { mode ->
                            val nextAnime = when (mode) {
                                "on" -> true
                                "off" -> false
                                else -> null
                            }
                            persist(prefs.copy(includeAnime = nextAnime), "Anime-Einstellung gespeichert")
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "newsletter_frequency",
                        title = "Versandintervall",
                        selectedId = freqChoice,
                        options = listOf(
                            SettingsChoiceOption("weekly", "Wöchentlich (weekly)"),
                            SettingsChoiceOption("monthly", "Monatlich (monthly)"),
                        ),
                        onSelect = { freq ->
                            persist(prefs.copy(frequency = freq), "Intervall: $freq")
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "newsletter_language",
                        title = "Sprache",
                        selectedId = langChoice,
                        options = listOf(
                            SettingsChoiceOption("de", "Deutsch (de)"),
                            SettingsChoiceOption("en", "English (en)"),
                        ),
                        onSelect = { lang ->
                            persist(prefs.copy(language = lang), "Sprache: $lang")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "newsletter_email_override",
                        title = "Abweichende E-Mail-Adresse",
                        summary = prefs.emailOverride?.takeIf { it.isNotBlank() } ?: "Standard-Adresse des Kontos verwenden",
                        iconKey = "tune",
                        onClick = onEditEmail,
                    ),
                ),
            ),
        ),
    )
}

@Composable
internal fun NewsletterEmailOverrideDialog(
    initialEmail: String,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initialEmail) { mutableStateOf(initialEmail) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Newsletter E-Mail-Adresse") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                placeholder = { Text("leer = Standard-Konto-Adresse") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(draft.trim().takeIf { it.isNotBlank() })
                onDismiss()
            }) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}
