// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import de.faserf.desktop.DesktopLog
import java.util.Base64

/**
 * Native Windows 10/11 WinRT Toast Notification Bridge with:
 * - AppUserModelID registration (`FaserF.SmartHomeLauncher`)
 * - XML-escaped `<toast>` payload with inline Reply & Dismiss `faserf-app://` protocol actions
 * - Focus Assist / Fullscreen Gaming DND detection via `shell32.dll` `SHQueryUserNotificationState`
 * - Per-app muted package filtering
 * - Graceful fallback to AWT `SystemTray.displayMessage` on non-Windows or restricted hosts
 */
object WindowsToastBridge {
    const val APP_USER_MODEL_ID = "FaserF.SmartHomeLauncher"
    const val QUNS_BUSY = 2
    const val QUNS_RUNNING_D3D_FULL_SCREEN = 3
    const val QUNS_PRESENTATION_MODE = 4

    private const val TAG = "WindowsToastBridge"

    @Volatile
    var focusAssistOverrideForTest: Boolean? = null

    @Volatile
    var winRtSenderOverrideForTest: ((String) -> Boolean)? = null

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /** Returns `true` when Windows reports Busy, Fullscreen D3D game, or Presentation Mode. */
    fun queryFocusAssistBusy(): Boolean {
        focusAssistOverrideForTest?.let { return it }
        if (!isWindows()) return false
        return runCatching {
            val state = IntByReference(0)
            val hr = Shell32Api.INSTANCE.SHQueryUserNotificationState(state)
            if (hr != 0) return false
            state.value == QUNS_BUSY ||
                state.value == QUNS_RUNNING_D3D_FULL_SCREEN ||
                state.value == QUNS_PRESENTATION_MODE
        }.onFailure { err ->
            DesktopLog.d(TAG) { "SHQueryUserNotificationState unavailable: ${err.message}" }
        }.getOrDefault(false)
    }

    /** Returns `true` if a notification from [pkg] should be suppressed right now. */
    fun shouldSuppress(
        pkg: String,
        mutedApps: Set<String>,
        respectFocusAssist: Boolean,
        isFocusAssistBusy: Boolean = if (respectFocusAssist) queryFocusAssistBusy() else false,
    ): Boolean {
        if (pkg.isNotBlank() && mutedApps.any { it.equals(pkg.trim(), ignoreCase = true) }) {
            return true
        }
        return respectFocusAssist && isFocusAssistBusy
    }

    /** Builds an XML-escaped WinRT Toast payload supporting optional inline reply & dismiss actions. */
    fun buildToastXml(
        title: String,
        body: String,
        notificationKey: String = "",
        hasInlineReply: Boolean = false,
        appLabel: String = "Smart Home Launcher",
    ): String {
        val safeTitle = escapeXml(title.take(120))
        val safeBody = escapeXml(body.take(320))
        val safeApp = escapeXml(appLabel.take(64))
        val encKey = java.net.URLEncoder.encode(notificationKey, Charsets.UTF_8)

        val actionsBlock = buildString {
            if (notificationKey.isNotBlank()) {
                append("<actions>")
                if (hasInlineReply) {
                    append("""<input id="replyText" type="text" placeHolderContent="Reply..."/>""")
                    append(
                        """<action content="Reply" activationType="protocol" """ +
                            """arguments="faserf-app://notif/reply?key=$encKey"/>""",
                    )
                }
                append(
                    """<action content="Dismiss" activationType="protocol" """ +
                        """arguments="faserf-app://notif/dismiss?key=$encKey"/>""",
                )
                append("</actions>")
            }
        }

        return buildString {
            append("""<toast launch="faserf-app://phone-link">""")
            append("<visual>")
            append("""<binding template="ToastGeneric">""")
            append("<text>$safeTitle</text>")
            append("<text>$safeBody</text>")
            append("""<text placement="attribution">$safeApp</text>""")
            append("</binding>")
            append("</visual>")
            append(actionsBlock)
            append("</toast>")
        }
    }

    /**
     * Shows a native WinRT Toast notification on Windows, or delegates to [fallbackTrayNotify]
     * when running on non-Windows or if WinRT activation fails.
     *
     * Returns `true` if displayed, `false` if suppressed by Focus Assist or per-app mute.
     */
    fun showToast(
        title: String,
        body: String,
        pkg: String = "",
        notificationKey: String = "",
        hasInlineReply: Boolean = false,
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean {
        if (shouldSuppress(pkg = pkg, mutedApps = mutedApps, respectFocusAssist = respectFocusAssist)) {
            DesktopLog.d(TAG) { "Toast suppressed (focusAssist/muted): $pkg / $title" }
            return false
        }
        val xml = buildToastXml(title = title, body = body, notificationKey = notificationKey, hasInlineReply = hasInlineReply)
        if (!isWindows()) {
            fallbackTrayNotify(title, body)
            return true
        }
        val sender = winRtSenderOverrideForTest
        val sent = runCatching { sender?.invoke(xml) ?: sendWinRtToast(xml) }
            .onFailure { err -> DesktopLog.d(TAG) { "WinRT toast failed, falling back to tray: ${err.message}" } }
            .getOrDefault(false)
        if (!sent) {
            fallbackTrayNotify(title, body)
        }
        return true
    }

    private fun sendWinRtToast(toastXml: String): Boolean {
        val xmlB64 = Base64.getEncoder().encodeToString(toastXml.toByteArray(Charsets.UTF_8))
        val d = '$'
        val psScript = """
            ${d}ErrorActionPreference = 'Stop'
            [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
            ${d}xmlStr = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('$xmlB64'))
            ${d}doc = New-Object Windows.Data.Xml.Dom.XmlDocument
            ${d}doc.LoadXml(${d}xmlStr)
            ${d}toast = New-Object Windows.UI.Notifications.ToastNotification ${d}doc
            [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$APP_USER_MODEL_ID').Show(${d}toast)
        """.trimIndent()
        val encodedCmd = Base64.getEncoder().encodeToString(psScript.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encodedCmd)
            .redirectErrorStream(true)
            .start()
        val finished = proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return false
        }
        return proc.exitValue() == 0
    }

    fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private interface Shell32Api : StdCallLibrary {
        fun SHQueryUserNotificationState(pquns: IntByReference): Int

        companion object {
            val INSTANCE: Shell32Api = Native.load("shell32", Shell32Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}
