// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopNexScoreState
import de.faserf.nexscore.gamification.LeaderboardMode
import de.faserf.nexscore.gamification.NexScoreGamificationCatalog
import de.faserf.nexscore.gamification.PlayerGamificationProfile
import java.time.LocalDate

/** Career, XP, daily quests, cosmetics, GDPR toggles, leaderboards, and achievements view. */
@Composable
internal fun CareerSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val activeIds = ns.activePlayerIds()
    val selPid = ui.gamificationSelectedPlayerId.ifBlank { activeIds.first() }
    val profile = ui.gamificationProfiles[selPid] ?: PlayerGamificationProfile(selPid, ns.playerName(selPid))
    val engine = ns.gamificationEngine
    val (minXp, nextXp) = engine.getLevelThresholds(profile.level)
    val span = (nextXp - minXp).coerceAtLeast(1)
    val progress = ((profile.totalXp - minXp).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val streakMult = engine.computeStreakMultiplier(profile.currentPlayStreak, profile.currentWinStreak)
    val (_, todayQuests) = remember(profile.playerId, profile.dailyQuestDate, profile.dailyQuestIds) {
        engine.getOrGenerateDailyQuests(profile, LocalDate.now().toString())
    }
    var showLockedAch by remember { mutableStateOf(false) }

    if (!ui.hubOptions.gamificationEnabled) {
        Text("Gamification is disabled by Hub options (pure scoreboard mode).", color = DesktopColors.Warning)
    }

    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Player:", color = DesktopColors.TextMuted)
        activeIds.forEach { pid -> ProviderPill(ns.playerName(pid), pid == selPid) { ns.selectGamificationPlayer(pid) } }
        OutlinedButton(onClick = { ns.retroactiveBackfillGamification() }) { Text("Backfill History") }
    }

    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ProviderPill(
            if (profile.gamificationOptedIn) "Gamification: ON" else "Pure Scoreboard (Opt-Out)",
            profile.gamificationOptedIn,
        ) { ns.setPlayerGamificationPreferences(selPid, !profile.gamificationOptedIn, profile.leaderboardOptedIn) }
        ProviderPill(
            if (profile.leaderboardOptedIn) "Leaderboard: Visible" else "Leaderboard: Hidden",
            profile.leaderboardOptedIn,
        ) { ns.setPlayerGamificationPreferences(selPid, profile.gamificationOptedIn, !profile.leaderboardOptedIn) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${profile.displayName} · Level ${profile.level}/${engine.getMaxAchievableLevel()} · ${profile.totalXp} XP (next: $nextXp)",
            color = DesktopColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Box(modifier = Modifier.fillMaxWidth().height(10.dp).background(DesktopColors.SurfaceElevated, RoundedCornerShape(5.dp))) {
            Box(modifier = Modifier.fillMaxWidth(progress).height(10.dp).background(DesktopColors.Accent, RoundedCornerShape(5.dp)))
        }
        Text(
            "Wins: ${profile.gamesWon}/${profile.gamesPlayed} · Play Streak: ${profile.currentPlayStreak}d · Win Streak: ${profile.currentWinStreak} · Multiplier: ${String.format("%.2f", streakMult)}x · Daily Levels: ${profile.levelUpsToday}/3",
            style = MaterialTheme.typography.bodySmall,
            color = DesktopColors.TextMuted,
        )
    }

    Text("Titles & Frames", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NexScoreGamificationCatalog.TITLES.filter { it.id in profile.unlockedTitles }.forEach { t ->
            ProviderPill(t.label, profile.selectedTitleId == t.id) { ns.selectPlayerTitle(selPid, t.id) }
        }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NexScoreGamificationCatalog.FRAMES.filter { it.id in profile.unlockedFrames }.forEach { f ->
            ProviderPill(f.label, profile.selectedFrameId == f.id) { ns.selectPlayerFrame(selPid, f.id) }
        }
    }

    Text("Daily Quests", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
    todayQuests.forEach { q ->
        val done = q.id in profile.completedDailyQuestIds
        val cur = profile.dailyStats[q.targetStat] ?: 0
        Text(
            "${if (done) "✓" else "○"} ${q.title}: ${q.description} ($cur/${q.targetValue}) · +${q.expReward} XP",
            style = MaterialTheme.typography.bodySmall,
            color = if (done) DesktopColors.AccentSecondary else DesktopColors.TextPrimary,
        )
    }

    Text("Leaderboards (5 Modes)", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
    val lbModes = listOf(
        LeaderboardMode.ALLTIME to "All-Time",
        LeaderboardMode.SEASON to "Season",
        LeaderboardMode.RECENT_30D to "30 Days",
        LeaderboardMode.EFFICIENCY to "Efficiency",
        LeaderboardMode.forGame(ui.selectedScoreboardId) to "Game: ${ui.selectedScoreboardId}",
    )
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        lbModes.forEach { (mode, label) -> ProviderPill(label, ui.gamificationLeaderboardMode == mode) { ns.refreshGamificationLeaderboard(mode) } }
    }
    val lb = ui.gamificationLeaderboard
    if (lb == null || !lb.visible) {
        Text(lb?.reason ?: "Opt in to gamification and leaderboards to view rankings.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    } else if (lb.entries.isEmpty()) {
        Text("No eligible matches yet. Finish a game to climb the board!", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    } else {
        lb.entries.take(10).forEach { e ->
            Text(
                "#${e.rank} ${e.displayName} · Lv.${e.level} · ${e.score.toInt()} pts · ${e.achievementsCount} ach",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = if (e.isMe) Color(0xFFFACC15) else DesktopColors.TextPrimary,
            )
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Achievements (${profile.unlockedAchievements.size}/${NexScoreGamificationCatalog.ACHIEVEMENTS.size})",
            fontWeight = FontWeight.SemiBold,
            color = DesktopColors.TextPrimary,
        )
        Button(onClick = { showLockedAch = !showLockedAch }) { Text(if (showLockedAch) "Unlocked Only" else "Show All") }
    }
    val achList = NexScoreGamificationCatalog.ACHIEVEMENTS.filter { showLockedAch || it.id in profile.unlockedAchievements }
    achList.take(24).forEach { ach ->
        val unlocked = ach.id in profile.unlockedAchievements
        Text(
            "${if (unlocked) "★" else "☆"} [${ach.difficulty.name}] ${ach.title} — ${ach.description} (+${ach.expReward} XP)",
            style = MaterialTheme.typography.bodySmall,
            color = if (unlocked) Color(0xFFFACC15) else DesktopColors.TextMuted,
        )
    }
}
