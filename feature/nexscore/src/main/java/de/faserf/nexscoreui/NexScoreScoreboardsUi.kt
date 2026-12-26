// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.scoreboards.ArschlochScoreEngine
import de.faserf.nexscore.scoreboards.DartRound
import de.faserf.nexscore.scoreboards.KniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.SchafkopfRound
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.scoreboards.WizardRound
import java.io.File
import java.io.FileOutputStream

/**
 * Interactive UI for all 11 scoreboard entries including Volleyball (DVV Bo5, BVV 3x25, Beach Bo3)
 * with side-switch alert, 14 referee hand-signals sheet, Canvas captain/referee signatures,
 * and Android `PdfDocument` match report export.
 */
@Composable
internal fun NexScoreScoreboardScreen(
    gameId: String,
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    if (gameId == "volleyball" || gameId == "volleyball_beach") {
        VolleyballScoreboardView(controller, state, isTv, onBack)
        return
    }
    val ids = controller.activePlayerIds().ifEmpty { listOf("p1", "p2") }
    var lastStatus by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.replace('_', ' ').uppercase(),
            subtitle = "Scoreboard · ${ids.size} players",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_undo), {
                        when (gameId) {
                            "wizard" -> controller.wizardEngine.undo()
                            "qwixx" -> controller.qwixxEngine.undo()
                            "schafkopf" -> controller.schafkopfEngine.undo()
                            "kniffel" -> controller.kniffelEngine.undo()
                            "arschloch" -> controller.arschlochEngine.undo()
                            "darts" -> controller.dartsEngine.undo()
                            "phase10" -> controller.phase10Engine.undo()
                            "romme" -> controller.rommeEngine.undo()
                            else -> controller.genericEngine.undo()
                        }
                        controller.bumpScoreboard()
                    }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_save_session), {
                        val map = currentScoreMap(gameId, controller, ids)
                        controller.recordSession(gameId, map)
                        lastStatus = "Saved!"
                    }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                }
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (lastStatus.isNotBlank()) {
                item { NexScoreBadge(lastStatus, NexScorePalette.Emerald) }
            }
            val scoreMap = currentScoreMap(gameId, controller, ids)
            items(ids, key = { it }) { pid ->
                val name = controller.playerName(pid)
                val score = scoreMap[pid] ?: 0
                NexScoreFocusCard(onClick = {}, isTv = isTv, accentColor = NexScorePalette.Accent) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(name, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp, fontWeight = FontWeight.Bold)
                            if (gameId == "darts") {
                                val checkout = controller.dartsEngine.checkoutSuggestionFor(pid)?.joinToString(" ") ?: "No checkout"
                                Text("Checkout: $checkout", color = NexScorePalette.Amber, fontSize = 12.sp)
                            }
                        }
                        Text("$score", color = NexScorePalette.Emerald, fontSize = if (isTv) 32.sp else 24.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    ScoreboardQuickActions(gameId, pid, ids, controller)
                }
            }
            if (gameId == "arschloch") {
                val prompts = controller.arschlochEngine.cardExchangePrompts(ids.associateWith(controller::playerName))
                if (prompts.isNotEmpty()) {
                    item {
                        NexScoreFocusCard(onClick = {}, isTv = isTv, accentColor = NexScorePalette.Amber) {
                            Text("Card Exchange Prompts", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
                            prompts.forEach { Text("${it.fromPlayerName} → ${it.toPlayerName}: ${it.cardCount} cards (${it.cardQuality})", color = NexScorePalette.TextPrimary, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreboardQuickActions(gameId: String, pid: String, ids: List<String>, controller: NexScoreController) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (gameId) {
            "wizard" -> {
                NexScoreFocusButton("+20 Exact", {
                    controller.wizardEngine.addRound(WizardRound(controller.wizardEngine.state.rounds.size + 1, mapOf(pid to 1), mapOf(pid to 1)))
                    controller.bumpScoreboard()
                })
                NexScoreFocusButton("-10 Miss", {
                    controller.wizardEngine.addRound(WizardRound(controller.wizardEngine.state.rounds.size + 1, mapOf(pid to 1), mapOf(pid to 0)))
                    controller.bumpScoreboard()
                }, outlined = true)
            }
            "qwixx" -> {
                NexScoreFocusButton("Cross Red +1", {
                    val nextNum = (controller.qwixxEngine.state.sheets[pid]?.crossesInRow(QwixxColor.RED)?.maxOrNull() ?: 1) + 1
                    controller.qwixxEngine.crossNumber(pid, QwixxColor.RED, nextNum.coerceAtMost(12))
                    controller.bumpScoreboard()
                })
                NexScoreFocusButton("Misthrow -5", {
                    controller.qwixxEngine.addMisthrow(pid)
                    controller.bumpScoreboard()
                }, outlined = true)
            }
            "kniffel" -> {
                NexScoreFocusButton("Chance +20", {
                    controller.kniffelEngine.recordScore(pid, KniffelCategory.CHANCE, 20)
                    controller.bumpScoreboard()
                })
                NexScoreFocusButton("Bonus +100", {
                    controller.kniffelEngine.addBonusKniffel(pid)
                    controller.bumpScoreboard()
                }, outlined = true)
            }
            "schafkopf" -> {
                val four = (ids + listOf("p1", "p2", "p3", "p4")).distinct().take(4)
                NexScoreFocusButton("Sauspiel Won", {
                    val partner = four.firstOrNull { it != pid } ?: pid
                    controller.schafkopfEngine.addRound(SchafkopfRound(controller.schafkopfEngine.state.rounds.size + 1, SchafkopfGameType.SAUSPIEL, pid, partner, mapOf(pid to 40, partner to 30)))
                    controller.bumpScoreboard()
                })
            }
            "arschloch" -> {
                NexScoreFocusButton("Rank #1", {
                    val order = ids.associateWith { if (it == pid) 1 else ids.indexOf(it) + 2 }
                    controller.arschlochEngine.recordRound(order)
                    controller.bumpScoreboard()
                })
            }
            "darts" -> {
                listOf(20, 60, 100).forEach { pts ->
                    NexScoreFocusButton("-$pts", {
                        controller.dartsEngine.addRound(pid, DartRound(isDirect = true, directScore = pts))
                        controller.bumpScoreboard()
                    }, outlined = pts == 20)
                }
            }
            "phase10" -> {
                NexScoreFocusButton("Phase ✓", {
                    controller.phase10Engine.recordPlayerRound(pid, penaltyPoints = 0, completedPhase = true)
                    controller.bumpScoreboard()
                })
                NexScoreFocusButton("+15 Pen", {
                    controller.phase10Engine.recordPlayerRound(pid, penaltyPoints = 15, completedPhase = false)
                    controller.bumpScoreboard()
                }, outlined = true)
            }
            "romme" -> {
                NexScoreFocusButton("Win Round", {
                    controller.rommeEngine.addRound(pid, ids.associateWith { 10 })
                    controller.bumpScoreboard()
                })
                NexScoreFocusButton("Hand-Romme x2", {
                    controller.rommeEngine.addRound(pid, ids.associateWith { 10 }, isHandRomme = true)
                    controller.bumpScoreboard()
                }, outlined = true)
            }
            else -> {
                listOf(-1, 1, 5, 10).forEach { delta ->
                    NexScoreFocusButton(if (delta > 0) "+$delta" else "$delta", {
                        controller.genericEngine.quickAdd(pid, delta)
                        controller.bumpScoreboard()
                    }, outlined = delta < 0)
                }
            }
        }
    }
}

private fun currentScoreMap(gameId: String, c: NexScoreController, ids: List<String>): Map<String, Int> = when (gameId) {
    "wizard" -> c.wizardEngine.scores()
    "qwixx" -> c.qwixxEngine.scores()
    "schafkopf" -> ids.associateWith { c.schafkopfEngine.state.getPlayerBalanceCents(it) }
    "kniffel" -> c.kniffelEngine.scores()
    "arschloch" -> c.arschlochEngine.state.playerStates.mapValues { it.value.points }
    "darts" -> c.dartsEngine.remainingScores()
    "phase10" -> c.phase10Engine.state.playerStates.mapValues { it.value.totalScore }
    "romme" -> c.rommeEngine.scores()
    else -> c.genericEngine.state.playerTotals
}

@Composable
private fun VolleyballScoreboardView(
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
            item { NexScoreFocusButton(stringResource(R.string.nexscore_vb_signals), { showSignals = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_vb_signatures), { showSignatures = true }, isTv = isTv, outlined = true) }
            item {
                NexScoreFocusButton(stringResource(R.string.nexscore_vb_export_pdf), {
                    val path = exportVolleyballPdf(context, controller.buildVolleyballReport())
                    pdfMessage = if (path != null) "PDF saved: $path" else "PDF export failed"
                }, isTv = isTv, containerColor = NexScorePalette.Emerald)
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
            VolleyballTeamPanel(vb.teamAName, curSet.scoreA, curSet.timeoutsTakenA, vb.rules.timeoutsPerSet, vb.server == VolleyballScoreEngine.TEAM_A, NexScorePalette.Cyan, isTv, Modifier.weight(1f), { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_A) }, { controller.volleyballTimeout(VolleyballScoreEngine.TEAM_A) })
            VolleyballTeamPanel(vb.teamBName, curSet.scoreB, curSet.timeoutsTakenB, vb.rules.timeoutsPerSet, vb.server == VolleyballScoreEngine.TEAM_B, NexScorePalette.Rose, isTv, Modifier.weight(1f), { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_B) }, { controller.volleyballTimeout(VolleyballScoreEngine.TEAM_B) })
        }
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
    onPoint: () -> Unit,
    onTimeout: () -> Unit,
) {
    NexScoreFocusCard(onClick = onPoint, modifier = modifier.fillMaxSize(), isTv = isTv, accentColor = accent) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 26.sp else 18.sp, fontWeight = FontWeight.Bold)
            if (isServing) NexScoreBadge("SERVE", NexScorePalette.Emerald)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("$score", color = accent, fontSize = if (isTv) 96.sp else 64.sp, fontWeight = FontWeight.ExtraBold)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("TO: $timeouts/$maxTimeouts", color = NexScorePalette.TextSecondary, fontSize = if (isTv) 16.sp else 13.sp)
            NexScoreFocusButton("Timeout", onTimeout, isTv = isTv, outlined = true, enabled = timeouts < maxTimeouts)
        }
    }
}

@Composable
private fun VolleyballSignatureDialog(
    onSave: (String, String, List<SignaturePoint>) -> Unit,
    onDismiss: () -> Unit,
) {
    val points = remember { mutableStateListOf<SignaturePoint>() }
    var role by remember { mutableStateOf("Captain A") }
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
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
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
            }
        },
        confirmButton = { NexScoreFocusButton("Save", { onSave(role, role, points.toList()) }) },
        dismissButton = { NexScoreFocusButton("Cancel", onDismiss, outlined = true) },
    )
}

internal fun exportVolleyballPdf(context: Context, report: de.faserf.nexscore.scoreboards.VolleyballMatchReport): String? = runCatching {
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
    doc.finishPage(page)
    val outFile = File(context.cacheDir, "nexscore_volleyball_report.pdf")
    FileOutputStream(outFile).use { doc.writeTo(it) }
    doc.close()
    outFile.absolutePath
}.getOrNull()
