// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.sin

/** Opt-in lightweight JVM synthesized audio effects helper. */
object DesktopNexScoreSfx {
    private const val TAG = "DesktopNexScoreSfx"
    private const val SAMPLE_RATE = 44100f

    fun playTone(freqHz: Double, durationMs: Int, volume: Double = 0.25) {
        try {
            val samples = ((SAMPLE_RATE * durationMs) / 1000.0).toInt().coerceAtLeast(1)
            val buffer = ByteArray(samples)
            for (i in 0 until samples) {
                val angle = 2.0 * PI * i / (SAMPLE_RATE / freqHz)
                val envelope = (1.0 - (i.toDouble() / samples)).coerceIn(0.0, 1.0)
                buffer[i] = (sin(angle) * 127.0 * volume * envelope).toInt().toByte()
            }
            val fmt = AudioFormat(SAMPLE_RATE, 8, 1, true, false)
            val line = AudioSystem.getSourceDataLine(fmt)
            try {
                line.open(fmt, samples)
                line.start()
                line.write(buffer, 0, buffer.size)
                line.drain()
            } finally {
                line.close()
            }
        } catch (ex: Exception) {
            DesktopLog.d(TAG) { "Audio line unavailable (${ex.message}); using toolkit beep fallback" }
            try {
                if (!java.awt.GraphicsEnvironment.isHeadless()) Toolkit.getDefaultToolkit().beep()
            } catch (beepEx: Exception) {
                DesktopLog.w(TAG, beepEx) { "Toolkit beep fallback failed" }
            }
        }
    }

    fun playClick(enabled: Boolean) {
        if (!enabled) return
        playTone(660.0, 45, 0.16)
    }

    fun playWinFanfare(enabled: Boolean) {
        if (!enabled) return
        playTone(523.25, 90, 0.22)
        playTone(659.25, 90, 0.22)
        playTone(783.99, 150, 0.26)
    }

    fun playErrorBuzz(enabled: Boolean) {
        if (!enabled) return
        playTone(180.0, 120, 0.20)
    }
}

/** Cross-platform OS speech hook with safe timeout and explicit logging fallback. */
object DesktopNexScoreTts {
    private const val TAG = "DesktopNexScoreTts"

    fun speak(text: String, langCode: String = "en", enabled: Boolean = true): Boolean {
        val cleaned = text.replace("\"", "'").replace("\n", " ").trim().take(360)
        if (!enabled || cleaned.isEmpty()) return false
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val command = when {
            os.contains("win") -> listOf(
                "powershell",
                "-NoProfile",
                "-Command",
                "Add-Type -AssemblyName System.Speech; " +
                    "\$s = New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
                    "\$s.Speak('${cleaned.replace("'", "''")}')",
            )
            os.contains("mac") -> listOf("say", cleaned)
            else -> if (langCode.equals("de", ignoreCase = true)) {
                listOf("espeak", "-v", "de", cleaned)
            } else {
                listOf("espeak", "-v", "en", cleaned)
            }
        }
        return try {
            val proc = ProcessBuilder(command).redirectErrorStream(true).start()
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                DesktopLog.w(TAG) { "TTS command timed out for OS=$os" }
                false
            } else {
                val ok = proc.exitValue() == 0
                if (!ok) DesktopLog.w(TAG) { "TTS exited with code ${proc.exitValue()}" }
                ok
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "OS TTS unavailable on $os; speech skipped" }
            false
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
            DesktopLog.w(TAG, ex) { "OS TTS interrupted" }
            false
        }
    }
}

/** Renders a shareable ranked scorecard PNG using JVM AWT `BufferedImage` + `ImageIO`. */
object DesktopNexScoreScorecardExporter {
    private const val TAG = "DesktopNexScorePng"

