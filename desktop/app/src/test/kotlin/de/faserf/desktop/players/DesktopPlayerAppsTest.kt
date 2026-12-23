package de.faserf.desktop.players

import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPlayerAppsTest {
    private class FakeSystem(
        override val platform: ExternalPlayerPlatform,
        private val programs: Set<String> = emptySet(),
        private val schemes: Set<String> = emptySet(),
    ) : DesktopSystem {
        val actions = mutableListOf<String>()
        override val environment: Map<String, String> = emptyMap()
        override suspend fun commandExists(command: String): Boolean = command in programs
        override suspend fun fileExists(path: String): Boolean = path in programs
        override fun handles(scheme: String): Boolean = scheme in schemes
        override fun start(command: List<String>): Boolean = (command.first() in programs).also {
            if (it) actions += "start ${command.joinToString(" ")}"
        }
        override fun open(url: String): Boolean = true.also { actions += "open $url" }
    }

    private val url = "http://srv.local/stream.mkv?token=redacted"

    private fun launch(
        system: FakeSystem,
        id: String,
        observed: MutableList<Pair<ExternalPlayerAttempt?, ExternalLaunchStatus>> = mutableListOf(),
    ): ExternalLaunchStatus {
        val apps = DesktopPlayerApps(system) { started, status -> observed += started to status }
        val attempts = KnownDesktopPlayer.findById(id)!!.attempts(
            system.platform,
            url,
            mapOf("ProgramFiles" to "C:\\Program Files"),
        )
        return runBlocking { apps.launch(ExternalPlayerLaunch(url, attempts)) {} }
    }

    @Test
    fun windowsVlcStartsFromProgramFiles() {
        val system = FakeSystem(ExternalPlayerPlatform.WINDOWS, programs = setOf("C:\\Program Files\\VideoLAN\\VLC\\vlc.exe"))
        val observed = mutableListOf<Pair<ExternalPlayerAttempt?, ExternalLaunchStatus>>()
        assertEquals(ExternalLaunchStatus.LAUNCHED, launch(system, "vlc", observed))
        assertEquals(listOf("start C:\\Program Files\\VideoLAN\\VLC\\vlc.exe $url"), system.actions)
        assertEquals(ExternalLaunchStatus.LAUNCHED, observed.single().second)
    }

    @Test
    fun potPlayerPrefersSchemeHandlerElseExecutable() {
        val handler = FakeSystem(ExternalPlayerPlatform.WINDOWS, schemes = setOf("potplayer"))
        assertEquals(ExternalLaunchStatus.LAUNCHED, launch(handler, "potplayer"))
        assertEquals(listOf("open potplayer://$url"), handler.actions)

        val binary = FakeSystem(ExternalPlayerPlatform.WINDOWS, programs = setOf("PotPlayerMini64"))
        assertEquals(ExternalLaunchStatus.LAUNCHED, launch(binary, "potplayer"))
        assertEquals(listOf("start PotPlayerMini64 $url"), binary.actions)
    }

    @Test
    fun missingPlayerReportsNotInstalledAndSystemDefaultOpensUrl() {
        val linux = FakeSystem(ExternalPlayerPlatform.LINUX)
        assertEquals(ExternalLaunchStatus.NOT_INSTALLED, launch(linux, "mpv"))
        assertEquals(ExternalLaunchStatus.LAUNCHED, launch(linux, "system_default"))
        assertEquals(listOf("open $url"), linux.actions)
    }

    @Test
    fun windowsQuotingAndBatchDetectionProtectArguments() {
        assertEquals("plain", windowsArgument("plain"))
        assertEquals("\"a b\\\"c\\\\\"", windowsArgument("a b\"c\\"))
        assertTrue(DesktopSystem.isBatchFile("C:\\tools\\play.bat"))
        assertTrue(DesktopSystem.isBatchFile("C:\\tools\\play.cmd. "))
        assertFalse(DesktopSystem.isBatchFile("C:\\tools\\mpv.exe"))
    }

    @Test
    fun hungProbeTimesOutAndIsTerminated() {
        val hang = if (System.getProperty("os.name").startsWith("Windows")) {
            listOf("ping", "-n", "60", "127.0.0.1")
        } else {
            listOf("sleep", "60")
        }
        val started = System.nanoTime()
        assertNull(probe(hang, timeoutSeconds = 1))
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5))
    }
}
