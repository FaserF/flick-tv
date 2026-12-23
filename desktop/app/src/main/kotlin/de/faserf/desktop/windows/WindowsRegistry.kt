package de.faserf.desktop.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions

/**
 * Windows registry reader/writer backed by JNA `advapi32.dll` (`RegGetValueW`, `RegSetKeyValueW`, `RegDeleteKeyValueW`).
 *
 * Used for portable `faserf-app://` protocol registration, window placement persistence, display crash-recovery
 * records, external player handler detection, and accessibility scaling (`TextScaleFactor`).
 */
object WindowsRegistry {
    enum class Root(internal val hkey: WinReg.HKEY) {
        CLASSES_ROOT(WinReg.HKEY_CLASSES_ROOT),
        CURRENT_USER(WinReg.HKEY_CURRENT_USER),
        LOCAL_MACHINE(WinReg.HKEY_LOCAL_MACHINE),
    }

    fun string(root: Root, key: String, value: String): String? {
        val subKey = WString(key)
        val valName = WString(value)
        val size = IntByReference(0)
        val rc1 = Api.INSTANCE.RegGetValueW(root.hkey, subKey, valName, RRF_RT_REG_SZ, null, null, size)
        if (!found(rc1)) return null
        val bytes = size.value.coerceAtLeast(2)
        val buffer = ByteArray(bytes)
        val rc2 = Api.INSTANCE.RegGetValueW(root.hkey, subKey, valName, RRF_RT_REG_SZ, null, buffer, size)
        if (!found(rc2)) return null
        val text = String(buffer, 0, size.value, Charsets.UTF_16LE).trimEnd('\u0000')
        return text.takeIf { it.isNotEmpty() }
    }

    fun dword(root: Root, key: String, value: String): Long? {
        val buffer = ByteArray(4)
        val size = IntByReference(4)
        val rc = Api.INSTANCE.RegGetValueW(root.hkey, WString(key), WString(value), RRF_RT_REG_DWORD, null, buffer, size)
        if (!found(rc)) return null
        val v = (buffer[0].toInt() and 0xFF) or
            ((buffer[1].toInt() and 0xFF) shl 8) or
            ((buffer[2].toInt() and 0xFF) shl 16) or
            ((buffer[3].toInt() and 0xFF) shl 24)
        return v.toUInt().toLong()
    }

    fun binary(root: Root, key: String, value: String): ByteArray? {
        val subKey = WString(key)
        val valName = WString(value)
        val size = IntByReference(0)
        val rc1 = Api.INSTANCE.RegGetValueW(root.hkey, subKey, valName, RRF_RT_REG_BINARY, null, null, size)
        if (!found(rc1)) return null
        val buffer = ByteArray(size.value.coerceAtLeast(1))
        val rc2 = Api.INSTANCE.RegGetValueW(root.hkey, subKey, valName, RRF_RT_REG_BINARY, null, buffer, size)
        if (!found(rc2)) return null
        return buffer.copyOf(size.value)
    }

    fun exists(root: Root, key: String, value: String): Boolean =
        found(Api.INSTANCE.RegGetValueW(root.hkey, WString(key), WString(value), RRF_RT_ANY, null, null, null))

    fun setDword(root: Root, key: String, value: String, data: Long): Boolean {
        val v = data.toInt()
        val bytes = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte(),
        )
        return Api.INSTANCE.RegSetKeyValueW(root.hkey, WString(key), WString(value), REG_DWORD, bytes, 4) == ERROR_SUCCESS
    }

    fun setString(root: Root, key: String, value: String, data: String): Boolean {
        val encoded = (data + "\u0000").toByteArray(Charsets.UTF_16LE)
        return Api.INSTANCE.RegSetKeyValueW(root.hkey, WString(key), WString(value), REG_SZ, encoded, encoded.size) == ERROR_SUCCESS
    }

    fun setBinary(root: Root, key: String, value: String, data: ByteArray): Boolean =
        Api.INSTANCE.RegSetKeyValueW(root.hkey, WString(key), WString(value), REG_BINARY, data, data.size) == ERROR_SUCCESS

    fun delete(root: Root, key: String, value: String): Boolean {
        val rc = Api.INSTANCE.RegDeleteKeyValueW(root.hkey, WString(key), WString(value))
        return rc == ERROR_SUCCESS || rc == ERROR_FILE_NOT_FOUND
    }

    private fun found(result: Int): Boolean = when (result) {
        ERROR_SUCCESS -> true
        ERROR_FILE_NOT_FOUND, ERROR_UNSUPPORTED_TYPE -> false
        else -> error("RegGetValueW failed: $result")
    }

    private const val ERROR_SUCCESS = 0
    private const val ERROR_FILE_NOT_FOUND = 2
    private const val ERROR_UNSUPPORTED_TYPE = 1630
    private const val REG_SZ = 1
    private const val REG_BINARY = 3
    private const val REG_DWORD = 4
    private const val RRF_RT_REG_SZ = 0x2
    private const val RRF_RT_REG_BINARY = 0x8
    private const val RRF_RT_REG_DWORD = 0x10
    private const val RRF_RT_ANY = 0xFFFF

    private interface Api : StdCallLibrary {
        fun RegGetValueW(
            hkey: WinReg.HKEY,
            lpSubKey: WString,
            lpValue: WString,
            dwFlags: Int,
            pdwType: IntByReference?,
            pvData: ByteArray?,
            pcbData: IntByReference?,
        ): Int

        fun RegSetKeyValueW(
            hkey: WinReg.HKEY,
            lpSubKey: WString,
            lpValueName: WString,
            dwType: Int,
            lpData: ByteArray?,
            cbData: Int,
        ): Int

        fun RegDeleteKeyValueW(
            hkey: WinReg.HKEY,
            lpSubKey: WString,
            lpValueName: WString,
        ): Int

        companion object {
            val INSTANCE: Api = Native.load("advapi32", Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    @Suppress("unused")
    private fun unusedPointer(p: Pointer?): Boolean = p != null
}
