// SPDX-License-Identifier: MIT
package app.flick.tv.style

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.phone.LocalMaterialYouIsDark
import app.flick.tv.phone.PhoneClockStyle
import app.flick.tv.phone.PhoneHaptics
import app.flick.tv.phone.PhoneIconShape
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneMonetTheme
import app.flick.tv.wallpaper.BuiltInWallpapers
import app.flick.tv.wallpaper.WallpaperPhoto
import app.flick.tv.wallpaper.WallpaperSettings
import de.faserf.common.EcosystemConfigStore
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.SystemWallpaperTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Android 17 QPR3 / 18 Beta Wallpaper & Style hub with side-by-side Lock/Home previews,
 * centered Wallpapers pill, and segmented 48dp preview-badge category stack.
 */
@Composable
fun WallpaperAndStyleScreen(
    isTv: Boolean,
    configStore: EcosystemConfigStore,
    wallpaperSettings: WallpaperSettings,
    currentWallpaperUri: String?,
    onSaveWallpaperSettings: (WallpaperSettings, WallpaperSettings) -> Unit,
    onNextWallpaper: () -> Unit,
    onChoosePhotos: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenHomeSettings: () -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val ecoCfg by configStore.state.collectAsState()
    val styleStore = remember(context) { MaterialYouPrefsStore.get(context) }
    val styleCfg by styleStore.state.collectAsState()
    val phonePrefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val phoneCfg by phonePrefsStore.state.collectAsState()
    var showPickerSheet by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(WallpaperStyleTab.HOME) }
    var expandedId by remember { mutableStateOf<String?>("colors") }
    var backProgress by remember { mutableFloatStateOf(0f) }

    val activePreviewModel = currentWallpaperUri
        ?: wallpaperSettings.photos.firstOrNull()?.uri
        ?: BuiltInWallpapers.items.firstOrNull()?.drawable

    LaunchedEffect(activePreviewModel) {
        if (activePreviewModel != null) {
            val seeds = WallpaperPaletteExtractor.extractSeeds(context, activePreviewModel)
            if (seeds.isNotEmpty()) styleStore.setExtractedSeeds(seeds)
        }
    }

    PredictiveBackHandler(enabled = !showPickerSheet) { flow ->
        try {
            var crossed = false
            flow.collect { ev ->
                backProgress = ev.progress
                if (!crossed && ev.progress > 0.35f) {
                    crossed = true
                    PhoneHaptics.tick(view)
                }
            }
            backProgress = 0f
            onBack()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    PhoneMonetTheme(useDynamicColor = ecoCfg.dynamicColorEnabled) {
        val scheme = MaterialTheme.colorScheme
        val isDark = LocalMaterialYouIsDark.current
        val activePack = WallpaperThemePacks.all.firstOrNull { pack ->
            styleCfg.colorSource == pack.colorSource &&
                styleCfg.paletteStyle == pack.paletteStyle &&
                (pack.colorSource == MaterialYouColorSource.SYSTEM_DYNAMIC || styleCfg.selectedSeedArgb == pack.seedArgb)
        } ?: WallpaperThemePacks.all.first()
        val activeSeed = when (styleCfg.colorSource) {
            MaterialYouColorSource.WALLPAPER_EXTRACT ->
                styleCfg.extractedSeeds.getOrNull(styleCfg.selectedWallpaperSwatchIndex)
                    ?: MaterialYouTonalEngine.DEFAULT_SEED_ARGB
            else -> styleCfg.selectedSeedArgb
        }

        val categoryIds = remember(isTv) {
            if (isTv) listOf("theme_pack", "colors", "contrast", "backdrop")
            else listOf("theme_pack", "colors", "contrast", "icons", "layout", "backdrop")
        }
        val toggleSection: (String) -> Unit = { id ->
            PhoneHaptics.tick(view)
            expandedId = if (expandedId == id) null else id
        }

        val controlsColumn: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val lastIdx = categoryIds.lastIndex
                StylePreviewCategoryRow(
                    title = "Theme pack",
                    subtitle = activePack.label,
                    expanded = expandedId == "theme_pack",
                    isFirst = true,
                    isLast = false,
                    onClick = { toggleSection("theme_pack") },
                    badge = { ThemePackBadge48(activePack) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WallpaperThemePacks.all.forEach { pack ->
                            FilterChip(
                                selected = pack.id == activePack.id,
                                onClick = {
                                    configStore.update { it.copy(dynamicColorEnabled = true) }
                                    styleStore.setColorSource(pack.colorSource)
                                    styleStore.setPaletteStyle(pack.paletteStyle)
                                    styleStore.setThemeMode(pack.themeMode)
                                    styleStore.setContrast(pack.contrast)
                                    if (pack.colorSource != MaterialYouColorSource.SYSTEM_DYNAMIC) {
                                        styleStore.selectBasicSeed(pack.seedArgb)
                                    }
                                },
                                label = { Text(pack.label) },
                            )
                        }
                    }
                }

                StylePreviewCategoryRow(
                    title = "Colors",
                    subtitle = "${styleCfg.colorSource.label} · ${styleCfg.paletteStyle.label}",
                    expanded = expandedId == "colors",
                    isFirst = false,
                    isLast = false,
                    onClick = { toggleSection("colors") },
                    badge = { ColorsBadge48(activeSeed, styleCfg.paletteStyle, styleCfg.contrast, isDark) },
                ) {
                    StyleColorsExpandedContent(
                        dynamicColorEnabled = ecoCfg.dynamicColorEnabled,
                        styleCfg = styleCfg,
                        isDark = isDark,
                        configStore = configStore,
                        styleStore = styleStore,
                    )
                }

                StylePreviewCategoryRow(
                    title = "Color contrast",
                    subtitle = styleCfg.contrast.label,
                    expanded = expandedId == "contrast",
                    isFirst = false,
                    isLast = false,
                    onClick = { toggleSection("contrast") },
                    badge = { ContrastBadge48() },
                ) {
                    StylePillRow(MaterialYouContrast.entries, styleCfg.contrast, { it.label }) { styleStore.setContrast(it) }
                }

                if (!isTv) {
                    StylePreviewCategoryRow(
                        title = "Icons",
                        subtitle = "${if (phoneCfg.themedIcons) "Themed" else "Standard"}, ${phoneCfg.iconShape.label}",
                        expanded = expandedId == "icons",
                        isFirst = false,
                        isLast = false,
                        onClick = { toggleSection("icons") },
                        badge = { IconsBadge48(phoneCfg.iconShape, phoneCfg.themedIcons) },
                    ) {
                        StyleToggleRow("Themed icons (Home)", "Tint Home screen icons using your Material You palette", phoneCfg.themedIcons) { v ->
                            phonePrefsStore.update { it.copy(themedIcons = v) }
                            configStore.update { it.copy(phoneThemedIcons = v) }
                        }
                        StyleToggleRow("Themed icons (App Drawer)", "Keep full-color icons in Drawer when OFF (Pixel default)", phoneCfg.themedDrawerIcons) { v ->
                            phonePrefsStore.update { it.copy(themedDrawerIcons = v) }
                        }
                        StyleToggleRow("AI dock suggestion ring", "Highlight predicted dock apps with a soft tonal ring", phoneCfg.dockSuggestionRingEnabled) { v ->
                            phonePrefsStore.update { it.copy(dockSuggestionRingEnabled = v) }
                        }
                        Text(stringResource(R.string.style_icon_shape), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(PhoneIconShape.entries, phoneCfg.iconShape, { it.label }) { sh -> phonePrefsStore.update { it.copy(iconShape = sh) } }
                        StyleSliderRow("Icon Scale", "${(phoneCfg.iconScale * 100).toInt()}%", phoneCfg.iconScale, 0.80f..1.20f) { v ->
                            phonePrefsStore.update { it.copy(iconScale = v) }
                        }
                        StyleToggleRow("Home App Labels", checked = phoneCfg.showHomeLabels) { v -> phonePrefsStore.update { it.copy(showHomeLabels = v) } }
                        StyleToggleRow("Notification Dots", checked = phoneCfg.showNotificationDots) { v -> phonePrefsStore.update { it.copy(showNotificationDots = v) } }
                    }

                    StylePreviewCategoryRow(
                        title = "Layout",
                        subtitle = "${phoneCfg.gridColumns}×${phoneCfg.gridRows} · ${phoneCfg.clockStyle.label}",
                        expanded = expandedId == "layout",
                        isFirst = false,
                        isLast = false,
                        onClick = { toggleSection("layout") },
                        badge = { LayoutBadge48() },
                    ) {
                        Text(stringResource(R.string.style_clock_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(PhoneClockStyle.entries, phoneCfg.clockStyle, { it.label }) { st -> phonePrefsStore.update { it.copy(clockStyle = st) } }
                        Text(stringResource(R.string.style_app_grid), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(listOf(4 to 4, 4 to 5, 5 to 5, 5 to 6, 6 to 7), phoneCfg.gridColumns to phoneCfg.gridRows, { "${it.first}×${it.second}" }) { (c, r) ->
                            phonePrefsStore.update { it.copy(autoDpiGrid = false, gridColumns = c, gridRows = r) }
                        }
                        LawnchairStyleSection(phoneCfg = phoneCfg, phonePrefsStore = phonePrefsStore)
                    }
                }

                StylePreviewCategoryRow(
                    title = "Backdrop & Slideshow",
                    subtitle = "Dim ${(wallpaperSettings.dimAmount * 100).toInt()}% · Blur ${(wallpaperSettings.blurAmount * 100).toInt()}%",
                    expanded = expandedId == "backdrop",
                    isFirst = false,
                    isLast = categoryIds.indexOf("backdrop") == lastIdx,
                    onClick = { toggleSection("backdrop") },
                    badge = { BackdropBadge48() },
                ) {
                    StyleSliderRow("Dimming", "${(wallpaperSettings.dimAmount * 100).toInt()}%", wallpaperSettings.dimAmount, 0f..0.70f) { v ->
                        onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(dimAmount = v))
                    }
                    StyleSliderRow("Blur", "${(wallpaperSettings.blurAmount * 100).toInt()}%", wallpaperSettings.blurAmount, 0f..1.0f) { v ->
                        onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(blurAmount = v))
                    }
                    StyleToggleRow("Shuffle Slideshow", checked = wallpaperSettings.shuffle) { v ->
                        onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(shuffle = v))
                    }
                }

                Spacer(Modifier.height(14.dp))
                FilledTonalButton(
                    onClick = onOpenHomeSettings,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.style_more_home_settings))
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        Column(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - backProgress * 0.06f
                    scaleX = s
                    scaleY = s
                    alpha = 1f - backProgress * 0.14f
                }
                .background(scheme.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onBackground)
                }
                Text("Wallpaper & style", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = scheme.onBackground)
            }

            if (isTv) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(0.46f).fillMaxHeight(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TvWallpaperStylePreview(activePreviewModel, wallpaperSettings.dimAmount, wallpaperSettings.blurAmount, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(onClick = { showPickerSheet = true }, shape = RoundedCornerShape(999.dp)) {
                                Icon(Icons.Rounded.Wallpaper, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Wallpapers")
                            }
                            FilledTonalIconButton(onClick = onNextWallpaper) { Icon(Icons.Rounded.SkipNext, "Next wallpaper") }
                        }
                    }
                    Column(modifier = Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                        controlsColumn()
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Lock screen",
                                fontSize = 13.5.sp,
                                fontWeight = if (activeTab == WallpaperStyleTab.LOCK) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (activeTab == WallpaperStyleTab.LOCK) scheme.onBackground else scheme.onSurfaceVariant,
                            )
                            PhoneLockScreenStylePreview(
                                wallpaperModel = activePreviewModel,
                                dimAmount = wallpaperSettings.dimAmount,
                                blurAmount = wallpaperSettings.blurAmount,
                                phoneCfg = phoneCfg,
                                selected = activeTab == WallpaperStyleTab.LOCK,
                                onClick = {
                                    PhoneHaptics.tick(view)
                                    activeTab = WallpaperStyleTab.LOCK
                                    expandedId = "backdrop"
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Home screen",
                                fontSize = 13.5.sp,
                                fontWeight = if (activeTab == WallpaperStyleTab.HOME) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (activeTab == WallpaperStyleTab.HOME) scheme.onBackground else scheme.onSurfaceVariant,
                            )
                            PhoneWallpaperStylePreview(
                                wallpaperModel = activePreviewModel,
                                dimAmount = wallpaperSettings.dimAmount,
                                blurAmount = wallpaperSettings.blurAmount,
                                phoneCfg = phoneCfg,
                                selected = activeTab == WallpaperStyleTab.HOME,
                                onClick = {
                                    PhoneHaptics.tick(view)
                                    activeTab = WallpaperStyleTab.HOME
                                    expandedId = "colors"
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(onClick = { showPickerSheet = true }, shape = RoundedCornerShape(999.dp)) {
                            Icon(Icons.Rounded.Wallpaper, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Wallpapers")
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalIconButton(onClick = onNextWallpaper) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next wallpaper")
                        }
                    }

                    controlsColumn()
                }
            }
        }

        if (showPickerSheet) {
            WallpaperPickerSheet(
                isTv = isTv,
                selectedUri = wallpaperSettings.photos.singleOrNull()?.uri ?: currentWallpaperUri,
                onSelectBuiltIn = { builtIn, target ->
                    onSaveWallpaperSettings(
                        wallpaperSettings,
                        wallpaperSettings.copy(photos = listOf(WallpaperPhoto(builtIn.uri)), folderUri = null),
                    )
                    if (target != SystemWallpaperTarget.LAUNCHER_ONLY) {
                        scope.launch {
                            val res = WallpaperSystemApplier.applySystemWallpaper(context, builtIn.uri, target)
                            onMessage(res.fold({ "Applied to ${target.label}" }, { "System wallpaper failed: ${it.message}" }))
                        }
                    } else onMessage("Wallpaper set: ${builtIn.title}")
                },
                onUseAllSlideshow = {
                    onSaveWallpaperSettings(
                        wallpaperSettings,
                        wallpaperSettings.copy(photos = BuiltInWallpapers.items.map { WallpaperPhoto(it.uri) }, folderUri = null),
                    )
                    onMessage("Slideshow enabled (${BuiltInWallpapers.items.size} wallpapers)")
                },
                onChoosePhotos = onChoosePhotos,
                onChooseFolder = onChooseFolder,
                onOpenLiveWallpapers = {
                    if (!WallpaperSystemApplier.openSystemLiveWallpaperChooser(context)) {
                        onMessage("Live wallpaper picker not available on this device")
                    }
                },
                onAddOnlineUrl = { url ->
                    onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(photos = wallpaperSettings.photos + WallpaperPhoto(url)))
                    onMessage("Online wallpaper added")
                },
                onDismiss = { showPickerSheet = false },
            )
        }
    }
}
