// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Opt-in lightweight SFX player using Android [ToneGenerator]. Safe in headless/test environments. */
internal object NexScoreSfx {
    private const val TAG = "NexScoreSfx"

    fun playTone(enabled: Boolean, toneType: Int = ToneGenerator.TONE_PROP_ACK, durationMs: Int = 70) {
        if (!enabled) return
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 45)
            tg.startTone(toneType, durationMs)
            tg.release()
        }.onFailure { err ->
            Log.w(TAG, "SFX tone skipped: ${err.message}")
        }
    }

    fun playWin(enabled: Boolean) = playTone(enabled, ToneGenerator.TONE_PROP_BEEP2, 180)
    fun playClick(enabled: Boolean) = playTone(enabled, ToneGenerator.TONE_PROP_ACK, 40)
    fun playAlert(enabled: Boolean) = playTone(enabled, ToneGenerator.TONE_PROP_NACK, 120)
}

/** Exports a shareable PNG scorecard using Android Canvas/Bitmap and shares via FileProvider. */
internal fun exportAndShareScorecardPng(
    context: Context,
    title: String,
    lines: List<String>,
): String {
    val path = runCatching {
        val width = 720
        val height = (220 + lines.size * 44).coerceAtLeast(360)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.parseColor("#0A0F1E"))
        val headerPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#818CF8")
            textSize = 36f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val titlePaint = Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 30f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#CBD5E1")
            textSize = 24f
            isAntiAlias = true
        }
        canvas.drawText("NexScore", 40f, 64f, headerPaint)
        canvas.drawText(title, 40f, 112f, titlePaint)
        canvas.drawLine(
            40f, 134f, width - 40f, 134f,
            Paint().apply { color = android.graphics.Color.parseColor("#334155"); strokeWidth = 2f },
        )
        var y = 180f
        lines.forEach { line ->
            canvas.drawText(line.take(56), 40f, y, bodyPaint)
            y += 44f
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "nexscore_scorecard.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()
        file.absolutePath
    }.onFailure { err ->
        Log.w("NexScoreShare", "PNG export failed: ${err.message}")
    }.getOrNull() ?: return "Scorecard PNG export failed"

    val file = File(path)
    val shared = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share Scorecard").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { err ->
        Log.w("NexScoreShare", "Share intent failed: ${err.message}")
    }.isSuccess
    return if (shared) "Shared ${file.name}" else "Saved PNG: ${file.name}"
}

private data class ConfettiParticle(
    val xFrac: Float,
    val speed: Float,
    val drift: Float,
    val size: Float,
    val color: Color,
    val phase: Float,
)

/** Non-blocking Compose Canvas winner confetti celebration overlay. */
@Composable
internal fun WinnerConfettiOverlay(
    trigger: Int,
    modifier: Modifier = Modifier,
) {
    if (trigger <= 0) return
    val progress = remember(trigger) { Animatable(0f) }
    val particles = remember(trigger) {
        val rng = Random(trigger * 31L)
        val palette = listOf(
            NexScorePalette.Emerald,
            NexScorePalette.Amber,
            NexScorePalette.Cyan,
            NexScorePalette.Rose,
            NexScorePalette.Accent,
            Color.White,
        )
        List(54) {
            ConfettiParticle(
                xFrac = rng.nextFloat(),
                speed = 0.65f + rng.nextFloat() * 0.85f,
                drift = (rng.nextFloat() - 0.5f) * 90f,
                size = 8f + rng.nextFloat() * 8f,
                color = palette[rng.nextInt(palette.size)],
                phase = rng.nextFloat() * 6.28f,
            )
        }
    }
    LaunchedEffect(trigger) {
        progress.snapTo(0f)
        progress.animateTo(1f, animationSpec = tween(durationMillis = 2200, easing = LinearEasing))
    }
    if (progress.value >= 1f) return
    ComposeCanvas(modifier = modifier.fillMaxSize()) {
        val t = progress.value
        val alpha = (1f - t).coerceIn(0f, 1f)
        particles.forEach { p ->
            val x = p.xFrac * size.width + sin(t * 7f + p.phase) * p.drift
            val y = (t * p.speed) * size.height
            val w = p.size * (0.6f + 0.4f * cos(t * 10f + p.phase))
            drawRect(
                color = p.color.copy(alpha = alpha),
                topLeft = Offset(x, y),
                size = Size(w.coerceAtLeast(3f), p.size),
            )
        }
    }
}