    fun exportPng(
        outputDir: Path,
        title: String,
        subtitle: String,
        rankedScores: List<Pair<String, Int>>,
    ): Result<Path> = try {
        Files.createDirectories(outputDir)
        val width = 760
        val rowHeight = 44
        val height = (180 + rankedScores.size.coerceAtLeast(1) * rowHeight).coerceIn(260, 1200)
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = Color(15, 23, 42)
            g.fillRect(0, 0, width, height)
            g.color = Color(30, 41, 59)
            g.fillRoundRect(24, 24, width - 48, height - 48, 20, 20)
            g.color = Color(99, 102, 241)
            g.drawRoundRect(24, 24, width - 48, height - 48, 20, 20)

            g.color = Color(248, 250, 252)
            g.font = Font("SansSerif", Font.BOLD, 28)
            g.drawString(title, 52, 74)
            g.color = Color(148, 163, 184)
            g.font = Font("SansSerif", Font.PLAIN, 14)
            g.drawString(subtitle, 52, 100)

            rankedScores.forEachIndexed { idx, (name, score) ->
                val y = 148 + idx * rowHeight
                g.color = if (idx == 0) Color(51, 65, 85) else Color(38, 49, 68)
                g.fillRoundRect(48, y - 26, width - 96, 36, 10, 10)
                g.color = if (idx == 0) Color(250, 204, 21) else Color(226, 232, 240)
                g.font = Font("SansSerif", Font.BOLD, 16)
                g.drawString("${idx + 1}. $name", 64, y - 2)
                val scoreText = score.toString()
                val sw = g.fontMetrics.stringWidth(scoreText)
                g.drawString(scoreText, width - 64 - sw, y - 2)
            }

            g.color = Color(100, 116, 139)
            g.font = Font("SansSerif", Font.PLAIN, 12)
            g.drawString("NexScore Desktop · ${Instant.now().toString().take(16).replace('T', ' ')} UTC", 52, height - 40)
        } finally {
            g.dispose()
        }
        val safeTitle = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "scorecard" }
        val outFile = outputDir.resolve("scorecard-$safeTitle-${System.currentTimeMillis()}.png")
        ImageIO.write(img, "PNG", outFile.toFile())
        Result.success(outFile)
    } catch (ex: IOException) {
        DesktopLog.w(TAG, ex) { "Scorecard PNG export failed" }
        Result.failure(ex)
    }
}

/** Concise in-app rules help descriptions for all NexScore games. */
object DesktopNexScoreRules {
    private val RULES: Map<String, String> = mapOf(
        "wizard" to "Predict exact tricks per round. Standard: +20 + 10/trick exact, -10/diff miss. Optional forbidden-bid rule (Stichregel) stops total bids matching round size. Anniversary adds Dragon (+10) / Fairy (-10).",
        "qwixx" to "Cross numbers left-to-right on four colored rows. Lock a row with 5+ crosses by crossing the far end. Misthrows cost -5; game ends on 4 misthrows or 2 locked rows.",
        "schafkopf" to "4-player Bavarian trick-taking. Zero-sum cent ledger with Sauspiel, Wenz, Solo, Ramsch, Schneider, Schwarz, Laufende, Bock rounds, Stock pot, and Muss-Spiel marker.",
        "kniffel" to "Fill 13 dice categories. Upper sum >= 63 awards +35 bonus. Extra Kniffels grant +50 bonus each.",
        "arschloch" to "Shed matching rank sets to beat the pile. Finishing ranks trigger card swaps (2 between President/Arschloch, 1 between Vices).",
        "darts" to "X01 countdown (301/501). Supports Straight/Double/Master-In and Single/Double/Master-Out. Lowest remaining score wins.",
        "phase10" to "Complete 10 sequential phases while minimizing leftover penalty points. Supports Original, Masters, Level Up, Duel, and Custom phases.",
        "romme" to "Meld sets/runs and minimize leftover hand penalty points. Hand-Romme doubles opponent penalties. Lowest score wins.",
        "volleyball" to "DVV Bo5 (25/25/25/25/15), BVV 3x25, or Beach Bo3 (21/21/15) with side-switch prompts, timeouts, 14 hand signals, signatures, and offline PDF fallback.",
        "volleyball_beach" to "Beach Volleyball Bo3 (21/21/15). Side switch every 7 points (every 5 in deciding set). 1 timeout per team per set.",
        "sudoku" to "Fill grid with unique digits per row, column, and box. Diagonal X adds main diagonals; Hyper Windoku adds 4 shaded windows. Supports Classic, Zen, Time Attack, Daily, Campaign, Custom, and Co-op/Vs-Bots.",
        "sipdeck" to "Adult social card deck (18+ gated). Includes Hydration breaks, active Virus tracking with Cure action, and manual +/- sip counters.",
        "buzztap" to "Adult reaction & dare deck (18+ gated) with configurable intensity and 2-player-safe mode.",
        "wayquest" to "Conversation & road-trip prompt deck with winner tracking and optional OS Text-to-Speech readout.",
        "factquest" to "Curated trivia & weird-facts deck with explanations and source links.",
    )

    fun rulesFor(gameId: String): String =
        RULES[gameId.lowercase()]
            ?: RULES[gameId.lowercase().removeSuffix("_digital")]
            ?: "Track rounds and scores with full undo/redo, auto-save, Hub sync, and shareable PNG scorecards."
}
