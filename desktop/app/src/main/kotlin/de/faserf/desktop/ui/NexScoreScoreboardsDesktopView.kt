// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopNexScoreState
import de.faserf.nexscore.scoreboards.DartThrow
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.DartsStartType
import de.faserf.nexscore.scoreboards.JesterTrumpRule
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.KniffelScoreEngine
import de.faserf.nexscore.scoreboards.Phase10Phase
import de.faserf.nexscore.scoreboards.Phase10Variant
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import de.faserf.nexscore.scoreboards.QwixxScoreEngine
import de.faserf.nexscore.scoreboards.QwixxVariant
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.scoreboards.WizardScoringVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun ScoreboardsSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val ids = ns.activePlayerIds()
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DesktopNexScoreController.SCOREBOARD_IDS.forEach { id -> ProviderPill(id, ui.selectedScoreboardId == id) { ns.selectScoreboard(id) } }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(ui.activeScoreboardSummary, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { ns.undoScoreboard() }) { Text(tr("desk_ns_undo")) }
            OutlinedButton(onClick = { ns.redoScoreboard() }) { Text("Redo") }
            OutlinedButton(onClick = { ns.autoSaveActiveGame() }) { Text("Auto-Save") }
            OutlinedButton(onClick = { ns.exportScorecardPng() }) { Text("PNG") }
            Button(onClick = { ns.saveCurrentScoreboardSession() }) { Text("Save Session") }
        }
    }
    when (ui.selectedScoreboardId) {
        "volleyball", "volleyball_beach" -> VolleyballDesktopBoard(ui, ns)
        "wizard" -> WizardBoardUi(ui, ns, ids)
        "qwixx" -> QwixxBoardUi(ui, ns, ids)
        "schafkopf" -> SchafkopfBoardUi(ui, ns)
        "kniffel" -> KniffelBoardUi(ui, ns, ids)
        "arschloch" -> ArschlochBoardUi(ui, ns, ids)
        "darts" -> DartsBoardUi(ui, ns, ids)
        "phase10" -> Phase10BoardUi(ui, ns, ids)
        "romme" -> RommeBoardUi(ui, ns, ids)
        else -> GenericBoardUi(ui, ns, ids)
    }
}

