// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.shortshub.R
import de.faserf.wellbeing.FrictionChallengeSpec
import de.faserf.wellbeing.FrictionChallengeType
import de.faserf.wellbeing.MathChainSession
import de.faserf.wellbeing.PatienceHoldSession
import de.faserf.wellbeing.WellbeingGateDecision
import kotlinx.coroutines.delay

/** Fullscreen opt-in Wellbeing overlays: start delay, micro-break, batch stop, and anti-bypass lock. */
@Composable
fun WellbeingGateOverlay(
    decision: WellbeingGateDecision,
    onStartDelayComplete: () -> Unit,
    onDismissBreak: () -> Unit,
    onExtensionGranted: () -> Unit,
    onCloseApp: () -> Unit,
) {
    when (decision) {
        is WellbeingGateDecision.Allowed -> Unit
        is WellbeingGateDecision.StartDelayRequired -> StartDelayGate(decision.seconds, onStartDelayComplete, onCloseApp)
        is WellbeingGateDecision.MicroBreakRequired -> MicroBreakGate(decision.seconds, decision.itemsWatched, onDismissBreak, onCloseApp)
        is WellbeingGateDecision.BatchStopRequired -> BatchStopGate(decision.batchSize, onDismissBreak, onCloseApp)
        is WellbeingGateDecision.Blocked -> BlockedFrictionGate(decision, onExtensionGranted, onCloseApp)
    }
}

@Composable
private fun StartDelayGate(seconds: Int, onComplete: () -> Unit, onCloseApp: () -> Unit) {
    var remaining by remember(seconds) { mutableIntStateOf(seconds) }
    LaunchedEffect(seconds) {
        while (remaining > 0) {
            delay(1000L)
            remaining -= 1
        }
    }
    GateScaffold(title = "Take a breath", subtitle = "Do you really want to watch Shorts right now?") {
        Text("${remaining}s", fontSize = 52.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF43F5E))
        LinearProgressIndicator(
            progress = { 1f - (remaining.toFloat() / seconds.coerceAtLeast(1).toFloat()) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        )
        Button(onClick = onCloseApp, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.shorts_close_app))
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onComplete, enabled = remaining == 0, modifier = Modifier.fillMaxWidth()) {
            Text(if (remaining == 0) "Continue intentionally" else "Wait ${remaining}s…")
        }
    }
}

@Composable
private fun MicroBreakGate(seconds: Int, watched: Int, onDone: () -> Unit, onCloseApp: () -> Unit) {
    var remaining by remember(seconds) { mutableIntStateOf(seconds) }
    LaunchedEffect(seconds) {
        while (remaining > 0) {
            delay(1000L)
            remaining -= 1
        }
    }
    GateScaffold(title = "Short pause", subtitle = "You watched $watched shorts this session. Look away for ${remaining}s.") {
        Button(onClick = onCloseApp, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shorts_close_app)) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onDone, enabled = remaining == 0, modifier = Modifier.fillMaxWidth()) {
            Text(if (remaining == 0) "Resume" else "Pause ${remaining}s…")
        }
    }
}

@Composable
private fun BatchStopGate(batchSize: Int, onContinue: () -> Unit, onCloseApp: () -> Unit) {
    GateScaffold(
        title = "Batch complete ($batchSize shorts)",
        subtitle = "Endless scrolling paused so you can decide consciously.",
    ) {
        Button(onClick = onCloseApp, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shorts_close_app)) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("Watch another batch") }
    }
}

