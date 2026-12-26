// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.background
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.gamification.AchievementDifficulty
import de.faserf.nexscore.gamification.LeaderboardMode
import de.faserf.nexscore.gamification.NexScoreGamificationCatalog
import java.time.LocalDate

/**
 * D-Pad-focusable Career, Daily Quests, Achievements, Cosmetics (Titles/Frames),
 * 5-mode GDPR-reciprocal Leaderboard, and Pure Scoreboard opt-out toggle.
 */
@Composable
internal fun CareerPanel(
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
) {
    val activePlayers = state.players.filterNot { it.isDeleted }
    var selectedPid by remember(activePlayers) { mutableStateOf(activePlayers.firstOrNull()?.id ?: "p1") }
    if (activePlayers.none { it.id == selectedPid }) selectedPid = activePlayers.firstOrNull()?.id ?: "p1"

    val primaryName = controller.playerName(selectedPid)
    val baseProfile = NexScoreGamificationOps.ensureProfile(state.gamificationProfiles, selectedPid, primaryName)
    val (profile, dailyQuests) = remember(baseProfile) {
        NexScoreGamificationOps.engine.getOrGenerateDailyQuests(baseProfile, LocalDate.now().toString())
    }
    val (lvlMin, lvlMax) = NexScoreGamificationOps.engine.getLevelThresholds(profile.level)
    val progress = if (lvlMax > lvlMin) ((profile.totalXp - lvlMin).toFloat() / (lvlMax - lvlMin)).coerceIn(0f, 1f) else 1f
    val mult = NexScoreGamificationOps.engine.computeStreakMultiplier(profile.currentPlayStreak, profile.currentWinStreak)
    val frameDef = NexScoreGamificationCatalog.FRAMES.firstOrNull { it.id == profile.selectedFrameId }
    val titleDef = NexScoreGamificationCatalog.TITLES.firstOrNull { it.id == profile.selectedTitleId }
    val frameColor = runCatching { Color(android.graphics.Color.parseColor(frameDef?.accentHex ?: "#64748B")) }
        .getOrDefault(NexScorePalette.Accent)

    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (!state.pluginOptions.gamificationEnabled) "Gamification disabled in plugin config"
                        else if (state.pureScoreboardMode) "Pure Scoreboard Mode (XP Hidden)"
                        else "Career & Progression",
                        color = NexScorePalette.TextPrimary,
                        fontSize = if (isTv) 20.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    NexScoreFocusButton(
                        if (state.pureScoreboardMode) "Enable XP UI" else "Pure Scoreboard",
                        { controller.setPureScoreboardMode(!state.pureScoreboardMode) },
                        isTv = isTv,
                        outlined = !state.pureScoreboardMode,
                    )
                }
                if (activePlayers.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(activePlayers, key = { it.id }) { p ->
                            NexScoreFocusButton(p.name, { selectedPid = p.id }, outlined = p.id != selectedPid)
                        }
                    }
                }
            }
        }

        if (!state.pluginOptions.gamificationEnabled || state.pureScoreboardMode) {
            item {
                NexScorePanel(isTv = isTv) {
                    Text("Scores, history, and classic leaderboards continue working with zero XP popups.", color = NexScorePalette.TextSecondary, fontSize = 13.sp)
                }
            }
            return@LazyColumn
        }

        item {
            NexScorePanel(isTv = isTv, accentColor = frameColor) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("${profile.displayName} · Level ${profile.level}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.ExtraBold)
                        Text(titleDef?.label ?: "Table Rookie", color = frameColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NexScoreBadge("${profile.totalXp} XP", NexScorePalette.Amber)
                        NexScoreBadge("${"%.2fx".format(mult)} Streak", NexScorePalette.Emerald)
                    }
                }
                Box(modifier = Modifier.fillMaxWidth().height(10.dp).background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(999.dp))) {
                    Box(modifier = Modifier.fillMaxWidth(progress).height(10.dp).background(frameColor, RoundedCornerShape(999.dp)))
                }
                Text(
                    "Played ${profile.gamesPlayed} · Won ${profile.gamesWon} · Play Streak ${profile.currentPlayStreak}d · Best Win ${profile.bestWinStreak} · Today LvUps ${profile.levelUpsToday}/${de.faserf.nexscore.gamification.NexScoreGamificationEngine.MAX_DAILY_LEVEL_UPS}",
                    color = NexScorePalette.TextSecondary,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(
                        if (profile.gamificationOptedIn) "XP Opt-In ON" else "XP Opt-In OFF",
                        { controller.togglePlayerGamificationOptIn(selectedPid) },
                        outlined = !profile.gamificationOptedIn,
                    )
                    NexScoreFocusButton(
                        if (profile.leaderboardOptedIn) "Leaderboard Public" else "Leaderboard Hidden",
                        { controller.togglePlayerLeaderboardOptIn(selectedPid) },
                        outlined = !profile.leaderboardOptedIn,
                    )
                }
            }
        }

        item {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
                Text("Daily Quests", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                dailyQuests.forEach { q ->
                    val cur = profile.dailyStats[q.targetStat] ?: 0
                    val done = q.id in profile.completedDailyQuestIds
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${if (done) "✓ " else ""}${q.title}", color = if (done) NexScorePalette.Emerald else NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${q.description} ($cur/${q.targetValue})", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                        }
                        NexScoreBadge("+${q.expReward} XP", if (done) NexScorePalette.Emerald else NexScorePalette.Amber)
                    }
                }
            }
        }

        item {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
                Text("Titles & Frames", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(NexScoreGamificationCatalog.TITLES, key = { it.id }) { t ->
                        val unlocked = t.id in profile.unlockedTitles
                        NexScoreFocusButton(
                            if (profile.selectedTitleId == t.id) "★ ${t.label}" else t.label,
                            { controller.selectPlayerTitle(selectedPid, t.id) },
                            outlined = profile.selectedTitleId != t.id,
                            enabled = unlocked,
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(NexScoreGamificationCatalog.FRAMES, key = { it.id }) { f ->
                        val unlocked = f.id in profile.unlockedFrames
                        NexScoreFocusButton(
                            if (profile.selectedFrameId == f.id) "◈ ${f.label}" else f.label,
                            { controller.selectPlayerFrame(selectedPid, f.id) },
                            outlined = profile.selectedFrameId != f.id,
                            enabled = unlocked,
                        )
                    }
                }
            }
        }

        item {
            val modes = listOf(
                LeaderboardMode.ALLTIME to "All-Time",
                LeaderboardMode.SEASON to "Season",
                LeaderboardMode.RECENT_30D to "30d",
                LeaderboardMode.EFFICIENCY to "Efficiency",
                LeaderboardMode.forGame("wizard") to "Wizard",
            )
            val allParticipants = state.players.filterNot { it.isDeleted }.map {
                NexScoreGamificationOps.ensureProfile(state.gamificationProfiles, it.id, it.name)
            }
            val result = NexScoreGamificationOps.engine.buildLeaderboard(state.leaderboardMode, profile, allParticipants)
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
                Text("GDPR-Reciprocal XP Leaderboard", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(modes) { (m, label) ->
                        NexScoreFocusButton(label, { controller.setLeaderboardMode(m) }, outlined = state.leaderboardMode != m)
                    }
                }
                if (!result.visible) {
                    Text(result.reason ?: "Opt in to view rankings.", color = NexScorePalette.Amber, fontSize = 12.sp)
                } else if (result.entries.isEmpty()) {
                    Text("No eligible matches yet.", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                } else {
                    result.entries.forEach { e ->
                        Text(
                            "#${e.rank} ${if (e.isMe) "★ " else ""}${e.displayName} · Lvl ${e.level} · ${e.score.toInt()} pts · ${e.achievementsCount} ach",
                            color = if (e.isMe) NexScorePalette.Amber else NexScorePalette.TextPrimary,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        item {
            Text(
                "Achievements (${profile.unlockedAchievements.size}/${NexScoreGamificationCatalog.ACHIEVEMENTS.size})",
                color = NexScorePalette.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        items(NexScoreGamificationCatalog.ACHIEVEMENTS.take(24), key = { it.id }) { ach ->
            val unlocked = ach.id in profile.unlockedAchievements
            val badgeColor = when (ach.difficulty) {
                AchievementDifficulty.EASY -> NexScorePalette.Emerald
                AchievementDifficulty.MEDIUM -> NexScorePalette.Cyan
                AchievementDifficulty.HARD -> NexScorePalette.Amber
                AchievementDifficulty.LEGENDARY -> NexScorePalette.Rose
            }
            NexScorePanel(isTv = isTv, selected = unlocked, accentColor = if (unlocked) badgeColor else NexScorePalette.BorderIdle) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${if (unlocked) "🏆 " else "🔒 "}${ach.title}", color = if (unlocked) NexScorePalette.TextPrimary else NexScorePalette.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(ach.description, color = NexScorePalette.TextSecondary, fontSize = 11.sp)
                    }
                    NexScoreBadge("${ach.difficulty.name} +${ach.expReward}", badgeColor)
                }
            }
        }
    }
}

/** TV-friendly game-end XP breakdown & level-up celebration overlay. */
@Composable
internal fun GameEndXpOverlay(
    award: XpAwardBanner,
    isTv: Boolean,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(if (isTv) 48.dp else 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        NexScorePanel(isTv = isTv, accentColor = if (award.leveledUp) NexScorePalette.Amber else NexScorePalette.Emerald) {
            Text(
                if (award.leveledUp) "LEVEL UP! Level ${award.newLevel}" else "Match Complete · +${award.breakdown.totalXp} XP",
                color = if (award.leveledUp) NexScorePalette.Amber else NexScorePalette.Emerald,
                fontSize = if (isTv) 28.sp else 20.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text("${award.playerName} · ${award.gameId.uppercase()}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(
                "Base +${award.breakdown.basePlayXp} · Win +${award.breakdown.winBonusXp} · Podium +${award.breakdown.podiumBonusXp} · Perf +${award.breakdown.performanceBonusXp} · ×${"%.2f".format(award.breakdown.streakMultiplier)}",
                color = NexScorePalette.TextSecondary,
                fontSize = if (isTv) 15.sp else 12.sp,
            )
            if (award.cappedByDailyLimit) {
                Text("Daily visible level-up cap reached (quest & achievement XP kept permanently).", color = NexScorePalette.Cyan, fontSize = 12.sp)
            }
            award.unlockedAchievements.forEach { ach ->
                NexScoreBadge("🏆 ${ach.title} (+${ach.expReward} XP)", NexScorePalette.Amber)
            }
            award.completedQuests.forEach { q ->
                NexScoreBadge("✓ Quest: ${q.title} (+${q.expReward} XP)", NexScorePalette.Emerald)
            }
            NexScoreFocusButton("Continue", onDismiss, isTv = isTv, containerColor = NexScorePalette.Emerald)
        }
    }
}
