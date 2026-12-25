// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.annotation.StringRes
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dynamic, zero-hardcode app categories for the App Drawer.
 * Classification relies strictly on:
 * 1. Cached AI override (when enabled & matching versionCode)
 * 2. Official Android `ApplicationInfo.category` (API 26+)
 * 3. Live `PackageManager` intent-filter capability queries
 * 4. Honest `OTHER` fallback (never dumps unknown apps into tools)
 */
enum class PhoneAppCategory(
    val label: String,
    @StringRes val labelRes: Int,
) {
    ALL("All", R.string.phone_cat_all),
    INTEGRATED("Integrated", R.string.phone_cat_integrated),
    COMMUNICATION("Social & Chat", R.string.phone_cat_communication),
    MEDIA("Media", R.string.phone_cat_media),
    PHOTO_VIDEO("Camera & Photos", R.string.phone_cat_photo_video),
    GAMES("Games", R.string.phone_cat_games),
    PRODUCTIVITY("Productivity", R.string.phone_cat_productivity),
    NAVIGATION("Maps & Travel", R.string.phone_cat_navigation),
    NEWS("News & Reading", R.string.phone_cat_news),
    BROWSERS_WEB("Web", R.string.phone_cat_browsers),
    SMART_HOME("Smart Home", R.string.phone_cat_smart_home),
    SYSTEM_TOOLS("System & Tools", R.string.phone_cat_system_tools),
    OTHER("Other", R.string.phone_cat_other),
}

/**
 * Snapshot of package capabilities discovered dynamically via `PackageManager`.
 * Contains zero hardcoded package names or brand strings.
 */
data class CapabilitySnapshot(
    val browsers: Set<String> = emptySet(),
    val communication: Set<String> = emptySet(),
    val media: Set<String> = emptySet(),
    val photoVideo: Set<String> = emptySet(),
    val productivity: Set<String> = emptySet(),
    val navigation: Set<String> = emptySet(),
    val smartHome: Set<String> = emptySet(),
    val systemTools: Set<String> = emptySet(),
) {
    fun isEmpty(): Boolean =
        browsers.isEmpty() && communication.isEmpty() && media.isEmpty() &&
            photoVideo.isEmpty() && productivity.isEmpty() && navigation.isEmpty() &&
            smartHome.isEmpty() && systemTools.isEmpty()
}

object PhoneAppCategorizer {
    private const val CATEGORY_APP_FILES_COMPAT = "android.intent.category.APP_FILES"
    private const val ACTION_CONTROLS_PROVIDER = "android.service.controls.ControlsProviderService"
    private const val ACTION_ACCESSIBILITY_SERVICE = "android.accessibilityservice.AccessibilityService"

    private val _capabilities = MutableStateFlow(CapabilitySnapshot())
    val capabilities: StateFlow<CapabilitySnapshot> = _capabilities.asStateFlow()