@Composable
private fun BlockedFrictionGate(
    blocked: WellbeingGateDecision.Blocked,
    onExtensionGranted: () -> Unit,
    onCloseApp: () -> Unit,
) {
    var showChallenge by remember(blocked) { mutableStateOf(false) }
    var stageIdx by remember(blocked) { mutableIntStateOf(0) }
    val challenges = blocked.requiredChallenges

    if (!showChallenge || challenges.isEmpty()) {
        val coolText = blocked.cooldownRemainingSec?.let { " · ${it}s left" }.orEmpty()
        GateScaffold(
            title = "Focus lock active",
            subtitle = "${blocked.reason.name.replace('_', ' ')}${if (blocked.label.isNotBlank()) " (${blocked.label})" else ""}$coolText",
        ) {
            Button(
                onClick = onCloseApp,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF43F5E)),
            ) {
                Text(stringResource(R.string.shorts_close_app))
            }
            if (challenges.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { showChallenge = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Request extension (${challenges.size} step${if (challenges.size > 1) "s" else ""})")
                }
            }
        }
        return
    }

    val spec = challenges[stageIdx]
    val advanceOrGrant: () -> Unit = {
        if (stageIdx + 1 < challenges.size) stageIdx += 1 else onExtensionGranted()
    }
    when (spec.type) {
        FrictionChallengeType.MATH_CHAIN -> MathChallengeCard(spec, advanceOrGrant, onCloseApp)
        FrictionChallengeType.PATIENCE_HOLD -> PatienceHoldCard(spec, advanceOrGrant, onCloseApp)
    }
}

@Composable
private fun MathChallengeCard(spec: FrictionChallengeSpec, onPassed: () -> Unit, onCloseApp: () -> Unit) {
    val session = remember(spec) {
        MathChainSession(spec.mathSteps, spec.mathDifficulty, spec.resetOnWrongAnswer)
    }
    var input by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var step by remember { mutableIntStateOf(0) }
    val challenge = session.currentChallenge()

    GateScaffold(
        title = "Math chain ($step/${spec.mathSteps})",
        subtitle = if (spec.resetOnWrongAnswer) "One wrong answer resets progress to 0." else "Solve every problem to continue.",
    ) {
        Text(challenge?.prompt.orEmpty(), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { ch -> input = ch.filter { it.isDigit() || it == '-' } },
            singleLine = true,
            label = { Text("Answer") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (feedback.isNotBlank()) {
            Text(feedback, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onCloseApp, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(
                onClick = {
                    val valInt = input.toIntOrNull()
                    if (valInt == null) return@Button
                    val res = session.submitAnswer(valInt)
                    input = ""
                    step = res.currentStep
                    when {
                        res.completed -> onPassed()
                        res.resetTriggered -> feedback = "Wrong answer — reset to 0/${res.totalSteps}!"
                        res.correct -> feedback = "Correct!"
                        else -> feedback = "Try again"
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Submit")
            }
        }
    }
}

@Composable
private fun PatienceHoldCard(spec: FrictionChallengeSpec, onPassed: () -> Unit, onCloseApp: () -> Unit) {
    val session = remember(spec) { PatienceHoldSession(spec.patienceDurationSec, spec.antiIdleCheckpoints) }
    var elapsed by remember { mutableIntStateOf(0) }
    var checkpointActive by remember { mutableStateOf(false) }
    var resets by remember { mutableIntStateOf(0) }

    LaunchedEffect(session) {
        while (!session.isCompleted) {
            delay(1000L)
            session.tick(1)
            elapsed = session.elapsedSec
            checkpointActive = session.isCheckpointActive
            resets = session.resetsCount
        }
        onPassed()
    }
    GateScaffold(
        title = "Patience lock (${session.safeDurationSec - elapsed}s left)",
        subtitle = "Stay present and tap checkpoints quickly. Missing one resets the timer.",
    ) {
        LinearProgressIndicator(progress = { session.progressFraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
        if (resets > 0) Text("Resets: $resets", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        if (checkpointActive) {
            Button(
                onClick = {
                    session.acknowledgeCheckpoint()
                    checkpointActive = false
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) {
                Text("Confirm I'm still here (${session.checkpointRemainingSec()}s)")
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onCloseApp, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shorts_close_app)) }
    }
}

@Composable
private fun GateScaffold(title: String, subtitle: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f), textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            content()
        }
    }
}
