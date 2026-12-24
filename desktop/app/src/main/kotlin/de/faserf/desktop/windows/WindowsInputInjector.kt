// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import com.sun.jna.Native
import com.sun.jna.platform.win32.BaseTSD.ULONG_PTR
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.LONG
import com.sun.jna.platform.win32.WinDef.WORD
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import de.faserf.desktop.DesktopLog
import org.json.JSONObject
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * Bidirectional Windows remote target using JNA Win32 `SendInput` and screen capture.
 * Strict caller requirement: ONLY invoke after Hub confirms a Telegram-approved `session_id`!
 */
object WindowsInputInjector {
    private const val TAG = "WindowsInputInjector"
    private val isWindows = System.getProperty("os.name").startsWith("Windows")

    private const val MOUSEEVENTF_MOVE = 0x0001
    private const val MOUSEEVENTF_LEFTDOWN = 0x0002
    private const val MOUSEEVENTF_LEFTUP = 0x0004
    private const val MOUSEEVENTF_RIGHTDOWN = 0x0008
    private const val MOUSEEVENTF_RIGHTUP = 0x0010
    private const val MOUSEEVENTF_WHEEL = 0x0800
    private const val MOUSEEVENTF_VIRTUALDESK = 0x4000
    private const val MOUSEEVENTF_ABSOLUTE = 0x8000
    private const val KEYEVENTF_KEYUP = 0x0002
    private const val KEYEVENTF_UNICODE = 0x0004

    private interface Win32Ext : StdCallLibrary {
        fun SendInput(nInputs: Int, pInputs: Array<WinUser.INPUT>, cbSize: Int): Int
        fun VkKeyScanW(ch: Char): Short
    }

    private val win32 by lazy {
        Native.load("user32", Win32Ext::class.java)
    }

    fun inject(action: String, params: JSONObject): Boolean {
        if (!isWindows) {
            DesktopLog.d(TAG) { "Skipping Win32 SendInput on non-Windows host ($action)" }
            return false
        }
        return runCatching {
            when (action.lowercase()) {
                "mouse_move_delta" -> sendMouse(
                    dx = params.optDouble("dx", 0.0).toInt(),
                    dy = params.optDouble("dy", 0.0).toInt(),
                    flags = MOUSEEVENTF_MOVE,
                )
                "ui_tap_pct" -> {
                    val x = (params.optDouble("x_pct", 0.5).coerceIn(0.0, 1.0) * 65535.0).toInt()
                    val y = (params.optDouble("y_pct", 0.5).coerceIn(0.0, 1.0) * 65535.0).toInt()
                    sendMouse(x, y, MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE or MOUSEEVENTF_VIRTUALDESK)
                    sendMouse(0, 0, MOUSEEVENTF_LEFTDOWN)
                    sendMouse(0, 0, MOUSEEVENTF_LEFTUP)
                }
                "mouse_click" -> {
                    val btn = params.optString("button", "left").lowercase()
                    if (btn == "right") {
                        sendMouse(0, 0, MOUSEEVENTF_RIGHTDOWN)
                        sendMouse(0, 0, MOUSEEVENTF_RIGHTUP)
                    } else {
                        sendMouse(0, 0, MOUSEEVENTF_LEFTDOWN)
                        sendMouse(0, 0, MOUSEEVENTF_LEFTUP)
                    }
                }
                "mouse_wheel" -> {
                    val delta = params.optInt("delta", -120)
                    sendMouse(0, 0, MOUSEEVENTF_WHEEL, data = delta)
                }
                "key_press", "adb_keyevent" -> sendVirtualKey(resolveVk(params.optString("key")))
                "type_text", "tv_type_text", "ui_text" -> sendUnicodeText(params.optString("text"))
                else -> false
            }
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Win32 input injection failed for $action" }
        }.getOrDefault(false)
    }

    fun captureScreenJpeg(qualityScaleWidth: Int = 1280): ByteArray? {
        if (!isWindows) return null
        return runCatching {
            val dim = Toolkit.getDefaultToolkit().screenSize
            val img = Robot().createScreenCapture(Rectangle(dim))
            val out = ByteArrayOutputStream()
            ImageIO.write(img, "jpeg", out)
            out.toByteArray()
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Screen capture failed" }
        }.getOrNull()
    }

    private fun sendMouse(dx: Int, dy: Int, flags: Int, data: Int = 0): Boolean {
        val inp = WinUser.INPUT().apply {
            type = DWORD(WinUser.INPUT.INPUT_MOUSE.toLong())
            input.setType("mi")
            input.mi.dx = LONG(dx.toLong())
            input.mi.dy = LONG(dy.toLong())
            input.mi.mouseData = DWORD(data.toLong())
            input.mi.dwFlags = DWORD(flags.toLong())
            input.mi.time = DWORD(0)
            input.mi.dwExtraInfo = ULONG_PTR(0)
        }
        return win32.SendInput(1, arrayOf(inp), inp.size()) > 0
    }

    private fun sendVirtualKey(vk: Int): Boolean {
        if (vk <= 0) return false
        val down = WinUser.INPUT().apply {
            type = DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
            input.setType("ki")
            input.ki.wVk = WORD(vk.toLong())
            input.ki.dwFlags = DWORD(0)
        }
        val up = WinUser.INPUT().apply {
            type = DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
            input.setType("ki")
            input.ki.wVk = WORD(vk.toLong())
            input.ki.dwFlags = DWORD(KEYEVENTF_KEYUP.toLong())
        }
        return win32.SendInput(2, arrayOf(down, up), down.size()) == 2
    }

    private fun sendUnicodeText(text: String): Boolean {
        var sent = 0
        for (ch in text.take(240)) {
            val code = ch.code.toLong()
            val down = WinUser.INPUT().apply {
                type = DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
                input.setType("ki")
                input.ki.wScan = WORD(code)
                input.ki.dwFlags = DWORD(KEYEVENTF_UNICODE.toLong())
            }
            val up = WinUser.INPUT().apply {
                type = DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
                input.setType("ki")
                input.ki.wScan = WORD(code)
                input.ki.dwFlags = DWORD((KEYEVENTF_UNICODE or KEYEVENTF_KEYUP).toLong())
            }
            sent += win32.SendInput(2, arrayOf(down, up), down.size())
        }
        return sent > 0
    }

    private fun resolveVk(key: String): Int = when (key.uppercase().removePrefix("KEYCODE_")) {
        "DPAD_UP", "UP" -> 0x26
        "DPAD_DOWN", "DOWN" -> 0x28
        "DPAD_LEFT", "LEFT" -> 0x25
        "DPAD_RIGHT", "RIGHT" -> 0x27
        "ENTER", "DPAD_CENTER", "OK" -> 0x0D
        "BACK", "ESCAPE", "ESC" -> 0x1B
        "SPACE", "MEDIA_PLAY_PAUSE" -> 0x20
        "VOLUME_UP" -> 0xAF
        "VOLUME_DOWN" -> 0xAE
        else -> if (key.length == 1) (win32.VkKeyScanW(key[0]).toInt() and 0xFF) else 0
    }
}
