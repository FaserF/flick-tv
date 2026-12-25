// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.PwaLauncherBridge
import de.faserf.integration.companion.CompanionAction
import de.faserf.integration.companion.CompanionAppCatalog
import de.faserf.integration.companion.CompanionAppLauncher
import de.faserf.integration.companion.CompanionAppSpec
import de.faserf.integration.companion.ResolvedCompanionApp
import de.faserf.pwaengine.PwaHostActivity
import de.faserf.pwaengine.PwaRegistryStore

/**
 * Connects `de.faserf.integration.companion` to Smart Home Launcher's PWA registry,
 * internal ecosystem overlays, Universal Search, Smart Long-Press Menus, and Minus-One Bento.
 */
object PhoneCompanionBridge {

    fun pwaResolver(context: Context): (CompanionAppSpec) -> Pair<String, String>? = { spec ->
        PwaRegistryStore.ensureLoaded(context)
        val match = PwaRegistryStore.apps.value.firstOrNull { pwa ->
            val matchedSpec = CompanionAppCatalog.findByPwa(pwa.id, pwa.name, pwa.startUrl)
            matchedSpec?.id == spec.id
        }
        match?.let { it.id to it.startUrl }
    }

    fun resolveAll(context: Context): List<ResolvedCompanionApp> =
        CompanionAppLauncher.resolveAll(context, pwaResolver(context))

    fun resolveInstalled(context: Context): List<ResolvedCompanionApp> =
        CompanionAppLauncher.resolveInstalled(context, pwaResolver(context))

    fun resolveForApp(context: Context, packageName: String, appName: String): ResolvedCompanionApp? {
        if (PwaLauncherBridge.isPwaPackage(packageName)) {
            val pwaId = PwaLauncherBridge.pwaIdFromPackage(packageName)
            PwaRegistryStore.ensureLoaded(context)
            val pwa = PwaRegistryStore.getById(context, pwaId)
            val spec = CompanionAppCatalog.findByPwa(
                pwaId = pwaId,
                name = pwa?.name ?: appName,
                url = pwa?.startUrl.orEmpty(),
            ) ?: return null
            return ResolvedCompanionApp(
                spec = spec,
                installedPwaId = pwaId,
                installedPwaUrl = pwa?.startUrl,
            )
        }
        val spec = CompanionAppCatalog.findByPackage(packageName) ?: return null
        return ResolvedCompanionApp(spec = spec, installedPackage = packageName)
    }

