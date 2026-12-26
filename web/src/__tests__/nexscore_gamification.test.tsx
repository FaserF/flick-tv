// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AchievementToast } from "../components/nexscore/AchievementToast";
import { GameEndCelebrationModal } from "../components/nexscore/GameEndCelebrationModal";
import { GamificationPanel } from "../components/nexscore/GamificationPanel";
import {
  EXP_FACTOR,
  calculateLevel,
  computeOfflineSessionXp,
  createDefaultProfile,
  evaluateOfflineSession,
  getLevelThresholds,
  mergeGamificationProfiles,
} from "../lib/nexscore/gamification";

describe("NexScore Gamification (CUSM engine & UI)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    if (typeof localStorage !== "undefined") localStorage.clear();
  });

  it("matches server EXP_FACTOR=250 quadratic level curve & thresholds", () => {
    expect(EXP_FACTOR).toBe(250);
    expect(calculateLevel(0)).toBe(1);
    expect(calculateLevel(249)).toBe(1);
    expect(calculateLevel(250)).toBe(2);
    expect(calculateLevel(1000)).toBe(3);
    expect(calculateLevel(2250)).toBe(4);
    expect(getLevelThresholds(3)).toEqual({ currentMin: 1000, nextMin: 2250 });
  });

  it("computes deterministic XP breakdown & enforces duration/idempotency/privacy guards", () => {
    const bd = computeOfflineSessionXp({ category: "scoreboard", won: true, playerCount: 4, playStreak: 2, winStreak: 2 });
    expect(bd.base_xp).toBe(40);
    expect(bd.placement_bonus).toBe(60);
    expect(bd.multiplayer_scale).toBe(1.3);
    expect(bd.win_streak_bonus).toBe(10);
    expect(bd.total_xp).toBe(Math.round(100 * 1.3 * 1.05) + 10);

    const base = createDefaultProfile("p-1", "Alex");
    const shortRes = evaluateOfflineSession(base, { id: "s-short", gameId: "wizard", category: "scoreboard", won: true, playerCount: 2, durationSeconds: 10 });
    expect(shortRes.award.skipped).toBe(true);
    expect(shortRes.award.reason).toBe("session_too_short");

    const valid = evaluateOfflineSession(base, { id: "s-1", gameId: "wizard", category: "scoreboard", won: true, playerCount: 4, durationSeconds: 180 });
    expect(valid.award.skipped).toBeFalsy();
    expect(valid.award.xp_gained).toBeGreaterThan(0);
    expect(valid.award.unlocked_achievements.some((a) => a.id === "games_played_1")).toBe(true);

    const dup = evaluateOfflineSession(valid.profile, { id: "s-1", gameId: "wizard", category: "scoreboard", won: true, playerCount: 4, durationSeconds: 180 });
    expect(dup.award.skipped).toBe(true);
    expect(dup.award.reason).toBe("duplicate_session");

    const pure = { ...base, privacy: { ...base.privacy, gamification_enabled: false, leaderboard_opted_in: false } };
    const offRes = evaluateOfflineSession(pure, { id: "s-2", gameId: "wizard", category: "scoreboard", won: true, playerCount: 2, durationSeconds: 180 });
    expect(offRes.award.skipped).toBe(true);
    expect(offRes.award.reason).toBe("gamification_disabled");
  });

  it("merges gamification profiles monotonically by union of achievements & max XP", () => {
    const local = { ...createDefaultProfile("p-1", "Alex"), xp: 300, level: 2, unlocked_achievements: { games_played_1: "2026-01-01" } };
    const remote = { ...createDefaultProfile("p-1", "Alex"), xp: 800, level: 2, unlocked_achievements: { wins_1: "2026-01-02" } };
    const merged = mergeGamificationProfiles(local, remote);
    expect(merged.xp).toBe(800);
    expect(merged.unlocked_count).toBe(2);
    expect(merged.unlocked_achievements?.games_played_1).toBeTruthy();
    expect(merged.unlocked_achievements?.wins_1).toBeTruthy();
  });

  it("renders GamificationPanel with privacy reciprocity, 5 leaderboard modes & achievement filters", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({
        leaderboard_visible: true,
        mode: "alltime",
        rankings: [{ rank: 1, player_id: "p-1", display_name: "Alex", level: 3, xp: 1100, score: 1100, achievements_count: 4, selected_title: "rookie", selected_frame: "classic", is_me: true }],
      }), { status: 200 }),
    );
    const onProfileChange = vi.fn();
    const prof = createDefaultProfile("p-1", "Alex");

    render(<GamificationPanel profile={prof} onProfileChange={onProfileChange} offline={false} />);
    await waitFor(() => expect(screen.getByText("1100 XP")).toBeTruthy());

    for (const label of ["All-Time", "Season", "30d", "Efficiency", "Per-Game"]) {
      expect(screen.getByRole("tab", { name: label })).toBeTruthy();
    }

    fireEvent.click(screen.getByRole("tab", { name: "Per-Game" }));
    expect(screen.getByLabelText("Leaderboard game filter")).toBeTruthy();

    fireEvent.click(screen.getByLabelText("Enable gamification"));
    expect(onProfileChange).toHaveBeenCalledWith(
      expect.objectContaining({
        privacy: expect.objectContaining({ gamification_enabled: false, leaderboard_opted_in: false }),
      }),
    );
  });

  it("renders GameEndCelebrationModal & AchievementToast portals cleanly", () => {
    const base = createDefaultProfile("p-1", "Alex");
    const { award } = evaluateOfflineSession(base, { id: "s-cel", gameId: "wizard", category: "scoreboard", won: true, playerCount: 4, durationSeconds: 200 });
    const onClose = vi.fn();
    render(<GameEndCelebrationModal award={award} gameTitle="Wizard" onClose={onClose} />);
    expect(screen.getByRole("dialog", { name: "Session complete celebration" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /Claim XP/i }));
    expect(onClose).toHaveBeenCalledTimes(1);

    const dismiss = vi.fn();
    render(<AchievementToast achievement={award.unlocked_achievements[0]} onClose={dismiss} />);
    expect(screen.getByRole("status")).toBeTruthy();
    fireEvent.click(screen.getByLabelText("Dismiss achievement toast"));
    expect(dismiss).toHaveBeenCalledTimes(1);
  });
});
