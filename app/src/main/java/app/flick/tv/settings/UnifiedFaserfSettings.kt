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
import kotlinx.coroutines.launch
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
    initialEntryId: String? = null,
    soundscapeEngine: de.faserf.settingsui.sound.LauncherSoundscapeEngine? = null,
    onOpenWallpaperAndStyle: () -> Unit = {},
    onOpenPwaManager: () -> Unit = {},
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    val activeSoundscape = remember(context, soundscapeEngine) {
        soundscapeEngine ?: app.flick.tv.ui.components.LauncherSoundscapeHost.engine(context)
    }
    androidx.compose.runtime.LaunchedEffect(cfg.launcherSoundscapesEnabled, cfg.launcherSoundscapeProfile, cfg.launcherSoundscapeVolumePct, activeSoundscape) {
        activeSoundscape.updateConfig(app.flick.tv.ui.components.LauncherSoundscapeHost.toSoundConfig(cfg))
    }
    val tuning by tuningStore.state.collectAsState()
    val phonePrefsStore = remember(context) { app.flick.tv.phone.PhoneLauncherPrefsStore.get(context) }
    val phoneCfg by phonePrefsStore.state.collectAsState()
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    var showCredits by remember { mutableStateOf(false) }; var showPresetPicker by remember { mutableStateOf(false) }
    var editingMpvConf by remember { mutableStateOf(false) }; var editingVirtualAndroid by remember { mutableStateOf(false) }
    var editingLibraryBadges by remember { mutableStateOf(false) }
    var editingRecFilter by remember { mutableStateOf<RecFilterField?>(null) }
    var editingVideoFilter by remember { mutableStateOf<VideoFilterField?>(null) }
    var editingNewsletterEmail by remember { mutableStateOf(false) }
    var newsletterPrefs by remember { mutableStateOf(de.faserf.common.NewsletterPreferencesHelper.defaultPreferences()) }
    var newsletterStatus by remember { mutableStateOf("Ready") }
    val videoSettingsScope = rememberCoroutineScope()
    var activeDeepLinkId by remember(initialSectionId) { mutableStateOf(initialSectionId) }
    androidx.compose.runtime.LaunchedEffect(cfg.jellyfinUrl, cfg.jellyfinApiKey) {
        if (cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()) {
            de.faserf.common.NewsletterPreferencesHelper.getPreferences(cfg)
                .onSuccess { newsletterPrefs = it; newsletterStatus = "Synced with StreamHub" }
        }
    }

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

    var osStatusTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) osStatusTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val liveOsStatus = remember(context, osStatusTick) { PixelOsLiveStatusProvider.read(context) }
    val eco = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem }
    val remoteProvider = remember(context, configStore, tuningStore, isTv) {
        AndroidRemoteSettingsProvider(context, configStore, tuningStore, isTv = isTv)
    }
    val haRemoteWsClient = remember(remoteProvider) {
        de.faserf.hamqtt.HaRemoteSettingsWsClient(
            localSchemaProvider = { remoteProvider.buildSchema() },
            localMutator = { req -> remoteProvider.applyMutation(req) },
        )
    }
    val remoteSession = remember(cfg.deviceId, cfg.deviceName, isTv, haRemoteWsClient, videoSettingsScope) {
        val localId = cfg.deviceId.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "android" } }
        val localName = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { "Android Phone" }
        } else {
            cfg.deviceName.ifBlank { "Android Device" }
        }
        val hybrid = de.faserf.remotesettings.HybridRemoteSettingsTransport(haTransport = haRemoteWsClient)
        de.faserf.remotesettings.RemoteSettingsSessionManager(
            localDeviceId = localId,
            localDeviceName = localName,
            localPlatform = if (isTv) de.faserf.remotesettings.RemoteDevicePlatform.ANDROID_TV else de.faserf.remotesettings.RemoteDevicePlatform.ANDROID_PHONE,
            transport = hybrid,
            scope = videoSettingsScope,
            onToast = onMessage,
        )
    }
    val remoteState by remoteSession.state.collectAsState()
    androidx.compose.runtime.DisposableEffect(remoteSession, haRemoteWsClient, cfg.haUrl, cfg.haToken, cfg.deviceId) {
        val secret = cfg.mqttPassword.ifBlank { cfg.haToken }
        if (cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank() && cfg.deviceId.isNotBlank()) {
            haRemoteWsClient.connect(cfg.haUrl, cfg.haToken, cfg.deviceId, secret)
        }
        remoteSession.start()
        onDispose {
            remoteSession.stop()
            haRemoteWsClient.disconnect()
        }
    }
    val deviceSwitcher = remember(remoteState.devices, remoteState.selectedDeviceId, remoteState.syncStatusLabel, remoteSession) {
        de.faserf.settingsui.SettingsDeviceSwitcher(
            devices = remoteState.devices.map { d ->
                de.faserf.settingsui.SettingsDeviceTarget(
                    id = d.deviceId,
                    name = d.name,
                    platform = d.platform.wireId,
                    online = d.online,
                    isLocal = d.isLocal,
                    lastSeenLabel = d.lastSeenIso,
                )
            },
            selectedDeviceId = remoteState.selectedDeviceId,
            onSelectDevice = { id -> remoteSession.selectDevice(id) },
            statusLabel = remoteState.syncStatusLabel.takeIf { it.isNotBlank() },
        )
    }
    val schema = remember(context, cfg, phoneCfg, tuning, ambilightStatusText, isTv, cinemaSettings, castBoundPort, pairedCastPeers, updateState, liveOsStatus, newsletterPrefs, newsletterStatus, activeSoundscape, deviceSwitcher) {
        val osAndLauncher = buildOsAndLauncherSections(
            context = context, configStore = configStore, tuningStore = tuningStore,
            phoneCfg = phoneCfg,
            openIntent = openIntent, onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings, onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup, onTriggerRestore = onTriggerRestore,
            onEditRecFilterField = { editingRecFilter = it }, soundscapeEngine = activeSoundscape, onOpenPwaManager = onOpenPwaManager,
            liveStatus = liveOsStatus,
            onOpenPrivateDns = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.PrivateDns) },
            onOpenNotificationBlocker = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.NotificationBlocker) },
            onOpenTailscale = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.Tailscale) },
            onOpenDbf = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.DbfDepartures) },
            onOpenIssueReporter = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.IssueReporter) },
            onMessage = onMessage,
        )
        val cinemaSection = buildCinemaSection(
            cinemaSettings, onUpdateCinemaSettings, onOpenCinema, exportCinemaJson, importCinemaJson,
            onEditMpvConf = { editingMpvConf = true },
            libraryBadgeMappingSummary = de.faserf.common.JellyfinLibraryBadgeMapper.formatSummary(cfg.jellyfinLibraryBadgeMappings),
            onEditLibraryBadges = { editingLibraryBadges = true },
        )
        val subtitlesSection = buildCinemaSubtitlesSection(cinemaSettings, onUpdateCinemaSettings)
        val videoSection = buildVideoBackendSection(
            context = context,
            configStore = configStore,
            coroutineScope = videoSettingsScope,
            onOpenVideo = onOpenVideo,
            onEditVideoFilter = { editingVideoFilter = it },
            onMessage = onMessage,
        )
        val serversSection = buildServersAndCastSection(configStore, castBoundPort, pairedCastPeers, onUnpairCastPeer, onOpenCinema, onOpenQrLogin, { editingVirtualAndroid = true }, { onOpenDocsUrl("faserf-app://virtual-android") })
        val newsletterSubPage = buildNewsletterSettingsSubPage(
            configStore = configStore, prefs = newsletterPrefs, statusLabel = newsletterStatus,
            coroutineScope = videoSettingsScope,
            onPrefsChanged = { newsletterPrefs = it }, onStatusChanged = { newsletterStatus = it },
            onEditEmail = { editingNewsletterEmail = true }, onMessage = onMessage,
        )
        val newsletterGroup = SettingsCardGroup(id = "media_newsletter_group", title = "Media & Cinema · Newsletter", entries = listOf(newsletterSubPage))
        val remoteAndMediaRaw = buildRemoteAndMediaSections(
            configStore = configStore,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        )
        val remoteAndMedia = remoteAndMediaRaw.dropLast(1) + remoteAndMediaRaw.last().copy(groups = remoteAndMediaRaw.last().groups + newsletterGroup)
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
        val presetsSection = buildPresetsAndProfilesSection(
            context = context, configStore = configStore, tuningStore = tuningStore,
            isTv = isTv, coroutineScope = videoSettingsScope,
            onOpenPresetPicker = { showPresetPicker = true },
            onOpenSetupWizard = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.SetupWizard) },
            onMessage = onMessage,
        )
        val sections = if (isTv) {
            (listOf(wallpaperStyleSection.copy(order = 1), presetsSection) + osAndLauncher + cinemaSection + subtitlesSection + videoSection + serversSection + storeSection + remoteAndMedia + hermesAndAbout)
                .sortedBy { it.order }
        } else {
            val hasUpdate = updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready
            val osSec = osAndLauncher.first()
            val launcherSec = osAndLauncher.getOrNull(1)
            val phoneLauncher = buildPhoneHomeSection(
                context, onMessage, onOpenWallpaperAndStyle, configStore,
                onOpenScreensaverSettings, onOpenPwaManager, launcherSec?.groups.orEmpty(),
                phoneCfg = phoneCfg,
            )
            val remoteSec = remoteAndMedia.first()
            val mediaHubSec = remoteAndMedia.last()
            val hermesSec = hermesAndAbout.first()
            val aboutSec = hermesAndAbout.last()
            val movedToLauncherIds = setOf(
                "dynamic_media_wallpaper", "dynamic_media_ha_players", "screensaver_auto_dim",
                "screensaver_auto_dim_start", "screensaver_auto_dim_ramp", "screensaver_auto_dim_floor",
                "time_format_mode", "date_format_mode",
            )
            val phoneMediaGroups = mediaHubSec.groups.mapNotNull { group ->
                val filtered = group.entries.filterNot { it.id in movedToLauncherIds }
                if (filtered.isEmpty()) null else group.copy(entries = filtered)
            }
            val systemUpdates = SettingsSection(
                id = SettingsSchema.SECTION_ANDROID_OS,
                title = "System & Updates",
                subtitle = if (hasUpdate) "Update v${updateState.release?.version.orEmpty()} ready to install" else "OTA v${BuildConfig.VERSION_NAME}, Android OS & Diagnostics",
                iconKey = "update",
                iconTint = if (hasUpdate) SettingsTone.PRIMARY else SettingsTone.INFO,
                badge = if (hasUpdate) SettingsBadge("Update", SettingsTone.PRIMARY) else SettingsBadge("v${BuildConfig.VERSION_NAME}", SettingsTone.SUCCESS),
                order = 5,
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
                ) + osSec.groups,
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
                        id = "phone_integrations_group", title = "Integrations & Services",
                        entries = listOf(
                            SettingsEntry.Action(id = "sh_open_tailscale", title = "Tailscale VPN", summary = "Mesh VPN status, exit node & quick controls", iconKey = "shield", iconTint = SettingsTone.PRIMARY, keywords = listOf("tailscale", "vpn", "mesh"), onClick = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.Tailscale) }),
                            SettingsEntry.Action(id = "sh_open_dbf", title = "DBF Departures", summary = "Live train & transit departure board", iconKey = "devices", iconTint = SettingsTone.TEAL, keywords = listOf("dbf", "bahn", "train", "departures"), onClick = { eco?.openOverlay(app.flick.tv.EcosystemOverlay.DbfDepartures) }),
                            SettingsEntry.Action(id = "sh_open_pwa", title = "Web Apps (PWA)", summary = "Install any URL as a native launcher app", iconKey = "apps", iconTint = SettingsTone.TEAL, keywords = listOf("pwa", "web app", "url"), onClick = onOpenPwaManager),
                        ),
                    ),
                    SettingsCardGroup(id = "phone_tv_bridge", title = "TV Bridge & Continuity", entries = remoteSec.groups.firstOrNull()?.entries.orEmpty()),
                ),
            )
            val mediaAndApps = SettingsSection(
                id = SettingsSchema.SECTION_MEDIA_HUB,
                title = "Media, Store & Apps",
                subtitle = "Music Hub, Store & Plugins, Cinema & Video",
                iconKey = "music",
                iconTint = SettingsTone.PURPLE,
                order = 4,
                groups = phoneMediaGroups + storeSection.groups + listOf(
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
            listOf(phoneLauncher, wallpaperStyleSection.copy(order = 1), presetsSection, smartHome, hermesSec.copy(order = 3), mediaAndApps, systemUpdates, aboutSec.copy(order = 6))
        }
        val tvOrder = listOf(
            SettingsSchema.SECTION_LAUNCHER, "wallpaper_and_style", de.faserf.common.FeatureAvailabilityResolver.SECTION_PRESETS,
            SettingsSchema.SECTION_ANDROID_OS, SettingsSchema.SECTION_TV_REMOTE, SettingsSchema.SECTION_MEDIA_HUB,
            SettingsSchema.SECTION_HERMES_VIRTUAL_APPS, SettingsSchema.SECTION_UPDATES_ABOUT,
        )
        SettingsSchema(
            sections = sections,
            tvTopLevelOrder = tvOrder,
            deviceSwitcher = deviceSwitcher,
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

    val activeSchema = remember(schema, remoteState.isViewingRemote, remoteState.activeRemoteSchema, deviceSwitcher, remoteSession) {
        val remote = remoteState.activeRemoteSchema
        if (remoteState.isViewingRemote && remote != null) {
            de.faserf.settingsui.RemoteSettingsSchemaAdapter.toSettingsSchema(
                remote = remote,
                deviceSwitcher = deviceSwitcher,
                onMutate = { req -> remoteSession.requestMutation(req) },
            )
        } else {
            schema
        }
    }

    val deepLinkedSection = resolveDeepLinkedSettingsSection(activeDeepLinkId, activeSchema.sections, isTv)
    if (deepLinkedSection != null && initialEntryId.isNullOrBlank()) {
        DeepLinkedSettingsSectionHost(
            section = deepLinkedSection,
            isTv = isTv,
            useDynamicColor = cfg.dynamicColorEnabled,
            onOpenAllSettings = { activeDeepLinkId = null },
            onExit = onExit,
            modifier = modifier,
        )
    } else if (isTv) {
        de.faserf.settingsui.GoogleTvStreamerSettingsShell(
            schema = activeSchema, title = "Settings", soundscapeEngine = activeSoundscape,
            onDismissOverlay = onExit, modifier = modifier,
        )
    } else {
        AdaptiveFaserfSettingsHost(
            schema = activeSchema,
            title = "Settings",
            isTv = false,
            isDark = isSystemInDarkTheme(),
            followSystemTheme = true,
            initialSectionId = activeDeepLinkId,
            initialEntryId = initialEntryId,
            onExit = onExit,
            modifier = modifier,
        )
    }

    remoteState.pendingConfirmation?.let { pending ->
        de.faserf.settingsui.RemoteConfirmationDialog(
            pending = pending,
            onConfirm = { remoteSession.confirmPendingMutation() },
            onDismiss = { remoteSession.dismissPendingConfirmation() },
        )
    }

    if (editingNewsletterEmail) {
        NewsletterEmailOverrideDialog(
            initialEmail = newsletterPrefs.emailOverride.orEmpty(),
            onSave = { email ->
                val next = newsletterPrefs.copy(emailOverride = email)
                newsletterPrefs = next
                videoSettingsScope.launch {
                    de.faserf.common.NewsletterPreferencesHelper.updatePreferences(configStore.current, next)
                        .onSuccess { newsletterPrefs = it; newsletterStatus = "Synced with StreamHub"; onMessage("E-Mail gespeichert") }
                        .onFailure { err -> newsletterStatus = "Offline"; onMessage("Newsletter sync failed: ${err.message}") }
                }
            },
            onDismiss = { editingNewsletterEmail = false },
        )
    }

    if (showCredits) OpenSourceCreditsDialog(onDismiss = { showCredits = false })
    if (showPresetPicker) {
        PresetPickerConfirmDialog(
            currentPreset = de.faserf.common.LauncherPreset.fromId(cfg.activePreset),
            isTv = isTv,
            onApply = { preset, preserve ->
                applyLauncherPresetChoice(configStore, tuningStore, preset, isTv, preserve)
                showPresetPicker = false
                onMessage("Preset applied: ${preset.titleEn}")
            },
            onDismiss = { showPresetPicker = false },
        )
    }
    if (editingLibraryBadges) LibraryBadgeMappingDialog(
        currentSpec = cfg.jellyfinLibraryBadgeMappings, onDismiss = { editingLibraryBadges = false },
        onSave = { s -> configStore.update { it.copy(jellyfinLibraryBadgeMappings = s) }; videoSettingsScope.launch { eco?.unifiedContinueRepo?.refresh() }; editingLibraryBadges = false; onMessage("Library badge mapping saved") },
    )
    if (editingMpvConf) MpvConfEditDialog(
        initialConfig = cinemaSettings.mpvCustomConfig, onDismiss = { editingMpvConf = false },
        onSave = { s -> onUpdateCinemaSettings { it.copy(mpvCustomConfig = s) }; editingMpvConf = false },
    )
    editingRecFilter?.let { field ->
        val r = cfg.recommendation
        val init = when (field) { RecFilterField.EXCLUDED_TAGS -> r.recExcludedTags; RecFilterField.EXCLUDED_GENRES -> r.recExcludedGenres; RecFilterField.EXCLUDED_LANGUAGES -> r.recExcludedLanguages }
        RecommendationFilterEditDialog(field, init, { v ->
            configStore.update { c ->
                c.copy(recommendation = when (field) {
                    RecFilterField.EXCLUDED_TAGS -> c.recommendation.copy(recExcludedTags = v)
                    RecFilterField.EXCLUDED_GENRES -> c.recommendation.copy(recExcludedGenres = v)
                    RecFilterField.EXCLUDED_LANGUAGES -> c.recommendation.copy(recExcludedLanguages = v)
                })
            }
        }, { editingRecFilter = null })
    }
    editingVideoFilter?.let { field ->
        val cv = de.faserf.videoengine.VideoSettingsConfig.fromJson(cfg.videoSettingsJson)
        val init = when (field) { VideoFilterField.KEYWORDS -> cv.keywordFilters.joinToString(", "); VideoFilterField.CHANNELS -> cv.channelFilters.joinToString(", "); VideoFilterField.AUDIO_LANGUAGE -> cv.preferredAudioLanguage }
        VideoFilterEditDialog(field, init, { raw ->
            val lv = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            configStore.update { c ->
                val p = de.faserf.videoengine.VideoSettingsConfig.fromJson(c.videoSettingsJson)
                c.copy(videoSettingsJson = when (field) { VideoFilterField.KEYWORDS -> p.copy(keywordFilters = lv); VideoFilterField.CHANNELS -> p.copy(channelFilters = lv); VideoFilterField.AUDIO_LANGUAGE -> p.copy(preferredAudioLanguage = raw.trim()) }.toJson())
            }
        }, { editingVideoFilter = null })
    }
    if (editingVirtualAndroid) VirtualAndroidSettingsDialog(configStore = configStore, onDismiss = { editingVirtualAndroid = false }, onMessage = onMessage)
}
