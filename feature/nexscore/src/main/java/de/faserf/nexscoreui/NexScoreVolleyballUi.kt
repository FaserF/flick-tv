// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballMatchReport
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import java.io.File
import java.io.FileOutputStream

/**
 * Full Volleyball scoreboard (Indoor DVV Bo5, BVV 3x25, Beach Bo3) with:
 * team-name editing, +1/-1 buttons, set history strip, side-switch alert,
 * 14 referee hand signals, Canvas + TV D-Pad typed-name signatures,
 * and `PdfDocument` vector-signature export with safe `FileProvider` sharing.
 */
@Composable
internal fun VolleyballScoreboardView(
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val vb = state.volleyball
    val curSet = vb.currentSet
    var showSignals by remember { mutableStateOf(false) }
    var showSignatures by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMeta by remember { mutableStateOf(false) }
    var pdfMessage by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = "Volleyball · ${vb.ruleSet.name}",
            subtitle = "Set ${vb.currentSetIndex + 1} (${vb.setsWonA}:${vb.setsWonB}) · Side A: ${vb.teamASide.name}",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_undo), controller::volleyballUndo, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_redo), controller::volleyballRedo, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_save_session), {
                        controller.recordSession(
                            if (vb.ruleSet == VolleyballRuleSet.BEACH) "volleyball_beach" else "volleyball",
                            mapOf(vb.teamAName to vb.setsWonA, vb.teamBName to vb.setsWonB),
                        )
                    }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                }
            },
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(VolleyballRuleSet.entries) { rs ->
                NexScoreFocusButton(rs.name, { controller.setupVolleyball(rs, vb.teamAName, vb.teamBName) }, isTv = isTv, outlined = vb.ruleSet != rs)
            }
            item { NexScoreFocusButton("Rename Teams", { showRename = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton("Match Info", { showMeta = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_vb_signals), { showSignals = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_vb_signatures), { showSignatures = true }, isTv = isTv, outlined = true) }
            item {
                NexScoreFocusButton(stringResource(R.string.nexscore_vb_export_pdf), {
                    val report = controller.buildVolleyballReport()
                    val result = exportAndShareVolleyballPdf(context, report)
                    pdfMessage = result
                    if (state.volleyballMetadata.syncPdfToHub) {
                        controller.syncClient.uploadVolleyballPdfReport(report, state.volleyballMetadata) { res ->
                            pdfMessage = res.fold(
                                { bytes -> "Hub PDF synced (${bytes.size} bytes)" },
                                { err -> "Hub PDF failed: ${err.message}" },
                            )
                        }
                    }
                }, isTv = isTv, containerColor = NexScorePalette.Emerald)
            }
        }
        if (vb.sets.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(vb.sets.size) { idx ->
                    val s = vb.sets[idx]
                    val col = if (s.isFinished) NexScorePalette.Emerald else NexScorePalette.Cyan
                    NexScoreBadge("S${idx + 1}: ${s.scoreA}:${s.scoreB}${if (s.isFinished) " ✓" else ""}", col)
                }
            }
        }
        if (vb.pendingSideSwitch) {
            Row(
                modifier = Modifier.fillMaxWidth().background(NexScorePalette.Amber.copy(alpha = 0.22f)).padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🔄 ${stringResource(R.string.nexscore_vb_side_switch)}", color = NexScorePalette.Amber, fontWeight = FontWeight.ExtraBold, fontSize = if (isTv) 20.sp else 15.sp)
                NexScoreFocusButton(stringResource(R.string.nexscore_vb_confirm_switch), controller::volleyballConfirmSwitch, isTv = isTv, containerColor = NexScorePalette.Amber)
            }
        }
        if (pdfMessage.isNotBlank()) {
            Text(pdfMessage, color = NexScorePalette.Emerald, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(if (isTv) 28.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VolleyballTeamPanel(
                name = vb.teamAName, score = curSet.scoreA, timeouts = curSet.timeoutsTakenA, maxTimeouts = vb.rules.timeoutsPerSet,
                isServing = vb.server == VolleyballScoreEngine.TEAM_A, accent = NexScorePalette.Cyan, isTv = isTv, modifier = Modifier.weight(1f),
                onAdd = { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_A) },
                onRemove = { controller.volleyballRemovePoint(VolleyballScoreEngine.TEAM_A) },
                onTimeout = { controller.volleyballTimeout(VolleyballScoreEngine.TEAM_A) },
            )
            VolleyballTeamPanel(
                name = vb.teamBName, score = curSet.scoreB, timeouts = curSet.timeoutsTakenB, maxTimeouts = vb.rules.timeoutsPerSet,
                isServing = vb.server == VolleyballScoreEngine.TEAM_B, accent = NexScorePalette.Rose, isTv = isTv, modifier = Modifier.weight(1f),
                onAdd = { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_B) },
                onRemove = { controller.volleyballRemovePoint(VolleyballScoreEngine.TEAM_B) },
                onTimeout = { controller.volleyballTimeout(VolleyballScoreEngine.TEAM_B) },
            )
        }
    }

    if (showRename) {
        var nameA by remember(vb.teamAName) { mutableStateOf(vb.teamAName) }
        var nameB by remember(vb.teamBName) { mutableStateOf(vb.teamBName) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Rename Teams", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = nameA, onValueChange = { nameA = it }, label = { Text("Team A") }, singleLine = true, colors = nexScoreTextFieldColors())
                    OutlinedTextField(value = nameB, onValueChange = { nameB = it }, label = { Text("Team B") }, singleLine = true, colors = nexScoreTextFieldColors())
                }
            },
            confirmButton = { NexScoreFocusButton("Save", { controller.renameVolleyballTeams(nameA, nameB); showRename = false }) },
            dismissButton = { NexScoreFocusButton("Cancel", { showRename = false }, outlined = true) },
        )
    }
    if (showMeta) {
        val m = state.volleyballMetadata
        var comp by remember(m.competition) { mutableStateOf(m.competition) }
        var venue by remember(m.venue) { mutableStateOf(m.venue) }
        var referee by remember(m.referee) { mutableStateOf(m.referee) }
        var syncHub by remember(m.syncPdfToHub) { mutableStateOf(m.syncPdfToHub) }
        AlertDialog(
            onDismissRequest = { showMeta = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Match Metadata", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = comp, onValueChange = { comp = it }, label = { Text("Competition") }, singleLine = true, colors = nexScoreTextFieldColors())
                    OutlinedTextField(value = venue, onValueChange = { venue = it }, label = { Text("Venue") }, singleLine = true, colors = nexScoreTextFieldColors())
                    OutlinedTextField(value = referee, onValueChange = { referee = it }, label = { Text("Referee") }, singleLine = true, colors = nexScoreTextFieldColors())
                    NexScoreFocusButton(if (syncHub) "Sync PDF to Hub ON" else "Sync PDF to Hub OFF", { syncHub = !syncHub }, outlined = !syncHub)
                }
            },
            confirmButton = {
                NexScoreFocusButton("Save", {
                    controller.updateVolleyballMetadata(VolleyballMatchMetadata(comp, venue, referee, syncHub))
                    showMeta = false
                })
            },
            dismissButton = { NexScoreFocusButton("Cancel", { showMeta = false }, outlined = true) },
        )
    }
    if (showSignals) {
        AlertDialog(
            onDismissRequest = { showSignals = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("14 Referee Hand Signals", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.height(360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(VolleyballScoreEngine.HAND_SIGNALS, key = { it.id }) { sig ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(sig.emoji, fontSize = 22.sp)
                            Column {
                                Text(sig.title, color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(sig.description, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { NexScoreFocusButton("Close", { showSignals = false }) },
        )
    }
    if (showSignatures) {
        VolleyballSignatureDialog(
            isTv = isTv,
            onSave = { role, name, pts ->
                controller.saveVolleyballSignature(SignaturePath(role, name, pts))
                showSignatures = false
            },
            onDismiss = { showSignatures = false },
        )
    }
}

@Composable
private fun VolleyballTeamPanel(
    name: String,
    score: Int,
    timeouts: Int,
    maxTimeouts: Int,
    isServing: Boolean,
    accent: Color,
    isTv: Boolean,
    modifier: Modifier,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onTimeout: () -> Unit,
) {
    NexScorePanel(modifier = modifier.fillMaxSize(), isTv = isTv, accentColor = accent) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 26.sp else 18.sp, fontWeight = FontWeight.Bold)
            if (isServing) NexScoreBadge("SERVE", NexScorePalette.Emerald)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("$score", color = accent, fontSize = if (isTv) 96.sp else 64.sp, fontWeight = FontWeight.ExtraBold)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("-1", onRemove, isTv = isTv, outlined = true, enabled = score > 0)
                NexScoreFocusButton("+1 Point", onAdd, isTv = isTv, containerColor = accent)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TO: $timeouts/$maxTimeouts", color = NexScorePalette.TextSecondary, fontSize = if (isTv) 15.sp else 12.sp)
                NexScoreFocusButton("TO", onTimeout, isTv = isTv, outlined = true, enabled = timeouts < maxTimeouts)
            }
        }
    }
}

@Composable
private fun VolleyballSignatureDialog(
    isTv: Boolean,
    onSave: (String, String, List<SignaturePoint>) -> Unit,
    onDismiss: () -> Unit,
) {
    val points = remember { mutableStateListOf<SignaturePoint>() }
    var role by remember { mutableStateOf("Captain A") }
    var typedName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexScorePalette.SurfaceCard,
        title = { Text("Match Report Signature ($role)", color = NexScorePalette.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Captain A", "Captain B", "Referee").forEach { r ->
                        NexScoreFocusButton(r, { role = r }, outlined = role != r)
                    }
                }
                OutlinedTextField(
                    value = typedName,
                    onValueChange = { typedName = it },
                    label = { Text(if (isTv) "Typed name (TV D-Pad fallback)" else "Signer name (optional if drawn)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = nexScoreTextFieldColors(),
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .background(Color.White, RoundedCornerShape(10.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { off -> points.add(SignaturePoint(off.x, off.y, isStrokeStart = true)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    points.add(SignaturePoint(change.position.x, change.position.y, isStrokeStart = false))
                                },
                            )
                        },
                ) {
                    val path = Path()
                    points.forEach { pt ->
                        if (pt.isStrokeStart) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                    }
                    drawPath(path, color = Color(0xFF0F172A), style = Stroke(width = 4f))
                }
                NexScoreFocusButton("Clear Pad", { points.clear() }, outlined = true)
            }
        },
        confirmButton = {
            NexScoreFocusButton("Save", {
                val resolvedName = typedName.trim().ifBlank { role }
                val finalPoints = if (points.isNotEmpty()) {
                    points.toList()
                } else {
                    // Deterministic TV typed-name signature mark so report.isSigned stays true.
                    listOf(SignaturePoint(4f, 40f, true), SignaturePoint(120f, 36f))
                }
                onSave(role, resolvedName, finalPoints)
            })
        },
        dismissButton = { NexScoreFocusButton("Cancel", onDismiss, outlined = true) },
    )
}

internal fun exportVolleyballPdf(context: Context, report: VolleyballMatchReport): String? = runCatching {
    val doc = PdfDocument()
    val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    val canvas = page.canvas
    val paint = Paint().apply { textSize = 14f; isAntiAlias = true; color = android.graphics.Color.BLACK }
    var y = 60f
    canvas.drawText("NexScore Volleyball Match Report", 48f, y, Paint(paint).apply { textSize = 20f; isFakeBoldText = true })
    y += 36f
    report.summaryText.lines().forEach { line ->
        canvas.drawText(line, 48f, y, paint)
        y += 22f
    }
    if (report.signatures.isNotEmpty()) {
        y += 24f
        canvas.drawText("Signatures:", 48f, y, Paint(paint).apply { textSize = 16f; isFakeBoldText = true })
        y += 18f
        val strokePaint = Paint().apply {
            color = android.graphics.Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            isAntiAlias = true
        }
        report.signatures.forEach { sig ->
            canvas.drawText("${sig.signerRole}: ${sig.signerName}", 48f, y + 16f, paint)
            if (sig.points.size >= 2) {
                val maxX = sig.points.maxOf { it.x }.coerceAtLeast(1f)
                val maxY = sig.points.maxOf { it.y }.coerceAtLeast(1f)
                val scaleX = 200f / maxX
                val scaleY = 48f / maxY
                val path = android.graphics.Path()
                sig.points.forEachIndexed { idx, pt ->
                    val px = 220f + pt.x * scaleX
                    val py = y + pt.y * scaleY
                    if (idx == 0 || pt.isStrokeStart) path.moveTo(px, py) else path.lineTo(px, py)
                }
                canvas.drawPath(path, strokePaint)
            }
            canvas.drawLine(220f, y + 52f, 440f, y + 52f, Paint().apply { color = android.graphics.Color.GRAY; strokeWidth = 1f })
            y += 72f
        }
    }
    doc.finishPage(page)
    val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
    val outFile = File(updatesDir, "nexscore_volleyball_report.pdf")
    FileOutputStream(outFile).use { doc.writeTo(it) }
    doc.close()
    outFile.absolutePath
}.getOrNull()

private fun exportAndShareVolleyballPdf(context: Context, report: VolleyballMatchReport): String {
    val path = exportVolleyballPdf(context, report) ?: return "PDF export failed"
    val file = File(path)
    val shared = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share Volleyball Report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    return if (shared) "PDF shared: ${file.name}" else "PDF saved: $path"
}