    fun launchPwaPath(context: Context, pwaId: String, path: String?): Boolean {
        PwaRegistryStore.ensureLoaded(context)
        val pwa = PwaRegistryStore.getById(context, pwaId) ?: return false
        val targetUrl = if (!path.isNullOrBlank()) {
            val base = pwa.startUrl.trimEnd('/')
            val normalizedPath = if (path.startsWith("/")) path else "/$path"
            base + normalizedPath
        } else {
            pwa.startUrl
        }
        val intent = Intent(context, PwaHostActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("${PwaHostActivity.DEEP_LINK_SCHEME}://${PwaHostActivity.DEEP_LINK_HOST}?id=$pwaId")
            putExtra(PwaHostActivity.EXTRA_PWA_ID, pwaId)
            putExtra(PwaHostActivity.EXTRA_START_URL, targetUrl)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun handleInternalRoute(context: Context, route: String): Boolean {
        val eco = (context.applicationContext as? FlickApplication)?.ecosystem ?: return false
        val overlay = when {
            route.startsWith("ha_app:") -> EcosystemOverlay.HaHybridApp(route.removePrefix("ha_app:"))
            route == "ha_app_builder" -> EcosystemOverlay.HaAppBuilder
            route == "smart_home" -> EcosystemOverlay.GoogleHome()
            route == "private_dns" -> EcosystemOverlay.PrivateDns
            route == "music_hub" -> EcosystemOverlay.Music
            route == "antigravity_fleet" -> EcosystemOverlay.Agents()
            route == "notif_blocker_ha" -> EcosystemOverlay.NotificationBlocker
            route == "pwa_manager" -> EcosystemOverlay.PwaManager
            else -> return false
        }
        eco.openOverlay(overlay)
        return true
    }

    fun executeAction(context: Context, resolved: ResolvedCompanionApp, action: CompanionAction): Boolean =
        CompanionAppLauncher.launchAction(
            context = context,
            resolved = resolved,
            action = action,
            onLaunchPwa = { pwaId, path -> launchPwaPath(context, pwaId, path) },
            onInternalRoute = { route -> handleInternalRoute(context, route) },
        )

    fun openCompanion(context: Context, resolved: ResolvedCompanionApp) {
        val haRoute = resolved.spec.quickActions.firstOrNull { it.internalRoute?.startsWith("ha_app:") == true }?.internalRoute
        if (resolved.isInstalled) {
            CompanionAppLauncher.launchApp(context, resolved) { pwaId, path -> launchPwaPath(context, pwaId, path) }
        } else if (haRoute != null) {
            handleInternalRoute(context, haRoute)
        } else if (resolved.spec.isPwa) {
            handleInternalRoute(context, "pwa_manager")
            Toast.makeText(context, "Add ${resolved.spec.displayName} URL in Web Apps (PWA)", Toast.LENGTH_SHORT).show()
        } else if (!CompanionAppLauncher.openInstallPage(context, resolved.spec)) {
            Toast.makeText(context, "${resolved.spec.displayName} is not installed", Toast.LENGTH_SHORT).show()
        }
    }

    fun iconForKey(iconKey: String): ImageVector = when (iconKey) {
        "ai", "sparkles" -> Icons.Rounded.AutoAwesome
        "chat", "send" -> Icons.Rounded.Chat
        "video", "play" -> Icons.Rounded.SmartDisplay
        "music" -> Icons.Rounded.MusicNote
        "bolt" -> Icons.Rounded.Bolt
        "security", "key" -> Icons.Rounded.Security
        "shield" -> Icons.Rounded.Shield
        "calendar", "add" -> Icons.Rounded.CalendarMonth
        "clock", "alarm", "timer" -> Icons.Rounded.Schedule
        "folder", "download", "storage" -> Icons.Rounded.Folder
        "news", "logs" -> Icons.Rounded.Newspaper
        "map", "navigation" -> Icons.Rounded.Map
        "tag" -> Icons.Rounded.LocalOffer
        "forum" -> Icons.Rounded.Forum
        "bookmark" -> Icons.Rounded.Bookmark
        "dns" -> Icons.Rounded.Dns
        "toggle" -> Icons.Rounded.Tune
        "home" -> Icons.Rounded.Home
        "mute" -> Icons.Rounded.NotificationsOff
        "search" -> Icons.Rounded.Search
        else -> Icons.Rounded.PlayArrow
    }
}

/** Compact horizontal "Search in installed apps" pill row inside Universal Search. */
@Composable
internal fun PhoneCompanionSearchPills(
    query: String,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val searchable = remember(context) {
        PhoneCompanionBridge.resolveInstalled(context).filter { !it.spec.searchUriTemplate.isNullOrBlank() }
    }
    if (searchable.isEmpty() || query.isBlank()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Search in installed apps",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            searchable.forEach { resolved ->
                Surface(
                    onClick = {
                        onHideKeyboard()
                        CompanionAppLauncher.launchSearch(context, resolved, query)
                    },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(PhoneCompanionBridge.iconForKey(resolved.spec.iconKey), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                        Text(resolved.spec.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Compact horizontal quick-launch pill rail for installed companions on Minus-One Smart Bento. */
@Composable
internal fun PhoneCompanionQuickRail(
    haLightsOnCount: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val companions = remember(context) {
        val installed = PhoneCompanionBridge.resolveInstalled(context)
        installed.ifEmpty {
            PhoneCompanionBridge.resolveAll(context).filter { it.spec.id in setOf("home_assistant", "shielddns_pwa", "aegisbot_pwa", "ares") }
        }
    }
    if (companions.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        companions.forEach { resolved ->
            val badgeText = when {
                resolved.spec.id == "home_assistant" && haLightsOnCount > 0 -> "$haLightsOnCount on"
                resolved.spec.isPwa && resolved.isInstalled -> "PWA"
                else -> null
            }
            Surface(
                onClick = { PhoneCompanionBridge.openCompanion(context, resolved) },
                shape = LauncherShapeTokens.Pill,
                color = Color(0xBD0F172A),
                border = BorderStroke(1.dp, Color(0x28FFFFFF)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(PhoneCompanionBridge.iconForKey(resolved.spec.iconKey), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                    Text(resolved.spec.displayName, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    badgeText?.let {
                        Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