@Composable
private fun VolleyballDesktopBoard(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val vb = ui.volleyballState
    val scope = rememberCoroutineScope()
    var editTeams by remember { mutableStateOf(false) }
    var teamAIn by remember(ui.volleyballTeamAOverride, vb.teamAName) { mutableStateOf(ns.effectiveTeamA()) }
    var teamBIn by remember(ui.volleyballTeamBOverride, vb.teamBName) { mutableStateOf(ns.effectiveTeamB()) }
    var showSignals by remember { mutableStateOf(false) }
    var showSigCapture by remember { mutableStateOf(false) }
    var sigRole by remember { mutableStateOf("Captain A") }
    var sigName by remember { mutableStateOf("") }
    val sigPts = remember { mutableStateListOf<SignaturePoint>() }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        VolleyballRuleSet.entries.forEach { rs -> ProviderPill(rs.name, vb.ruleSet == rs) { ns.setupVolleyball(rs, ns.effectiveTeamA(), ns.effectiveTeamB()) } }
        OutlinedButton(onClick = { editTeams = !editTeams }) { Text("Edit Teams") }
        OutlinedButton(onClick = { showSignals = !showSignals }) { Text("14 Signals") }
        OutlinedButton(onClick = { showSigCapture = !showSigCapture }) { Text("Signatures (${ui.volleyballSignatures.size})") }
        OutlinedButton(onClick = { ns.buildVolleyballReport() }) { Text(tr("desk_ns_report")) }
        Button(onClick = { scope.launch(Dispatchers.IO) { ns.exportVolleyballPdfToHub() } }) { Text("Export PDF") }
    }
    if (editTeams) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = teamAIn, onValueChange = { teamAIn = it }, label = { Text("Team A") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = teamBIn, onValueChange = { teamBIn = it }, label = { Text("Team B") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { ns.renameVolleyballTeams(teamAIn, teamBIn); editTeams = false }) { Text("Save") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(ns.effectiveTeamA(), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text("${vb.currentSet.scoreA}", style = MaterialTheme.typography.headlineMedium, color = DesktopColors.TextPrimary)
            Text("TO: ${vb.currentSet.timeoutsTakenA}/${vb.rules.timeoutsPerSet}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { ns.addVolleyballPoint(VolleyballScoreEngine.TEAM_A) }) { Text("+1") }
                OutlinedButton(onClick = { ns.removeVolleyballPoint(VolleyballScoreEngine.TEAM_A) }) { Text("-1") }
                OutlinedButton(onClick = { ns.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_A) }) { Text(tr("desk_ns_timeout")) }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(ns.effectiveTeamB(), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text("${vb.currentSet.scoreB}", style = MaterialTheme.typography.headlineMedium, color = DesktopColors.TextPrimary)
            Text("TO: ${vb.currentSet.timeoutsTakenB}/${vb.rules.timeoutsPerSet}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { ns.addVolleyballPoint(VolleyballScoreEngine.TEAM_B) }) { Text("+1") }
                OutlinedButton(onClick = { ns.removeVolleyballPoint(VolleyballScoreEngine.TEAM_B) }) { Text("-1") }
                OutlinedButton(onClick = { ns.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_B) }) { Text(tr("desk_ns_timeout")) }
            }
        }
    }
    if (vb.pendingSideSwitch) { Button(onClick = { ns.confirmVolleyballSideSwitch() }) { Text(tr("desk_ns_confirm_switch")) } }
    if (showSignals) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("14 Referee Hand Signals", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            VolleyballScoreEngine.HAND_SIGNALS.forEach { s ->
                Text("${s.emoji} ${s.title} — ${s.description}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
        }
    }
    if (showSigCapture) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Captain A", "Captain B", "Referee").forEach { r -> ProviderPill(r, sigRole == r) { sigRole = r } }
            }
            OutlinedTextField(value = sigName, onValueChange = { sigName = it }, label = { Text("Typed name (optional)") }, singleLine = true)
            Canvas(
                modifier = Modifier.fillMaxWidth().height(90.dp).background(Color.White).pointerInput(sigRole) {
                    detectDragGestures(
                        onDragStart = { off -> sigPts.add(SignaturePoint(off.x, off.y, isStrokeStart = true)) },
                        onDrag = { change, _ -> change.consume(); sigPts.add(SignaturePoint(change.position.x, change.position.y, false)) },
                    )
                },
            ) {
                val path = Path()
                sigPts.forEach { pt -> if (pt.isStrokeStart) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                drawPath(path, Color.Black, style = Stroke(width = 3f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val pts = if (sigPts.isNotEmpty()) sigPts.toList() else listOf(SignaturePoint(0f, 0f, true), SignaturePoint(1f, 0.5f, false))
                    ns.saveVolleyballSignature(SignaturePath(sigRole, sigName.ifBlank { sigRole }, pts))
                    sigPts.clear(); sigName = ""
                }) { Text("Save Signature") }
                OutlinedButton(onClick = { sigPts.clear() }) { Text("Clear Pad") }
            }
        }
    }
    if (ui.volleyballReportSummary.isNotBlank()) Text(ui.volleyballReportSummary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    if (ui.volleyballPdfPath.isNotBlank()) Text("PDF: ${ui.volleyballPdfPath}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.AccentSecondary)
}

@Composable
private fun WizardBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    val st = ns.engines.wizardBoard.state
    val bids = remember(ids) { mutableStateMapOf<String, Int>().apply { ids.forEach { put(it, 0) } } }
    val tricks = remember(ids) { mutableStateMapOf<String, Int>().apply { ids.forEach { put(it, 0) } } }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        WizardScoringVariant.entries.forEach { v ->
            ProviderPill(v.name, st.scoringVariant == v) {
                ns.setWizardVariant(v, st.cannotEqualRoundIndex, st.anniversaryCards, st.ruleSticheDuertenNichtAufgehen, st.jesterTrumpRules)
            }
        }
        ProviderPill("Stichregel", st.isForbiddenBidActive) {
            ns.setWizardVariant(st.scoringVariant, !st.isForbiddenBidActive, st.anniversaryCards, !st.isForbiddenBidActive, st.jesterTrumpRules)
        }
        ProviderPill("Anniversary", st.anniversaryCards) {
            ns.setWizardVariant(st.scoringVariant, st.cannotEqualRoundIndex, !st.anniversaryCards, st.ruleSticheDuertenNichtAufgehen, st.jesterTrumpRules)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Text("Jester Trump:", color = DesktopColors.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
        JesterTrumpRule.entries.forEach { jr ->
            ProviderPill(jr.name, st.jesterTrumpRules == jr) {
                ns.setWizardVariant(st.scoringVariant, st.cannotEqualRoundIndex, st.anniversaryCards, st.ruleSticheDuertenNichtAufgehen, jr)
            }
        }
    }
    if (st.isForbiddenBidActive && ids.size > 1) {
        val prevBids = ids.dropLast(1).associateWith { bids[it] ?: 0 }
        ns.wizardForbiddenBid(prevBids)?.let { f ->
            Text("Forbidden bid for ${ns.playerName(ids.last())}: $f (sum ≠ ${st.rounds.size + 1})", style = MaterialTheme.typography.bodySmall, color = DesktopColors.Warning)
        }
    }
    ids.forEach { pid ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${ns.playerName(pid)}: ${ui.activeScoreboardScores[pid] ?: 0}", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary, modifier = Modifier.width(120.dp))
            Text("Bid ${bids[pid] ?: 0}", color = DesktopColors.TextMuted)
            OutlinedButton(onClick = { bids[pid] = ((bids[pid] ?: 0) - 1).coerceAtLeast(0) }) { Text("-") }
            OutlinedButton(onClick = { bids[pid] = (bids[pid] ?: 0) + 1 }) { Text("+") }
            Text("Tricks ${tricks[pid] ?: 0}", color = DesktopColors.TextMuted)
            OutlinedButton(onClick = { tricks[pid] = ((tricks[pid] ?: 0) - 1).coerceAtLeast(0) }) { Text("-") }
            OutlinedButton(onClick = { tricks[pid] = (tricks[pid] ?: 0) + 1 }) { Text("+") }
        }
    }
    Button(onClick = { ns.addWizardRound(ids.associateWith { bids[it] ?: 0 }, ids.associateWith { tricks[it] ?: 0 }) }) { Text("Add Round #${st.rounds.size + 1}") }
}