    /**
     * Queries `PackageManager` intent filters and service declarations on the caller's thread.
     * Intended to run on `Dispatchers.IO` during catalogue refreshes or drawer cold starts.
     */
    fun refreshCapabilities(context: Context): CapabilitySnapshot {
        val pm = context.packageManager
        val snapshot = CapabilitySnapshot(
            browsers = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
                Intent(Intent.ACTION_VIEW, Uri.parse("http://example.invalid")).addCategory(Intent.CATEGORY_BROWSABLE),
            ),
            communication = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS),
                Intent(Intent.ACTION_DIAL),
            ),
            media = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC),
            ),
            photoVideo = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
                Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            ),
            productivity = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
            ),
            navigation = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS),
            ),
            smartHome = queryServices(pm, Intent(ACTION_CONTROLS_PROVIDER)),
            systemTools = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_APP_FILES_COMPAT),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                Intent(Settings.ACTION_SETTINGS),
                Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
            ) + queryServices(pm, Intent(ACTION_ACCESSIBILITY_SERVICE)),
        )
        _capabilities.value = snapshot
        return snapshot
    }

    /** Pure deterministic classifier with strict zero-hardcode priority order. */
    fun classify(
        app: AppEntry,
        capabilities: CapabilitySnapshot = _capabilities.value,
        overrides: Map<String, PhoneAppCategory> = emptyMap(),
    ): PhoneAppCategory {
        if (VirtualAppCatalogueBuilder.isVirtualPackage(app.packageName)) {
            return PhoneAppCategory.INTEGRATED
        }
        overrides[app.packageName]?.takeIf {
            it != PhoneAppCategory.ALL && it != PhoneAppCategory.INTEGRATED
        }?.let { return it }

        fromAndroidCategory(app.category)?.let { return it }

        val pkg = app.packageName
        return when {
            pkg in capabilities.smartHome -> PhoneAppCategory.SMART_HOME
            pkg in capabilities.browsers -> PhoneAppCategory.BROWSERS_WEB
            pkg in capabilities.photoVideo -> PhoneAppCategory.PHOTO_VIDEO
            pkg in capabilities.media -> PhoneAppCategory.MEDIA
            pkg in capabilities.communication -> PhoneAppCategory.COMMUNICATION
            pkg in capabilities.navigation -> PhoneAppCategory.NAVIGATION
            pkg in capabilities.productivity -> PhoneAppCategory.PRODUCTIVITY
            pkg in capabilities.systemTools -> PhoneAppCategory.SYSTEM_TOOLS
            else -> PhoneAppCategory.OTHER
        }
    }

    /** Maps official Android `ApplicationInfo.category` constants (API 26+). */
    fun fromAndroidCategory(category: Int): PhoneAppCategory? = when (category) {
        ApplicationInfo.CATEGORY_GAME -> PhoneAppCategory.GAMES
        ApplicationInfo.CATEGORY_AUDIO,
        ApplicationInfo.CATEGORY_VIDEO,
        -> PhoneAppCategory.MEDIA
        ApplicationInfo.CATEGORY_IMAGE -> PhoneAppCategory.PHOTO_VIDEO
        ApplicationInfo.CATEGORY_SOCIAL -> PhoneAppCategory.COMMUNICATION
        ApplicationInfo.CATEGORY_NEWS -> PhoneAppCategory.NEWS
        ApplicationInfo.CATEGORY_MAPS -> PhoneAppCategory.NAVIGATION
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> PhoneAppCategory.PRODUCTIVITY
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> PhoneAppCategory.SYSTEM_TOOLS
        else -> null
    }

    /** Pure JVM-testable batch resolver returning `packageName -> PhoneAppCategory`. */
    fun resolveAll(
        apps: List<AppEntry>,
        capabilities: CapabilitySnapshot = _capabilities.value,
        cachedOverrides: Map<String, PhoneAppCategory> = emptyMap(),
    ): Map<String, PhoneAppCategory> {
        val result = HashMap<String, PhoneAppCategory>(apps.size)
        for (app in apps) {
            result[app.packageName] = classify(app, capabilities, cachedOverrides)
        }
        return result
    }

    /**
     * Returns only non-empty categories for the chip bar:
     * - `ALL` always first
     * - Real categories ordered by descending app count (tie-broken by enum ordinal)
     * - `OTHER` always last
     * - Empty list if fewer than 2 non-`ALL` categories exist (hides redundant chip bar)
     */
    fun availableCategories(
        apps: List<AppEntry>,
        resolved: Map<String, PhoneAppCategory>,
    ): List<PhoneAppCategory> {
        if (apps.isEmpty()) return emptyList()
        val counts = HashMap<PhoneAppCategory, Int>()
        for (app in apps) {
            val cat = resolved[app.packageName] ?: PhoneAppCategory.OTHER
            if (cat != PhoneAppCategory.ALL) {
                counts[cat] = (counts[cat] ?: 0) + 1
            }
        }
        if (counts.size < 2) return emptyList()
        val ordered = counts.entries
            .filter {
                it.key != PhoneAppCategory.OTHER &&
                    it.key != PhoneAppCategory.INTEGRATED &&
                    it.value > 0
            }
            .sortedWith(compareByDescending<Map.Entry<PhoneAppCategory, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key }
        val result = ArrayList<PhoneAppCategory>(counts.size + 1)
        result.add(PhoneAppCategory.ALL)
        if ((counts[PhoneAppCategory.INTEGRATED] ?: 0) > 0) {
            result.add(PhoneAppCategory.INTEGRATED)
        }
        result.addAll(ordered)
        if ((counts[PhoneAppCategory.OTHER] ?: 0) > 0) {
            result.add(PhoneAppCategory.OTHER)
        }
        return result
    }

    private fun queryActivities(pm: PackageManager, vararg intents: Intent): Set<String> {
        val pkgs = HashSet<String>()
        for (intent in intents) {
            runCatching { pm.queryIntentActivities(intent, 0) }
                .getOrNull()
                ?.forEach { info ->
                    val pkg = info.activityInfo?.packageName
                    if (!pkg.isNullOrBlank()) pkgs.add(pkg)
                }
        }
        return pkgs
    }

    private fun queryServices(pm: PackageManager, vararg intents: Intent): Set<String> {
        val pkgs = HashSet<String>()
        for (intent in intents) {
            runCatching { pm.queryIntentServices(intent, 0) }
                .getOrNull()
                ?.forEach { info ->
                    val pkg = info.serviceInfo?.packageName
                    if (!pkg.isNullOrBlank()) pkgs.add(pkg)
                }
        }
        return pkgs
    }
}
