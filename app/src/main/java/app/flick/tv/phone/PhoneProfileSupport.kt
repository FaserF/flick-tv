// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

enum class UserProfileKind { PERSONAL, WORK, PRIVATE_SPACE }

data class AndroidUserProfileInfo(
    val userHandle: UserHandle,
    val serialNumber: Long,
    val kind: UserProfileKind,
    val isQuietModeEnabled: Boolean,
)

/**
 * Multi-profile & Android 15/16/18 App Archiving helper using `LauncherApps` + `UserManager`:
 * - Identifies Personal, Managed Work, and Private Space profiles
 * - Toggles quiet mode (lock/unlock Work or Private Space via `requestQuietModeEnabled`)
 * - Safely reads API 35 `ApplicationInfo.isArchived`
 */
object PhoneProfileSupport {
    fun listProfiles(context: Context): List<AndroidUserProfileInfo> {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return emptyList()
        val myHandle = Process.myUserHandle()
        val profiles = runCatching { um.userProfiles }.getOrDefault(listOf(myHandle))
        return profiles.map { handle ->
            val serial = runCatching { um.getSerialNumberForUser(handle) }.getOrDefault(0L)
            val quiet = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { um.isQuietModeEnabled(handle) }.getOrDefault(false)
            } else false
            val kind = classifyProfile(um, handle, myHandle)
            AndroidUserProfileInfo(
                userHandle = handle,
                serialNumber = serial,
                kind = kind,
                isQuietModeEnabled = quiet,
            )
        }
    }

    fun findUserHandle(context: Context, userSerial: Long): UserHandle {
        if (userSerial <= 0L) return Process.myUserHandle()
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return Process.myUserHandle()
        return runCatching { um.getUserForSerialNumber(userSerial) }.getOrNull() ?: Process.myUserHandle()
    }

    fun setProfileQuietMode(context: Context, userHandle: UserHandle, enableQuietMode: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return false
        return runCatching { um.requestQuietModeEnabled(enableQuietMode, userHandle) }.getOrDefault(false)
    }

    fun isArchivedInfo(info: ApplicationInfo?): Boolean {
        if (info == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return false
        return runCatching { info.isArchived }.getOrDefault(false)
    }

    fun isArchivedActivity(activity: LauncherActivityInfo): Boolean =
        isArchivedInfo(activity.applicationInfo)

    private fun classifyProfile(
        um: UserManager,
        handle: UserHandle,
        myHandle: UserHandle,
    ): UserProfileKind {
        if (handle == myHandle) return UserProfileKind.PERSONAL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val isPrivate = runCatching {
                val props = UserManager::class.java.getMethod("getUserProperties", UserHandle::class.java)
                    .invoke(um, handle)
                if (props != null) {
                    val m = props.javaClass.getMethod("isAuthAlwaysRequiredToDisableQuietMode")
                    m.invoke(props) as? Boolean == true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (isPrivate) return UserProfileKind.PRIVATE_SPACE
        }
        val isManaged = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val method = UserManager::class.java.getMethod("isManagedProfile", Int::class.javaPrimitiveType)
                method.invoke(um, um.getSerialNumberForUser(handle).toInt()) as? Boolean == true
            }.getOrElse {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { um.isProfile && handle != myHandle }.getOrDefault(false)
                } else {
                    handle != myHandle
                }
            }
        } else {
            runCatching { handle != myHandle }.getOrDefault(false)
        }
        return if (isManaged) UserProfileKind.WORK else UserProfileKind.PRIVATE_SPACE
    }

    fun queryLauncherActivities(
        context: Context,
        handle: UserHandle,
    ): List<LauncherActivityInfo> {
        val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps ?: return emptyList()
        return runCatching { la.getActivityList(null, handle).orEmpty() }.getOrDefault(emptyList())
    }
}
