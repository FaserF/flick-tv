package de.faserf.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopDownloadsTest {
    private val dir = Files.createTempDirectory("shl-downloads")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun resolvesSupportAndTempDirectories() {
        val downloads = DesktopDownloads(supportDirectory = dir.toString())
        assertEquals(dir.toString(), downloads.baseDirectoryPath(BaseDirectory.APPLICATION_SUPPORT))
        assertEquals(File(dir.toFile(), "download_tasks").path, downloads.tempDirectory)
    }

    @Test
    fun probesCapacityFromNearestExistingAncestor() {
        val downloads = DesktopDownloads(supportDirectory = dir.toString())
        val capacity = assertNotNull(downloads.capacity(dir.resolve("Movies").resolve("Title (2025)").toString()))
        assertTrue(capacity.total > 0L)
        assertTrue(capacity.available in 1L..capacity.total)
        assertTrue(downloads.hasSpaceFor(dir.toString(), requiredBytes = 1024L, reserveBytes = 0L))
    }

    @Test
    fun platformFacadeCreatesDirectories() {
        val root = dir.resolve("nested")
        val facade = DesktopPlatformDownloads(supportDirectory = root.toString())
        facade.ensureDirectories()
        assertTrue(Files.isDirectory(root))
        assertTrue(Files.isDirectory(root.resolve("download_tasks")))
    }
}
