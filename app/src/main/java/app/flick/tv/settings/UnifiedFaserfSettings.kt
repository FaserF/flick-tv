// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import app.flick.tv.R
import app.flick.tv.updates.UpdatePhase
import app.flick.tv.updates.UpdateState
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.AdaptiveFaserfSettingsHost
import de.faserf.settingsui.SettingsAccountHeader
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/**
 * Single unified adaptive Settings entrypoint exposing OS, Launcher, Remote,
 * Cinema (~49 V3 settings + Subtitles), Video Bridge (4-tier backend),
 * Servers & Cast paired devices, Music Hub, Hermes Core-6, and GPL-3.0 Credits.
 */
@Composable
fun UnifiedFaserfSettingsHost(
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    cinemaSettings: CinemaSettings = CinemaSettings(),
    onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit = {},
    updateState: UpdateState = UpdateState(),
    castBoundPort: Int = -1,
    pairedCastPeers: List<CastPairedPeer> = emptyList(),
    onUnpairCastPeer: (String) -> Unit = {},
    openIntent: (Intent) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenCinema: () -> Unit = onOpenMediaHub,
    onOpenVideo: () -> Unit = {},
    onOpenStore: () -> Unit = {},
    onOpenHermes: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    initialSectionId: String? = null,
    onOpenWallpaperAndStyle: () -> Unit = {},
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    val tuning by tuningStore.state.collectAsState()
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    var showCredits by remember { mutableStateOf(false) }
    var editingMpvConf by remember { mutableStateOf(false) }
    var editingRecFilter by remember { mutableStateOf<RecFilterField?>(null) }
    var editingVideoFilter by remember { mutableStateOf<VideoFilterField?>(null) }
    val videoSettingsScope = rememberCoroutineScope()
    var activeDeepLinkId by remember(initialSectionId) { mutableStateOf(initialSectionId) }

    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }
    val exportCinemaJson: () -> Unit = {
        val json = cinemaSettings.exportJson()
        clipboard?.setPrimaryClip(ClipData.newPlainText("CinemaSettings", json))
        onMessage(context.getString(R.string.msg_cinema_json_copied))
    }
    val importCinemaJson: () -> Unit = {
        val raw = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (raw.isBlank()) {
            onMessage(context.getString(R.string.msg_clipboard_empty))
        } else {
            runCatching { CinemaSettings.importJson(raw) }
                .onSuccess { imported ->
                    onUpdateCinemaSettings { imported }
                    onMessage(context.getString(R.string.msg_cinema_json_imported))
                }
                .onFailure { onMessage(context.getString(R.string.msg_cinema_json_invalid)) }
        }
    }

    val schema = remember(context, cfg, tuning, ambilightStatusText, isTv, cinemaSettings, castBoundPort, pairedCastPeers, updateState) {
        val osAndLauncher = buildOsAndLauncherSections(
            context = context,
            configStore = configStore,
            tuningStore = tuningStore,
            openIntent = openIntent,
            onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings,
            onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup,
            onTriggerRestore = onTriggerRestore,
            onEditRecFilterField = { editingRecFilter = it },
        )
        val cinemaSection = buildCinemaSection(cinemaSettings, onUpdateCinemaSettings, onOpenCinema, exportCinemaJson, importCinemaJson, onEditMpvConf = { editingMpvConf = true })
        val subtitlesSection = buildCinemaSubtitlesSection(cinemaSettings, onUpdateCinemaSettings)
        val videoSection = buildVideoBackendSection(
            context = context,
            configStore = configStore,
            coroutineScope = videoSettingsScope,
            onOpenVideo = onOpenVideo,
            onEditVideoFilter = { editingVideoFilter = it },
            onMessage = onMessage,
        )
        val serversSection = buildServersAndCastSection(configStore, castBoundPort, pairedCastPeers, onUnpairCastPeer, onOpenCinema, onOpenQrLogin)
        val remoteAndMedia = buildRemoteAndMediaSections(
            configStore = configStore,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        )
        val hermesAndAbout = buildHermesAndAboutSections(
            context = context,
            configStore = configStore,
            updateState = updateState,
            onOpenHermes = onOpenHermes,
            onOpenQrLogin = onOpenQrLogin,
            onOpenUpdates = onOpenUpdates,
            onOpenDocsUrl = onOpenDocsUrl,
            onOpenCredits = { showCredits = true },
            onMessage = onMessage,
        )
        val displayDevice = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" }
        } else {
            cfg.deviceName
        }
        val storeSection = SettingsSection(
            id = "section_store_plugins",
            title = "Store & Plugins",
            subtitle = "Official plugins, Audio Extensions, GitHub plugins & AI Studio",
            iconKey = "apps",
            iconTint = SettingsTone.TEAL,
            order = 7,
            keywords = listOf("store", "plugins", "extensions", "marketplace", "github", "studio", "ai"),
            groups = listOf(
                SettingsCardGroup(
                    id = "store_plugins_group",
                    title = "Marketplace & Configuration",
                    entries = listOf(
                        SettingsEntry.Action(
                            id = "open_store_plugins",
                            title = "Open Store & Plugins",
                            summary = "Configure Media Hub, Jellyfin/Emby, Seerr & Home Assistant built-ins or install third-party plugins",
                            iconKey = "apps",
                            iconTint = SettingsTone.TEAL,
                            onClick = onOpenStore,
                        ),
                    ),
                ),
            ),
        )
        val wallpaperStyleSection = SettingsSection(
            id = "wallpaper_and_style",
            title = "Wallpaper & style",
            subtitle = "Material You palettes, wallpapers, icons, clock & backdrop",
            iconKey = "palette",
            iconTint = SettingsTone.PURPLE,
            order = 0,
            keywords = listOf("wallpaper", "style", "material you", "monet", "color", "theme", "icons", "clock", "blur", "dim"),
            groups = listOf(
                SettingsCardGroup(
                    id = "wallpaper_style_open_group",
                    title = "Personalization",
                    entries = listOf(
                        SettingsEntry.Action(
                            id = "open_wallpaper_and_style",
                            title = "Open Wallpaper & style",
                            summary = "Live Home Screen preview, curated collections, Monet colors & contrast",
                            iconKey = "palette",
                            iconTint = SettingsTone.PURPLE,
                            onClick = onOpenWallpaperAndStyle,
                        ),
                        SettingsEntry.Toggle(
                            id = "ws_dynamic_color_quick",
                            title = "Material You Dynamic Color",
                            summary = "Tint surfaces and accents across Phone & TV",
                            iconKey = "palette",
                            iconTint = SettingsTone.PRIMARY,
                            checked = cfg.dynamicColorEnabled,
                            onCheckedChange = { v -> configStore.update { it.copy(dynamicColorEnabled = v) } },
                        ),
                    ),
                ),
            ),
        )
        val sections = if (isTv) {
            (listOf(wallpaperStyleSection) + osAndLauncher + cinemaSection + subtitlesSection + videoSection + serversSection + storeSection + remoteAndMedia + hermesAndAbout)
                .sortedBy { it.order }
        } else {
            val hasUpdate = updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready
            val phoneHome = buildPhoneHomeSection(context, onMessage, onOpenWallpaperAndStyle)
            val osSec = osAndLauncher.first()
            val launcherSec = osAndLauncher.getOrNull(1)
            val remoteSec = remoteAndMedia.first()
            val mediaHubSec = remoteAndMedia.last()
            val hermesSec = hermesAndAbout.first()
            val aboutSec = hermesAndAbout.last()
            val systemUpdates = SettingsSection(
                id = SettingsSchema.SECTION_ANDROID_OS,
                title = "System & Updates",
                subtitle = if (hasUpdate) "Update v${updateState.release?.version.orEmpty()} ready to install" else "OTA v${BuildConfig.VERSION_NAME}, Android OS & Backup",
                iconKey = "update",
                iconTint = if (hasUpdate) SettingsTone.PRIMARY else SettingsTone.INFO,
                badge = if (hasUpdate) SettingsBadge("Update", SettingsTone.PRIMARY) else SettingsBadge("v${BuildConfig.VERSION_NAME}", SettingsTone.SUCCESS),
                order = 1,
                groups = listOf(
                    SettingsCardGroup(
                        id = "phone_ota_top",
                        title = "In-App OTA Updater",
                        entries = listOf(
                            SettingsEntry.Action(
                                id = "open_native_ota",
                                title = "System Update (OTA)",
                                summary = if (hasUpdate) "v${updateState.release?.version.orEmpty()} available — download & install directly" else "Check directly for signed releases (no MQTT required)",
                                iconKey = "update",
                                iconTint = SettingsTone.PRIMARY,
                                badge = if (hasUpdate) SettingsBadge("New", SettingsTone.PRIMARY) else SettingsBadge("OTA", SettingsTone.INFO),
                                onClick = onOpenUpdates,
                            ),
                        ),
                    ),
                ) + osSec.groups + (launcherSec?.groups.orEmpty()),
            )
            val smartHome = SettingsSection(
                id = "phone_smarthome",
                title = "Smart Home & Devices",
                subtitle = if (cfg.haConfigured) "Home Assistant connected · Servers & Cast" else "Pair Home Assistant, Servers & Cast",
                iconKey = "devices",
                iconTint = SettingsTone.TEAL,
                order = 2,
                groups = serversSection.groups + listOf(
                    SettingsCardGroup(
                        id = "phone_tv_bridge",
                        title = "TV Bridge & Continuity",
                        entries = remoteSec.groups.firstOrNull()?.entries.orEmpty(),
                    ),
                ),
            )
            val mediaAndApps = SettingsSection(
                id = SettingsSchema.SECTION_MEDIA_HUB,
                title = "Media, Store & Apps",
                subtitle = "Music Hub, Store & Plugins, Cinema & Video",
                iconKey = "music",
                iconTint = SettingsTone.PURPLE,
                order = 4,
                groups = mediaHubSec.groups + storeSection.groups + listOf(
                    SettingsCardGroup(
                        id = "phone_advanced_tv_media",
                        title = "Advanced",
                        entries = listOf(
                            SettingsEntry.SubPage(
                                id = "sub_advanced_cinema_tv",
                                title = "Advanced · Cinema, Video & TV",
                                summary = "Cinema V3 player, subtitles, video bridge & Ambilight",
                                iconKey = "tune",
                                iconTint = SettingsTone.AMBER,
                                groups = cinemaSection.groups + subtitlesSection.groups + videoSection.groups + remoteSec.groups.drop(1),
                            ),
                        ),
                    ),
                ),
            )
            listOf(wallpaperStyleSection, phoneHome, systemUpdates, smartHome, hermesSec.copy(order = 3), mediaAndApps, aboutSec.copy(order = 5))
        }
        SettingsSchema(
            sections = sections,
            accountHeader = SettingsAccountHeader(
                displayName = displayDevice,
                subtitle = if (cfg.hermesConfigured) "Connected to Hermes Hub" else "Offline / Local Mode",
                deviceLabel = "v${BuildConfig.VERSION_NAME}",
                initials = displayDevice.take(2).uppercase().ifBlank { "SH" },
                badge = SettingsBadge(if (isTv) "TV" else "Phone", SettingsTone.INFO),
                onClick = onOpenQrLogin,
            ),
        )
    }

    val deepLinkedSection = activeDeepLinkId?.let { id -> schema.sections.firstOrNull { it.id == id } }
    if (deepLinkedSection != null) {
        DeepLinkedSettingsSectionHost(
            section = deepLinkedSection,
            isTv = isTv,
            useDynamicColor = cfg.dynamicColorEnabled,
            onOpenAllSettings = { activeDeepLinkId = null },
            onExit = onExit,
            modifier = modifier,
        )
    } else {
        AdaptiveFaserfSettingsHost(
            schema = schema,
            title = "Settings",
            isTv = isTv,
            isDark = isTv || isSystemInDarkTheme(),
            followSystemTheme = !isTv,
            onExit = onExit,
            modifier = modifier,
        )
    }

    if (showCredits) {
        OpenSourceCreditsDialog(onDismiss = { showCredits = false })
    }
    if (editingMpvConf) {
        var draft by remember(cinemaSettings.mpvCustomConfig) { mutableStateOf(cinemaSettings.mpvCustomConfig) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editingMpvConf = false },
            title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_mpv_conf)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val sanitized = de.faserf.cinema.player.CinemaTrackAndSyncHelper.sanitizeMpvConf(draft)
                    onUpdateCinemaSettings { it.copy(mpvCustomConfig = sanitized) }
                    editingMpvConf = false
                }) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editingMpvConf = false }) {
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(android.R.string.cancel))
                }
            },
        )
    }
    editingRecFilter?.let { field ->
        val rec = cfg.recommendation
        val initial = when (field) {
            RecFilterField.EXCLUDED_TAGS -> rec.recExcludedTags
            RecFilterField.EXCLUDED_GENRES -> rec.recExcludedGenres
            RecFilterField.EXCLUDED_LANGUAGES -> rec.recExcludedLanguages
        }
        RecommendationFilterEditDialog(
            field = field,
            initialValue = initial,
            onSave = { value ->
                configStore.update { cur ->
                    val nextRec = when (field) {
                        RecFilterField.EXCLUDED_TAGS -> cur.recommendation.copy(recExcludedTags = value)
                        RecFilterField.EXCLUDED_GENRES -> cur.recommendation.copy(recExcludedGenres = value)
                        RecFilterField.EXCLUDED_LANGUAGES -> cur.recommendation.copy(recExcludedLanguages = value)
                    }
                    cur.copy(recommendation = nextRec)
                }
            },
            onDismiss = { editingRecFilter = null },
        )
    }
    editingVideoFilter?.let { field ->
        val curVideo = de.faserf.videoengine.VideoSettingsConfig.fromJson(cfg.videoSettingsJson)
        val initial = when (field) {
            VideoFilterField.KEYWORDS -> curVideo.keywordFilters.joinToString(", ")
            VideoFilterField.CHANNELS -> curVideo.channelFilters.joinToString(", ")
            VideoFilterField.AUDIO_LANGUAGE -> curVideo.preferredAudioLanguage
        }
        VideoFilterEditDialog(
            field = field,
            initialValue = initial,
            onSave = { raw ->
                val listVal = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                configStore.update { cur ->
                    val parsed = de.faserf.videoengine.VideoSettingsConfig.fromJson(cur.videoSettingsJson)
                    val next = when (field) {
                        VideoFilterField.KEYWORDS -> parsed.copy(keywordFilters = listVal)
                        VideoFilterField.CHANNELS -> parsed.copy(channelFilters = listVal)
                        VideoFilterField.AUDIO_LANGUAGE -> parsed.copy(preferredAudioLanguage = raw.trim())
                    }
                    cur.copy(videoSettingsJson = next.toJson())
                }
            },
            onDismiss = { editingVideoFilter = null },
        )
    }
}
