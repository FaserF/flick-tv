// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.os.Build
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.SystemWallpaperTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Pixel-grade adaptive Wallpaper & Style hub shared by Phone (vertical scroll + sticky preview)
 * and Android TV (2-pane D-Pad layout with 16:9 live preview).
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

        val controlsColumn: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // 1. Wallpaper & Colors
                StyleSectionCard("Wallpaper & Colors") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { showPickerSheet = true },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Wallpaper, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_change_wallpaper))
                        }
                        FilledTonalButton(
                            onClick = onNextWallpaper,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.SkipNext, null, modifier = Modifier.size(18.dp))
                        }
                    }

                    StyleToggleRow(
                        title = "Material You Dynamic Color",
                        subtitle = "Tint launcher surfaces & accents from colors below",
                        checked = ecoCfg.dynamicColorEnabled,
                        onCheckedChange = { enabled -> configStore.update { it.copy(dynamicColorEnabled = enabled) } },
                    )

                    if (ecoCfg.dynamicColorEnabled) {
                        StylePillRow(
                            items = buildList {
                                add(MaterialYouColorSource.WALLPAPER_EXTRACT)
                                add(MaterialYouColorSource.BASIC_COLOR)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(MaterialYouColorSource.SYSTEM_DYNAMIC)
                            },
                            selected = styleCfg.colorSource,
                            labelOf = { it.label },
                            onSelect = { styleStore.setColorSource(it) },
                        )

                        when (styleCfg.colorSource) {
                            MaterialYouColorSource.WALLPAPER_EXTRACT -> {
                                val swatches = styleCfg.extractedSeeds.ifEmpty {
                                    listOf(MaterialYouTonalEngine.DEFAULT_SEED_ARGB)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    swatches.forEachIndexed { idx, seed ->
                                        MonetColorSwatchCircle(
                                            seedArgb = seed,
                                            style = styleCfg.paletteStyle,
                                            contrast = styleCfg.contrast,
                                            darkTheme = isDark,
                                            selected = styleCfg.selectedWallpaperSwatchIndex == idx,
                                            contentDescription = "Wallpaper color ${idx + 1}",
                                            onClick = { styleStore.selectWallpaperSwatch(idx) },
                                        )
                                    }
                                }
                            }
                            MaterialYouColorSource.BASIC_COLOR -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    MaterialYouTonalEngine.CURATED_BASIC_SEEDS.forEach { basic ->
                                        MonetColorSwatchCircle(
                                            seedArgb = basic.argb,
                                            style = styleCfg.paletteStyle,
                                            contrast = styleCfg.contrast,
                                            darkTheme = isDark,
                                            selected = styleCfg.selectedSeedArgb == basic.argb,
                                            contentDescription = basic.name,
                                            onClick = { styleStore.selectBasicSeed(basic.argb) },
                                        )
                                    }
                                }
                            }
                            MaterialYouColorSource.SYSTEM_DYNAMIC -> {
                                Text(
                                    "Following Android system Monet palette automatically.",
                                    color = scheme.onSurfaceVariant,
                                    fontSize = 12.5.sp,
                                )
                            }
                        }

                        if (styleCfg.colorSource != MaterialYouColorSource.SYSTEM_DYNAMIC) {
                            Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_palette_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                            StylePillRow(
                                items = MaterialYouPaletteStyle.entries,
                                selected = styleCfg.paletteStyle,
                                labelOf = { it.label },
                                onSelect = { styleStore.setPaletteStyle(it) },
                            )
                            Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_contrast), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                            StylePillRow(
                                items = MaterialYouContrast.entries,
                                selected = styleCfg.contrast,
                                labelOf = { it.label },
                                onSelect = { styleStore.setContrast(it) },
                            )
                        }
                    }

                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_theme_mode), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                    StylePillRow(
                        items = MaterialYouThemeMode.entries,
                        selected = styleCfg.themeMode,
                        labelOf = { it.label },
                        onSelect = { styleStore.setThemeMode(it) },
                    )
                    Text("Theme packs", color = scheme.onSurfaceVariant, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WallpaperThemePacks.all.forEach { pack ->
                            val active = styleCfg.colorSource == pack.colorSource &&
                                styleCfg.paletteStyle == pack.paletteStyle &&
                                (pack.colorSource == MaterialYouColorSource.SYSTEM_DYNAMIC || styleCfg.selectedSeedArgb == pack.seedArgb)
                            androidx.compose.material3.FilterChip(
                                selected = active,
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

                // 2. Icons, Clock & Grid (Phone)
                if (!isTv) {
                    StyleSectionCard("Icons, Clock & Layout") {
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_clock_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(
                            items = PhoneClockStyle.entries,
                            selected = phoneCfg.clockStyle,
                            labelOf = { it.label },
                            onSelect = { st -> phonePrefsStore.update { it.copy(clockStyle = st) } },
                        )
                        StyleToggleRow(
                            title = "Themed icons (Home)",
                            subtitle = "Tint Home screen icons using your Material You palette",
                            checked = phoneCfg.themedIcons,
                            onCheckedChange = { v ->
                                phonePrefsStore.update { it.copy(themedIcons = v) }
                                configStore.update { it.copy(phoneThemedIcons = v) }
                            },
                        )
                        StyleToggleRow(
                            title = "Themed icons (App Drawer)",
                            subtitle = "Keep full-color icons in Drawer when OFF (Pixel default)",
                            checked = phoneCfg.themedDrawerIcons,
                            onCheckedChange = { v -> phonePrefsStore.update { it.copy(themedDrawerIcons = v) } },
                        )
                        StyleToggleRow(
                            title = "AI dock suggestion ring",
                            subtitle = "Highlight predicted dock apps with a soft tonal ring",
                            checked = phoneCfg.dockSuggestionRingEnabled,
                            onCheckedChange = { v -> phonePrefsStore.update { it.copy(dockSuggestionRingEnabled = v) } },
                        )
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_icon_shape), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(
                            items = PhoneIconShape.entries,
                            selected = phoneCfg.iconShape,
                            labelOf = { it.label },
                            onSelect = { sh -> phonePrefsStore.update { it.copy(iconShape = sh) } },
                        )
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_app_grid), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        StylePillRow(
                            items = listOf(4 to 4, 4 to 5, 5 to 5, 5 to 6, 6 to 7),
                            selected = phoneCfg.gridColumns to phoneCfg.gridRows,
                            labelOf = { "${it.first}×${it.second}" },
                            onSelect = { (c, r) ->
                                phonePrefsStore.update { it.copy(autoDpiGrid = false, gridColumns = c, gridRows = r) }
                            },
                        )
                        StyleSliderRow(
                            label = "Icon Scale",
                            valueText = "${(phoneCfg.iconScale * 100).toInt()}%",
                            value = phoneCfg.iconScale,
                            valueRange = 0.80f..1.20f,
                            onValueChange = { v -> phonePrefsStore.update { it.copy(iconScale = v) } },
                        )
                        StyleToggleRow(
                            title = "Home App Labels",
                            checked = phoneCfg.showHomeLabels,
                            onCheckedChange = { v -> phonePrefsStore.update { it.copy(showHomeLabels = v) } },
                        )
                        StyleToggleRow(
                            title = "Notification Dots",
                            checked = phoneCfg.showNotificationDots,
                            onCheckedChange = { v -> phonePrefsStore.update { it.copy(showNotificationDots = v) } },
                        )
                    }
                    LawnchairStyleSection(phoneCfg = phoneCfg, phonePrefsStore = phonePrefsStore)
                }

                // 3. Backdrop & Slideshow (Phone + TV)
                StyleSectionCard("Backdrop & Slideshow") {
                    StyleSliderRow(
                        label = "Dimming",
                        valueText = "${(wallpaperSettings.dimAmount * 100).toInt()}%",
                        value = wallpaperSettings.dimAmount,
                        valueRange = 0f..0.70f,
                        onValueChange = { v ->
                            onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(dimAmount = v))
                        },
                    )
                    StyleSliderRow(
                        label = "Blur",
                        valueText = "${(wallpaperSettings.blurAmount * 100).toInt()}%",
                        value = wallpaperSettings.blurAmount,
                        valueRange = 0f..1.0f,
                        onValueChange = { v ->
                            onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(blurAmount = v))
                        },
                    )
                    StyleToggleRow(
                        title = "Shuffle Slideshow",
                        checked = wallpaperSettings.shuffle,
                        onCheckedChange = { v ->
                            onSaveWallpaperSettings(wallpaperSettings, wallpaperSettings.copy(shuffle = v))
                        },
                    )
                }

                FilledTonalButton(
                    onClick = onOpenHomeSettings,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_more_home_settings))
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
                Text(
                    "Wallpaper & style",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onBackground,
                )
            }

            if (isTv) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Box(modifier = Modifier.weight(0.46f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        TvWallpaperStylePreview(
                            wallpaperModel = activePreviewModel,
                            dimAmount = wallpaperSettings.dimAmount,
                            blurAmount = wallpaperSettings.blurAmount,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    ) {
                        controlsColumn()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PhoneWallpaperStylePreview(
                            wallpaperModel = activePreviewModel,
                            dimAmount = wallpaperSettings.dimAmount,
                            blurAmount = wallpaperSettings.blurAmount,
                            phoneCfg = phoneCfg,
                            modifier = Modifier.width(178.dp),
                        )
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
                    } else {
                        onMessage("Wallpaper set: ${builtIn.title}")
                    }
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
                    onSaveWallpaperSettings(
                        wallpaperSettings,
                        wallpaperSettings.copy(photos = wallpaperSettings.photos + WallpaperPhoto(url)),
                    )
                    onMessage("Online wallpaper added")
                },
                onDismiss = { showPickerSheet = false },
            )
        }
    }
}
