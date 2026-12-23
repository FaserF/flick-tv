package de.faserf.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Total physical memory of the host machine, used to warn against oversized libmpv demuxer buffers.
 * Uses JNA `GlobalMemoryStatusEx` on Windows (JDK 17–21 compatible) and `/proc/meminfo` on Linux.
 */
object DesktopMemory {
    private val isWindows = System.getProperty("os.name").startsWith("Windows")

    fun totalBytes(): Long? = if (isWindows) {
        try {
            WindowsMemory.totalPhysical()
        } catch (e: UnsatisfiedLinkError) {
            DesktopLog.w("DesktopMemory", e) { "GlobalMemoryStatusEx unavailable" }
            null
        }
    } else {
        linuxTotal()
    }

    internal fun parseMeminfoTotalBytes(lines: List<String>): Long? =
        lines.firstOrNull { it.startsWith("MemTotal:") }
            ?.substringAfter(':')
            ?.trim()
            ?.substringBefore(' ')
            ?.toLongOrNull()
            ?.times(1024L)

    private fun linuxTotal(): Long? = try {
        parseMeminfoTotalBytes(Files.readAllLines(Path.of("/proc/meminfo")))
    } catch (e: IOException) {
        DesktopLog.w("DesktopMemory", e) { "Could not read /proc/meminfo" }
        null
    }

    private object WindowsMemory {
        @Structure.FieldOrder(
            "dwLength",
            "dwMemoryLoad",
            "ullTotalPhys",
            "ullAvailPhys",
            "ullTotalPageFile",
            "ullAvailPageFile",
            "ullTotalVirtual",
            "ullAvailVirtual",
            "ullAvailExtendedVirtual",
        )
        class MemoryStatusEx : Structure() {
            @JvmField var dwLength: Int = 0
            @JvmField var dwMemoryLoad: Int = 0
            @JvmField var ullTotalPhys: Long = 0L
            @JvmField var ullAvailPhys: Long = 0L
            @JvmField var ullTotalPageFile: Long = 0L
            @JvmField var ullAvailPageFile: Long = 0L
            @JvmField var ullTotalVirtual: Long = 0L
            @JvmField var ullAvailVirtual: Long = 0L
            @JvmField var ullAvailExtendedVirtual: Long = 0L

            init {
                dwLength = size()
            }
        }

        interface Kernel32Mem : StdCallLibrary {
            fun GlobalMemoryStatusEx(lpBuffer: MemoryStatusEx): Boolean

            companion object {
                val INSTANCE: Kernel32Mem = Native.load("kernel32", Kernel32Mem::class.java, W32APIOptions.DEFAULT_OPTIONS)
            }
        }

        fun totalPhysical(): Long? {
            val status = MemoryStatusEx()
            return if (Kernel32Mem.INSTANCE.GlobalMemoryStatusEx(status)) status.ullTotalPhys else null
        }

        @Suppress("unused")
        private fun unusedPointer(p: Pointer?): Boolean = p != null
    }
}
