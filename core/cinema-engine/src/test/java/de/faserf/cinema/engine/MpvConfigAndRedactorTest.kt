// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.MpvConfigValidator
import de.faserf.cinema.engine.mpv.MpvRedactor
import de.faserf.cinema.engine.mpv.MpvSubtitleFontStore
import de.faserf.cinema.engine.mpv.MpvTrackAndAudioOps
import de.faserf.cinema.engine.mpv.MpvUserConfig
import de.faserf.cinema.engine.mpv.OpenFailureLog
import de.faserf.cinema.engine.mpv.SubtitleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MpvConfigAndRedactorTest {

    @Test
    fun `redacts query tokens headers bearer passwords basic auth and private ips`() {
        val raw = buildString {
            append("https://user:secretpass@media.example.com/v")
            append("?api_key=abc123&X-Emby-Token=xyz789&token=tok42&sig=deadbeef&key=k99&auth=a77")
            append(" from 100.64.0.5 192.168.1.44 10.0.0.9 fd12:3456:789a::1")
            append(" Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig")
            append(" password=hunter2")
        }
        val clean = MpvRedactor.redact(raw)
        listOf(
            "abc123",
            "xyz789",
            "tok42",
            "deadbeef",
            "k99",
            "a77",
            "secretpass",
            "100.64.0.5",
            "192.168.1.44",
            "10.0.0.9",
            "fd12:3456:789a::1",
            "eyJhbGciOiJIUzI1NiJ9",
            "hunter2",
        ).forEach { secret ->
            assertFalse("Expected '$secret' to be redacted in: $clean", clean.contains(secret))
        }
        assertTrue(clean.contains("<redacted>"))
        assertTrue(clean.contains("<private-ip>"))
    }

    @Test
    fun `redacts header maps standalone bearer tokens and diagnostic entries`() {
        val headers = MpvRedactor.redactHeaders(
            mapOf(
                "Authorization" to "Bearer secret-jwt-token",
                "X-Emby-Token" to "emby-secret",
                "User-Agent" to "Cinema/1.0 (10.20.30.40)",
            ),
        )
        assertEquals("<redacted>", headers["Authorization"])
        assertEquals("<redacted>", headers["X-Emby-Token"])
        assertEquals("Cinema/1.0 (<private-ip>)", headers["User-Agent"])

        val diag = MpvRedactor.redactDiagnostics(
            mapOf(
                "access_token" to "tok-123",
                "endpoint" to "https://192.168.50.10:8096/stream?api_key=mykey",
                "note" to "Bearer standalone9999",
            ),
        )
        assertEquals("<redacted>", diag["access_token"])
        assertFalse(diag["endpoint"].orEmpty().contains("192.168.50.10"))
        assertFalse(diag["endpoint"].orEmpty().contains("mykey"))
        assertFalse(diag["note"].orEmpty().contains("standalone9999"))
    }

    @Test
    fun `open failure log keeps newest first bounded redacts uri and formats report`() {
        val log = OpenFailureLog(maxEntries = 2)
        log.record("https://a.example/s?token=t1", "err1", vo = "gpu", hwdec = "mediacodec", nowMs = 10L, errorCode = -13)
        log.record("https://b.example/s?sig=s2", "err2", vo = "gpu", hwdec = "mediacodec", nowMs = 20L, errorCode = -15)
        log.record(
            url = "https://192.168.1.99/v?api_key=secret3",
            reason = "vo init failed Bearer abcdef1234",
            vo = "gpu-next",
            hwdec = "mediacodec-copy",
            nowMs = 30L,
            errorCode = -15,
            codec = "hevc",
        )
        val snap = log.snapshot()
        assertEquals(2, snap.size)
        assertEquals(2, log.size())
        assertEquals(-15, snap[0].errorCode)
        assertEquals("gpu-next", snap[0].vo)
        assertEquals("mediacodec-copy", snap[0].hwdec)
        assertEquals("hevc", snap[0].codec)
        assertEquals(30L, snap[0].timestampMs)
        assertFalse(snap[0].urlRedacted.contains("secret3"))
        assertFalse(snap[0].urlRedacted.contains("192.168.1.99"))
        assertFalse(snap[0].reason.contains("abcdef1234"))

        val report = log.formatReport()
        assertTrue(report.contains("OpenFailureLog (2 recent):"))
        assertTrue(report.contains("code=-15"))
        assertTrue(report.contains("codec=hevc"))
        assertFalse(report.contains("secret3"))

        log.clear()
        assertEquals(0, log.size())
        assertEquals("OpenFailureLog: (none)", log.formatReport())
    }

    @Test
    fun `validator rejects shell and script exec directives while preserving safe av options`() {
        val raw = """
            # User audio & video tuning
            hwdec=auto-copy
            deband=yes
            scale=ewa_lanczos
            audio-pitch-correction=yes
            vo=gpu-next
            script=/data/local/tmp/evil.lua
            scripts-append=/tmp/pwn.js
            script-opts=osc-layout=box
            cplugins=/tmp/libevil.so
            run=/system/bin/sh -c id
            subprocess=whoami
            include=/etc/passwd
            input-ipc-server=/tmp/mpv.sock
            ytdl-path=/tmp/fake-ytdlp
            ytdl-raw-options=exec=id
            log-file=/sdcard/leak.log
            stream-record=/sdcard/dump.ts
            sub-font=$(id)
            af=lavfi=[dynaudnorm=f=150:g=15]
        """.trimIndent()

        val res = MpvConfigValidator.validate(raw)
        assertFalse(res.isValid)
        assertEquals(14, res.skippedCount)

        // Safe audio/video lines are preserved verbatim
        assertEquals("auto-copy", res.config["hwdec"])
        assertEquals("yes", res.config["deband"])
        assertEquals("ewa_lanczos", res.config["scale"])
        assertEquals("yes", res.config["audio-pitch-correction"])
        assertEquals("lavfi=[dynaudnorm=f=150:g=15]", res.config["af"])

        // Dangerous directives & app-owned keys are absent
        listOf(
            "vo",
            "script",
            "scripts-append",
            "script-opts",
            "cplugins",
            "run",
            "subprocess",
            "include",
            "input-ipc-server",
            "ytdl-path",
            "ytdl-raw-options",
            "log-file",
            "stream-record",
            "sub-font",
        ).forEach { blocked ->
            assertNull("Expected '$blocked' to be rejected", res.config[blocked])
        }
    }

    @Test
    fun `validator saves and reloads sanitized utf8 mpv conf file`() {
        val tmpDir = Files.createTempDirectory("mpv-conf-test").toFile()
        try {
            val confFile = File(tmpDir, "nested/mpv.conf")
            val saveRes = MpvConfigValidator.saveConfig(
                file = confFile,
                rawText = "deband=yes\nscript=/tmp/bad.lua\nvolume=85\n",
            )
            assertFalse(saveRes.isValid)
            assertEquals(1, saveRes.skippedCount)
            assertTrue(confFile.isFile)

            val savedText = confFile.readText(Charsets.UTF_8)
            assertTrue(savedText.contains("deband=yes"))
            assertTrue(savedText.contains("volume=85"))
            assertFalse(savedText.contains("script"))

            val reloaded = MpvConfigValidator.loadConfig(confFile)
            assertTrue(reloaded.isValid)
            assertEquals("yes", reloaded.config["deband"])
            assertEquals("85", reloaded.config["volume"])
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `subtitle font store imports ttf and otf syncs into sub-fonts-dir and blocks unsafe files`() {
        val tmpRoot = Files.createTempDirectory("mpv-fonts-test").toFile()
        try {
            val userDir = File(tmpRoot, "user-fonts")
            val subFontsDir = File(tmpRoot, "sub-fonts-dir")
            val store = MpvSubtitleFontStore(userDir)

            val ttf = store.importFont("../CustomSans.ttf", byteArrayOf(0, 1, 0, 0, 5, 6)).getOrThrow()
            assertEquals("CustomSans.ttf", ttf.name)

            val externalOtf = File(tmpRoot, "MyCinema.otf").apply {
                writeBytes(byteArrayOf(0x4F, 0x54, 0x54, 0x4F, 1, 2))
            }
            val otf = store.importFontFile(externalOtf).getOrThrow()
            assertEquals("MyCinema.otf", otf.name)

            assertEquals(listOf("CustomSans.ttf", "MyCinema.otf"), store.listFonts().map(File::getName))
            assertTrue(store.importFont("bad.exe", byteArrayOf(1, 2)).isFailure)
            assertTrue(store.importFont("empty.ttf", byteArrayOf()).isFailure)
            assertTrue(store.importFont("..evil.ttf", byteArrayOf(1, 2)).isFailure)

            val syncedCount = store.syncInto(subFontsDir)
            assertEquals(2, syncedCount)
            assertTrue(File(subFontsDir, "CustomSans.ttf").isFile)
            assertTrue(File(subFontsDir, "MyCinema.otf").isFile)

            assertFalse(store.deleteFont("../CustomSans.ttf"))
            assertTrue(store.deleteFont("CustomSans.ttf"))
            assertEquals(listOf("MyCinema.otf"), store.listFonts().map(File::getName))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `track and audio ops compute audio filter graph subtitle style and lift`() {
        assertEquals("", MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = false, centerChannelBoostDb = 0.0))
        assertEquals(
            "lavfi=[dynaudnorm=f=150:g=15]",
            MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = true, centerChannelBoostDb = 0.0),
        )
        val combined = MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = true, centerChannelBoostDb = 6.0)
        assertTrue(combined.startsWith("lavfi=[pan=stereo|"))
        assertTrue(combined.endsWith(",dynaudnorm=f=150:g=15]"))

        val props = MpvTrackAndAudioOps.subtitleStyleProperties(
            SubtitleStyle(font = "CustomSans", fontSize = 48, bold = true, overrideAssStyles = true, scale = 5.0),
        )
        assertEquals("CustomSans", props["sub-font"])
        assertEquals("48", props["sub-font-size"])
        assertEquals("yes", props["sub-bold"])
        assertEquals("force", props["sub-ass-override"])
        assertEquals("3.0", props["sub-scale"])
        assertEquals(75, MpvTrackAndAudioOps.subtitleLiftPosition(0.25))
        assertEquals(50, MpvTrackAndAudioOps.subtitleLiftPosition(0.9))
    }

    @Test
    fun `user config rejects dangerous stream schemes`() {
        val cfg = MpvUserConfig.of("glsl-shaders=pipe:///tmp/cmd\nvolume=90\n")
        assertNull(cfg["glsl-shaders"])
        assertEquals("90", cfg["volume"])
        assertEquals(1, cfg.skipped.size)
    }
}