@Composable
private fun QwixxBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var selPid by remember(ids) { mutableStateOf(ids.first()) }
    val st = ns.engines.qwixxBoard.state
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ids.forEach { pid -> ProviderPill("${ns.playerName(pid)} (${ui.activeScoreboardScores[pid] ?: 0})", selPid == pid) { selPid = pid } }
        QwixxVariant.entries.forEach { v -> ProviderPill(v.name, st.variant == v) { ns.setQwixxVariant(v) } }
    }
    val sheet = st.sheets[selPid]
    ScoreQwixxColor.entries.forEach { color ->
        val crossed = sheet?.crossesInRow(color).orEmpty()
        val locked = color in st.globallyLockedRows
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(color.name.take(3), color = DesktopColors.TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp))
            QwixxScoreEngine.rowNumbers(color, st.variant).forEach { n ->
                ProviderPill(if (n in crossed) "✕$n" else "$n", n in crossed) { ns.crossQwixxNumber(selPid, color, n) }
            }
            OutlinedButton(enabled = !locked, onClick = { ns.lockQwixxRow(color) }) { Text(if (locked) "🔒" else "Lock") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Misthrows: ${sheet?.misthrows ?: 0}/4 (-${(sheet?.misthrows ?: 0) * 5})", color = DesktopColors.Warning)
        OutlinedButton(onClick = { ns.addQwixxMisthrow(selPid) }) { Text("Misthrow -5") }
    }
}