/** Compact floating multiplayer room status strip shown inside active games when connected. */
@Composable
internal fun MultiplayerClientOverlay(
    room: NexScoreRoomState,
    isTv: Boolean,
    onPush: () -> Unit,
    onLeave: () -> Unit,
) {
    if (room.roomCode.isBlank()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NexScorePalette.SurfaceElevated.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Room ${room.roomCode} · ${room.status.name} · ${room.peers.size} peer(s) · v${room.remoteVersion}",
            color = NexScorePalette.Cyan,
            fontSize = if (isTv) 13.sp else 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NexScoreFocusButton("Sync", onPush, isTv = false, outlined = true)
            NexScoreFocusButton("Leave", onLeave, isTv = false, outlined = true)
        }
    }
}

/** In-App Rules Help dialog summarizing rules for the active or all games. */
@Composable
internal fun InAppRulesDialog(
    gameId: String?,
    onDismiss: () -> Unit,
) {
    val rules = remember(gameId) {
        listOf(
            "wizard" to "Wizard: Bid exact tricks each round. Standard exact = +20 + 10×tricks, miss = -10×diff. Forbidden-bid (Stichregel) disallows matching round count.",
            "qwixx" to "Qwixx: Cross left-to-right in 4 color rows. Need ≥5 crosses to lock rightmost cell. 4 misthrows (-5 each) or 2 locked rows end game.",
            "schafkopf" to "Schafkopf: 4-player Bavarian zero-sum payout tracker with Sauspiel, Wenz, Farbwenz, Geier, Solo, Tout, Sie, Ramsch, Stock & Bock.",
            "kniffel" to "Kniffel: Upper sum ≥63 grants +35 bonus. Additional Kniffels score +50 once base Kniffel holds 50.",
            "arschloch" to "Arschloch: Finish rank hierarchy (President..Bottom). Inter-round CARD_SWAP exchanges 2/1 best↔worst cards.",
            "darts" to "Darts X01: Start Straight/Double/Master, count down from 301/501/custom, finish Single/Double/Master Out. Going below 0 or 1 busts.",
            "phase10" to "Phase 10: Complete phases 1–10 while minimizing penalty points (lowest score wins ties/finish).",
            "romme" to "Rommé: Open first meld (default ≥40 pts). Hand-Rommé doubles opponent penalties. Lowest score wins.",
            "volleyball" to "Volleyball: DVV Bo5 (25/15, 2 TO), BVV 3×25, Beach Bo3 (21/15, 1 TO, auto switch every 7/5 pts). PDF & signature export.",
            "sudoku" to "Sudoku: Classic, Zen (no error highlight), Time Attack. Variants: 9×9, Diagonal-X, Hyper Windoku, 6×6. Co-op & Vs-Bots supported.",
            "generic" to "Generic: Flexible round-by-round or quick-delta counter supporting Highest or Lowest Wins and custom target scores.",
        ).let { all ->
            val key = gameId?.removeSuffix("_digital")?.removeSuffix("_beach").orEmpty()
            val match = all.filter { it.first == key }
            if (match.isNotEmpty()) match + all.filterNot { it.first == key } else all
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexScorePalette.SurfaceCard,
        title = { Text("Rules & Scoring Guide", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.height(340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rules, key = { it.first }) { (_, text) ->
                    Text("• $text", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                }
            }
        },
        confirmButton = { NexScoreFocusButton("Close", onDismiss) },
    )
}

/** JSON Backup Export/Import dialog with clipboard copy and safe UTF-8 restore. */
@Composable
internal fun BackupExportImportDialog(
    controller: NexScoreController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var jsonText by remember { mutableStateOf(controller.exportFullBackupJson()) }
    var feedback by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexScorePalette.SurfaceCard,
        title = { Text("JSON Backup Export / Import", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Copy backup JSON or paste exported JSON to restore.", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = { jsonText = it },
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    colors = nexScoreTextFieldColors(),
                )
                if (feedback.isNotBlank()) Text(feedback, color = NexScorePalette.Emerald, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton("Copy JSON", {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("nexscore_backup.json", jsonText))
                        feedback = "Copied to clipboard"
                    }, outlined = true)
                    NexScoreFocusButton("Import JSON", {
                        val ok = controller.importFullBackupJson(jsonText)
                        feedback = if (ok) "Backup imported!" else "Invalid backup JSON"
                    }, containerColor = NexScorePalette.Emerald)
                }
            }
        },
        confirmButton = { NexScoreFocusButton("Close", onDismiss) },
    )
}
