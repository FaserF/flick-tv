package app.flick.tv.home

import android.Manifest
import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class SetupStep {
    WELCOME,
    PRESET,
    PERMISSIONS,
    PAIR_HUB,
    READY,
}

enum class SetupPermissionId {
    DEFAULT_HOME,
    DEFAULT_ASSISTANT,
    POST_NOTIFICATIONS,
    UNRESTRICTED_BATTERY,
    OVERLAY,
    USAGE_STATS,
    NOTIFICATION_LISTENER,
    CALENDAR,
    CONTACTS,
}

data class SetupPermissionItem(
    val id: SetupPermissionId,
    val titleEn: String,
    val titleDe: String,
    val reasonEn: String,
    val reasonDe: String,
    val isEssential: Boolean,
    val granted: Boolean,
)

data class SetupProgress(
    val essentialGranted: Int,
    val essentialTotal: Int,
    val optionalGranted: Int,
    val optionalTotal: Int,
) {
    val allEssentialGranted: Boolean get() = essentialGranted >= essentialTotal
    val totalGranted: Int get() = essentialGranted + optionalGranted
    val totalCount: Int get() = essentialTotal + optionalTotal
}

fun resolveNextSetupStep(current: SetupStep): SetupStep = when (current) {
    SetupStep.WELCOME -> SetupStep.PRESET
    SetupStep.PRESET -> SetupStep.PERMISSIONS
    SetupStep.PERMISSIONS -> SetupStep.PAIR_HUB
    SetupStep.PAIR_HUB -> SetupStep.READY
    SetupStep.READY -> SetupStep.READY
}

fun resolveBackSetupStep(current: SetupStep): SetupStep = when (current) {
    SetupStep.WELCOME -> SetupStep.WELCOME
    SetupStep.PRESET -> SetupStep.WELCOME
    SetupStep.PERMISSIONS -> SetupStep.PRESET
    SetupStep.PAIR_HUB -> SetupStep.PERMISSIONS
    SetupStep.READY -> SetupStep.PAIR_HUB
}

/** True when Minimal Standalone is active so Hub pairing can be skipped directly to Ready. */
fun shouldOfferDirectReadySkip(activePreset: String): Boolean =
    de.faserf.common.LauncherPreset.fromId(activePreset) == de.faserf.common.LauncherPreset.MINIMAL_STANDALONE

/** Always re-show Initial Setup on launch until it is explicitly completed (unless skipped for this session or E2E). */
fun shouldShowSetupOnLaunch(
    setupCompleted: Boolean,
    skipForE2e: Boolean,
    sessionSkipped: Boolean,
): Boolean = !setupCompleted && !skipForE2e && !sessionSkipped

fun parseSetupStep(raw: String?): SetupStep? {
    val norm = raw?.trim()?.uppercase().orEmpty()
    if (norm.isEmpty()) return null
    return SetupStep.entries.firstOrNull { it.name == norm }
}

fun computeSetupProgress(items: List<SetupPermissionItem>): SetupProgress {
    val essential = items.filter { it.isEssential }
    val optional = items.filterNot { it.isEssential }
    return SetupProgress(
        essentialGranted = essential.count { it.granted },
        essentialTotal = essential.size,
        optionalGranted = optional.count { it.granted },
        optionalTotal = optional.size,
    )
}