@Composable
private fun SchafkopfBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val ids = ns.engines.schafkopfBoard.state.playerIds.ifEmpty { ns.activePlayerIds().take(4) }
    var gType by remember { mutableStateOf(SchafkopfGameType.SAUSPIEL) }
    var activeId by remember(ids) { mutableStateOf(ids.first()) }
    var partnerId by remember(ids) { mutableStateOf(ids.getOrElse(1) { ids.first() }) }
    var points by remember { mutableStateOf("65") }
    var tariff by remember { mutableStateOf("10") }
    var runners by remember { mutableStateOf("0") }
    var schneider by remember { mutableStateOf(false) }
    var schwarz by remember { mutableStateOf(false) }
    var bock by remember { mutableStateOf(false) }

    ids.forEach { pid -> Text("${ns.playerName(pid)}: ${(ui.activeScoreboardScores[pid] ?: 0) / 100.0} €", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary) }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SchafkopfGameType.entries.forEach { t -> ProviderPill(t.name, gType == t) { gType = t } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Text("Active:", color = DesktopColors.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
        ids.forEach { pid -> ProviderPill(ns.playerName(pid), activeId == pid) { activeId = pid } }
    }
    if (gType == SchafkopfGameType.SAUSPIEL) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Text("Partner:", color = DesktopColors.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
            ids.filter { it != activeId }.forEach { pid -> ProviderPill(ns.playerName(pid), partnerId == pid) { partnerId = pid } }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = tariff, onValueChange = { tariff = it.filter(Char::isDigit) }, label = { Text("Tariff ¢") }, singleLine = true, modifier = Modifier.width(90.dp))
        OutlinedTextField(value = points, onValueChange = { points = it.filter(Char::isDigit) }, label = { Text("Eyes") }, singleLine = true, modifier = Modifier.width(90.dp))
        OutlinedTextField(value = runners, onValueChange = { runners = it.filter(Char::isDigit) }, label = { Text("Laufende") }, singleLine = true, modifier = Modifier.width(96.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ProviderPill("Schneider", schneider) { schneider = !schneider }
        ProviderPill("Schwarz", schwarz) { schwarz = !schwarz }
        ProviderPill("Bock ×2", bock) { bock = !bock }
        ProviderPill("Muss-Spiel", ui.schafkopfIsMussSpiel) { ns.setSchafkopfMussSpiel(!ui.schafkopfIsMussSpiel) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Stock: ${ui.schafkopfStockCents / 100.0} €", color = DesktopColors.TextMuted)
        OutlinedButton(onClick = { ns.updateSchafkopfStock(0.50) }) { Text("+0.50€") }
        OutlinedButton(onClick = { ns.updateSchafkopfStock(-0.50) }) { Text("-0.50€") }
        OutlinedButton(onClick = { ns.setSchafkopfBockRounds(ns.engines.schafkopfBoard.state.bockRoundsRemaining + 4) }) { Text("+4 Bock") }
    }
    Button(onClick = {
        ns.addSchafkopfRound(gType, activeId, partnerId.takeIf { it != activeId }, points.toIntOrNull() ?: 60, schneider, schwarz, runners.toIntOrNull() ?: 0, tariff.toIntOrNull() ?: 10, bock, ui.schafkopfIsMussSpiel)
    }) { Text("Record Schafkopf Round") }
}

@Composable
private fun KniffelBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var selPid by remember(ids) { mutableStateOf(ids.first()) }
    var scoreIn by remember { mutableStateOf("0") }
    val sheet = ns.engines.kniffelBoard.state.playerSheets[selPid]
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ids.forEach { pid -> ProviderPill("${ns.playerName(pid)} (${ui.activeScoreboardScores[pid] ?: 0})", selPid == pid) { selPid = pid } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = scoreIn, onValueChange = { scoreIn = it.filter(Char::isDigit) }, label = { Text("Score value") }, singleLine = true, modifier = Modifier.width(120.dp))
        OutlinedButton(onClick = { ns.addKniffelBonus(selPid) }) { Text("Bonus Kniffel +50 (${sheet?.bonusKniffels ?: 0})") }
        Text("Upper: ${sheet?.upperSectionSum ?: 0}/63 (+${sheet?.upperSectionBonus ?: 0})", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    }
    ScoreKniffelCategory.entries.forEach { cat ->
        val cur = sheet?.scores?.get(cat)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${cat.name.replace('_', ' ')}: ${cur ?: "—"}", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary)
            OutlinedButton(onClick = {
                val defaultVal = when (cat) {
                    ScoreKniffelCategory.FULL_HOUSE -> 25
                    ScoreKniffelCategory.SMALL_STRAIGHT -> 30
                    ScoreKniffelCategory.LARGE_STRAIGHT -> 40
                    ScoreKniffelCategory.KNIFFEL -> 50
                    else -> scoreIn.toIntOrNull() ?: 0
                }
                ns.recordKniffelScore(selPid, cat, scoreIn.toIntOrNull()?.takeIf { it > 0 } ?: defaultVal)
            }) { Text(if (cur == null) "Record" else "Update") }
        }
    }
}

@Composable
private fun ArschlochBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    val ranks = remember(ids) { mutableStateMapOf<String, Int>().apply { ids.forEachIndexed { i, id -> put(id, i + 1) } } }
    ids.forEach { pid ->
        val r = ranks[pid] ?: 1
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${ns.playerName(pid)}: ${ui.activeScoreboardScores[pid] ?: 0} pts", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary, modifier = Modifier.width(150.dp))
            (1..ids.size).forEach { pos -> ProviderPill("#$pos", r == pos) { ranks[pid] = pos } }
        }
    }
    Button(onClick = { ns.recordArschlochRound(ids.associateWith { ranks[it] ?: 1 }) }) { Text("Record Ranks") }
    val prompts = ns.arschlochExchangePrompts()
    if (prompts.isNotEmpty()) {
        Text("Card Exchange Prompts", fontWeight = FontWeight.SemiBold, color = DesktopColors.Warning)
        prompts.forEach { p -> Text("${p.fromPlayerName} → ${p.toPlayerName}: ${p.cardCount} (${p.cardQuality})", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary) }
    }
}

@Composable
private fun DartsBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var selPid by remember(ids) { mutableStateOf(ids.first()) }
    var directIn by remember { mutableStateOf("") }
    var dart1 by remember { mutableStateOf("20") }
    var mult1 by remember { mutableStateOf(1) }
    val st = ns.engines.dartsBoard.state
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(301, 501).forEach { t -> ProviderPill("$t", st.targetScore == t) { ns.initDarts(t, st.finishType, st.startType) } }
        DartsStartType.entries.forEach { srt -> ProviderPill("In:${srt.name}", st.startType == srt) { ns.initDarts(st.targetScore, st.finishType, srt) } }
        DartsFinishType.entries.forEach { ft -> ProviderPill("Out:${ft.name}", st.finishType == ft) { ns.initDarts(st.targetScore, ft, st.startType) } }
    }
    ids.forEach { pid ->
        val rem = ui.activeScoreboardScores[pid] ?: st.targetScore
        val checkout = ns.dartsCheckout(pid)?.joinToString(" ") ?: "—"
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ProviderPill("${ns.playerName(pid)}: $rem", selPid == pid) { selPid = pid }
            Text("Checkout: $checkout", style = MaterialTheme.typography.bodySmall, color = DesktopColors.Warning)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = directIn, onValueChange = { directIn = it.filter(Char::isDigit) }, label = { Text("Direct (0-180)") }, singleLine = true, modifier = Modifier.width(130.dp))
        Button(enabled = directIn.isNotBlank(), onClick = { ns.addDartsDirect(selPid, directIn.toIntOrNull() ?: 0); directIn = "" }) { Text("Log Score") }
        OutlinedTextField(value = dart1, onValueChange = { dart1 = it.filter(Char::isDigit) }, label = { Text("Dart") }, singleLine = true, modifier = Modifier.width(72.dp))
        listOf(1, 2, 3).forEach { m -> ProviderPill("×$m", mult1 == m) { mult1 = m } }
        OutlinedButton(onClick = { ns.addDartsThrows(selPid, listOf(DartThrow((dart1.toIntOrNull() ?: 0).coerceIn(0, 25), mult1))) }) { Text("Throw") }
    }
}