fun inspectSetupPermissions(context: Context): List<SetupPermissionItem> {
    val pkg = context.packageName
    val isDefaultHome = isDefaultLauncher(context, pkg)
    val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val batteryUnrestricted = powerManager?.isIgnoringBatteryOptimizations(pkg) == true
    val overlayGranted = Settings.canDrawOverlays(context)
    val usageGranted = isUsageStatsGranted(context, pkg)
    val listenerGranted = runCatching {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty()
            .contains(pkg)
    }.getOrDefault(false)

    val isDefaultAssistant = isRoleHeld(context, RoleManager.ROLE_ASSISTANT)
    val calendarGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    val contactsGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    return listOf(
        SetupPermissionItem(
            id = SetupPermissionId.DEFAULT_HOME,
            titleEn = "Default Home Launcher",
            titleDe = "Standard-Launcher",
            reasonEn = "Opens Smart Home Launcher when you press Home.",
            reasonDe = "Öffnet den Launcher automatisch über die Home-Taste.",
            isEssential = true,
            granted = isDefaultHome,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.DEFAULT_ASSISTANT,
            titleEn = "Digital Assistant (Hermes)",
            titleDe = "Digitaler Assistent (Hermes)",
            reasonEn = "Hold power or swipe corner to invoke Hermes Live Voice.",
            reasonDe = "Startet Hermes Live-Voice per Power-Taste oder Geste.",
            isEssential = false,
            granted = isDefaultAssistant,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.POST_NOTIFICATIONS,
            titleEn = "Notifications",
            titleDe = "Benachrichtigungen",
            reasonEn = "Shows smart home alerts, updates, and live media controls.",
            reasonDe = "Zeigt Smart-Home-Hinweise, Updates und Mediensteuerung.",
            isEssential = true,
            granted = notificationsGranted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.UNRESTRICTED_BATTERY,
            titleEn = "Unrestricted Battery",
            titleDe = "Uneingeschränkter Akku",
            reasonEn = "Prevents Android from freezing live widgets & MQTT updates.",
            reasonDe = "Verhindert das Pausieren von Live-Widgets & MQTT.",
            isEssential = true,
            granted = batteryUnrestricted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.OVERLAY,
            titleEn = "Display Over Other Apps",
            titleDe = "Über anderen Apps einblenden",
            reasonEn = "Enables live TV notifications and quick ambient overlays.",
            reasonDe = "Ermöglicht Live-Hinweise und schnelle Overlays.",
            isEssential = false,
            granted = overlayGranted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.USAGE_STATS,
            titleEn = "Usage Access",
            titleDe = "Nutzungszugriff",
            reasonEn = "Improves smart app suggestions and Continue Watching accuracy.",
            reasonDe = "Verbessert App-Vorschläge und Zuletzt-genutzt-Reihen.",
            isEssential = false,
            granted = usageGranted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.NOTIFICATION_LISTENER,
            titleEn = "Notification Access",
            titleDe = "Benachrichtigungszugriff",
            reasonEn = "Powers Now Playing pills, live updates & unread badges.",
            reasonDe = "Aktiviert Medien-Steuerung, Live-Updates & Badges.",
            isEssential = false,
            granted = listenerGranted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.CALENDAR,
            titleEn = "Calendar (At-a-Glance)",
            titleDe = "Kalender (Auf einen Blick)",
            reasonEn = "Shows upcoming appointments & waste reminders on your home header.",
            reasonDe = "Zeigt nächste Termine & Müll-Hinweise oben auf dem Homescreen.",
            isEssential = false,
            granted = calendarGranted,
        ),
        SetupPermissionItem(
            id = SetupPermissionId.CONTACTS,
            titleEn = "Contacts (Universal Search)",
            titleDe = "Kontakte (Universalsuche)",
            reasonEn = "Find and call people directly from the launcher search bar.",
            reasonDe = "Kontakte direkt über die Launcher-Suche finden.",
            isEssential = false,
            granted = contactsGranted,
        ),
    )
}

fun buildSetupPermissionIntent(context: Context, id: SetupPermissionId): Intent {
    val pkgUri = Uri.parse("package:${context.packageName}")
    return when (id) {
        SetupPermissionId.DEFAULT_HOME -> {
            buildRoleRequestIntent(context, RoleManager.ROLE_HOME)
                ?: Intent(Settings.ACTION_HOME_SETTINGS)
        }
        SetupPermissionId.DEFAULT_ASSISTANT -> {
            buildRoleRequestIntent(context, RoleManager.ROLE_ASSISTANT)
                ?: Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
        }
        SetupPermissionId.POST_NOTIFICATIONS -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            }
        }
        SetupPermissionId.UNRESTRICTED_BATTERY ->
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
        SetupPermissionId.OVERLAY ->
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
        SetupPermissionId.USAGE_STATS ->
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        SetupPermissionId.NOTIFICATION_LISTENER ->
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        SetupPermissionId.CALENDAR, SetupPermissionId.CONTACTS ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    }
}

fun buildRoleRequestIntent(context: Context, roleName: String): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager ?: return null
    if (!roleManager.isRoleAvailable(roleName) || roleManager.isRoleHeld(roleName)) return null
    return runCatching { roleManager.createRequestRoleIntent(roleName) }.getOrNull()
}

private fun isRoleHeld(context: Context, roleName: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager ?: return false
    return runCatching { roleManager.isRoleAvailable(roleName) && roleManager.isRoleHeld(roleName) }.getOrDefault(false)
}

private fun isDefaultLauncher(context: Context, pkg: String): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
            return roleManager.isRoleHeld(RoleManager.ROLE_HOME)
        }
    }
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == pkg
}

private fun isUsageStatsGranted(context: Context, pkg: String): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    return runCatching {
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
        } else {
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
}