@Composable
private fun Phase10BoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var penaltyIn by remember { mutableStateOf("15") }
    var customPhaseText by remember { mutableStateOf("2 sets of 3") }
    val st = ns.engines.phase10Board.state
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Phase10Variant.entries.forEach { v -> ProviderPill(v.name, st.variant == v) { ns.initPhase10(v) } }
    }
    if (st.variant == Phase10Variant.CUSTOM) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = customPhaseText, onValueChange = { customPhaseText = it }, label = { Text("Custom Phase 1 rule") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                val next = listOf(Phase10Phase(1, customPhaseText.ifBlank { "2 sets of 3" })) + ui.phase10CustomPhases.drop(1)
                ns.initPhase10(Phase10Variant.CUSTOM, next)
            }) { Text("Apply") }
        }
    }
    Text("Active P1: ${st.activePhases.firstOrNull()?.description ?: "—"}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    OutlinedTextField(value = penaltyIn, onValueChange = { penaltyIn = it.filter(Char::isDigit) }, label = { Text("Round penalty pts") }, singleLine = true, modifier = Modifier.width(160.dp))
    ids.forEach { pid ->
        val ps = st.playerStates[pid]
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${ns.playerName(pid)} · Phase ${ps?.currentPhase ?: 1}/10 · Penalty ${ps?.totalScore ?: 0}", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { ns.recordPhase10Round(pid, 0, true) }) { Text("Phase ✓") }
                OutlinedButton(onClick = { ns.recordPhase10Round(pid, penaltyIn.toIntOrNull() ?: 15, false) }) { Text("+Pen") }
            }
        }
    }
}

@Composable
private fun RommeBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var winnerId by remember(ids) { mutableStateOf(ids.first()) }
    var handRomme by remember { mutableStateOf(false) }
    val penalties = remember(ids) { mutableStateMapOf<String, String>().apply { ids.forEach { put(it, "15") } } }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Text("Winner:", color = DesktopColors.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
        ids.forEach { pid -> ProviderPill(ns.playerName(pid), winnerId == pid) { winnerId = pid } }
        ProviderPill("Hand-Rommé ×2", handRomme) { handRomme = !handRomme }
    }
    ids.forEach { pid ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${ns.playerName(pid)}: ${ui.activeScoreboardScores[pid] ?: 0}", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary, modifier = Modifier.width(150.dp))
            if (pid != winnerId) {
                OutlinedTextField(value = penalties[pid] ?: "0", onValueChange = { penalties[pid] = it.filter(Char::isDigit) }, label = { Text("Leftover pts") }, singleLine = true, modifier = Modifier.width(120.dp))
            }
        }
    }
    Button(onClick = { ns.addRommeRound(winnerId, ids.associateWith { penalties[it]?.toIntOrNull() ?: 0 }, handRomme) }) { Text("Record Rommé Round") }
}

@Composable
private fun GenericBoardUi(ui: DesktopNexScoreState, ns: DesktopNexScoreController, ids: List<String>) {
    var customDelta by remember { mutableStateOf("10") }
    OutlinedTextField(value = customDelta, onValueChange = { customDelta = it.filter { ch -> ch.isDigit() || ch == '-' } }, label = { Text("Custom delta") }, singleLine = true, modifier = Modifier.width(140.dp))
    ids.forEach { pid ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${ns.playerName(pid)}: ${ui.activeScoreboardScores[pid] ?: 0}", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { ns.quickAddGeneric(pid, -5) }) { Text("-5") }
                OutlinedButton(onClick = { ns.quickAddGeneric(pid, 1) }) { Text("+1") }
                Button(onClick = { ns.quickAddGeneric(pid, customDelta.toIntOrNull() ?: 0) }) { Text("Apply") }
            }
        }
    }
}
