// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Award, CheckCircle2, Flame, Lock, Shield, Sparkles, Trophy } from "lucide-react";
import { fetchGamificationLeaderboard, patchGamificationPreferences } from "../../lib/nexscore/gamification";
import {
  NEXSCORE_CATALOG,
  type GamificationLeaderboardMode,
  type GamificationLeaderboardResponse,
  type GamificationProfile,
} from "../../lib/nexscore/types";

const LEADERBOARD_MODES: Array<{ id: GamificationLeaderboardMode; label: string }> = [
  { id: "alltime", label: "All-Time" },
  { id: "season", label: "Season" },
  { id: "recent30d", label: "30d" },
  { id: "efficiency", label: "Efficiency" },
  { id: "game", label: "Per-Game" },
];

const RARITIES = ["all", "Easy", "Medium", "Hard", "Legendary"] as const;

export function GamificationPanel({
  profile,
  onProfileChange,
  offline,
}: {
  profile: GamificationProfile;
  onProfileChange: (next: GamificationProfile) => void;
  offline: boolean;
}) {
  const [lbMode, setLbMode] = useState<GamificationLeaderboardMode>("alltime");
  const [lbGameId, setLbGameId] = useState<string>("wizard");
  const [leaderboard, setLeaderboard] = useState<GamificationLeaderboardResponse | null>(null);
  const [statusFilter, setStatusFilter] = useState<"all" | "unlocked" | "locked">("all");
  const [catFilter, setCatFilter] = useState<string>("all");
  const [rarityFilter, setRarityFilter] = useState<string>("all");
  const [notice, setNotice] = useState<string | null>(null);

  const loadLb = useCallback(async () => {
    const res = await fetchGamificationLeaderboard({
      mode: lbMode,
      gameId: lbMode === "game" ? lbGameId : undefined,
      requesterId: profile.player_id,
    });
    setLeaderboard(res);
  }, [lbMode, lbGameId, profile.player_id]);

  useEffect(() => {
    if (!profile.privacy.gamification_enabled || !profile.privacy.leaderboard_opted_in) {
      setLeaderboard({
        leaderboard_visible: false,
        mode: lbMode,
        reason: "Opt in to gamification and leaderboards to view rankings.",
        rankings: [],
      });
      return;
    }
    void loadLb();
  }, [lbMode, lbGameId, profile.privacy.gamification_enabled, profile.privacy.leaderboard_opted_in, loadLb]);

  const categories = useMemo(
    () => ["all", ...Array.from(new Set(profile.achievements.map((a) => a.category)))],
    [profile.achievements],
  );

  const filteredAchievements = useMemo(
    () =>
      profile.achievements.filter((a) => {
        if (statusFilter === "unlocked" && !a.unlocked) return false;
        if (statusFilter === "locked" && a.unlocked) return false;
        if (catFilter !== "all" && a.category !== catFilter) return false;
        if (rarityFilter !== "all" && a.rarity !== rarityFilter) return false;
        return true;
      }),
    [profile.achievements, statusFilter, catFilter, rarityFilter],
  );

  const updatePref = async (updates: Partial<GamificationProfile["privacy"]> & Partial<GamificationProfile["cosmetics"]>) => {
    const nextPrivacy = { ...profile.privacy };
    if ("gamification_enabled" in updates) {
      nextPrivacy.gamification_enabled = Boolean(updates.gamification_enabled);
      if (!nextPrivacy.gamification_enabled) nextPrivacy.leaderboard_opted_in = false;
    }
    if ("leaderboard_opted_in" in updates && nextPrivacy.gamification_enabled) {
      nextPrivacy.leaderboard_opted_in = Boolean(updates.leaderboard_opted_in);
    }
    if ("show_stats" in updates) nextPrivacy.show_stats = Boolean(updates.show_stats);
    const nextCosmetics = {
      selected_title: updates.selected_title ?? profile.cosmetics.selected_title,
      selected_frame: updates.selected_frame ?? profile.cosmetics.selected_frame,
      selected_avatar: updates.selected_avatar ?? profile.cosmetics.selected_avatar,
    };
    onProfileChange({ ...profile, privacy: nextPrivacy, cosmetics: nextCosmetics });
    const res = await patchGamificationPreferences(profile.player_id, updates);
    setNotice(res.offline ? "Preferences saved locally (offline)." : "Preferences synced with hub.");
  };

  const titleLabel = profile.unlocked_titles.find((t) => t.id === profile.cosmetics.selected_title)?.label ?? profile.cosmetics.selected_title;
  const frameLabel = profile.unlocked_frames.find((f) => f.id === profile.cosmetics.selected_frame)?.label ?? profile.cosmetics.selected_frame;

  return (
    <div className="space-y-4">
      {/* Hero Career Card */}
      <div className="rounded-2xl border border-sky-400/35 bg-surface/60 p-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="flex h-14 w-14 flex-col items-center justify-center rounded-2xl bg-gradient-to-tr from-sky-500 to-violet-500 text-on-accent shadow-md">
              <span className="text-[9px] font-semibold uppercase opacity-90">LVL</span>
              <span className="font-mono text-xl font-black leading-none">{profile.level}</span>
            </div>
            <div>
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="text-base font-bold text-text">{profile.display_name}</h2>
                <span className="rounded-full bg-sky-500/15 px-2 py-0.5 text-[10px] font-semibold text-accent-text">{titleLabel}</span>
                <span className="rounded-full border border-border bg-bg/60 px-2 py-0.5 text-[10px] text-text-muted">{frameLabel}</span>
              </div>
              <p className="text-xs text-text-muted">
                {profile.xp} XP · {profile.unlocked_count}/{profile.total_achievements} achievements
                {offline ? " · Offline profile" : ""}
              </p>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-3 text-xs">
            <span className="inline-flex items-center gap-1 rounded-xl bg-amber-500/15 px-2.5 py-1 font-semibold text-warn">
              <Flame className="h-3.5 w-3.5" aria-hidden="true" /> {profile.play_streak.current}d play
            </span>
            <span className="inline-flex items-center gap-1 rounded-xl bg-emerald-500/15 px-2.5 py-1 font-semibold text-ok">
              <Trophy className="h-3.5 w-3.5" aria-hidden="true" /> {profile.win_streak.current} win streak
            </span>
          </div>
        </div>
        <div className="mt-3 space-y-1">
          <div className="flex justify-between font-mono text-[10px] text-text-muted">
            <span>{profile.level_progress.current_min_xp} XP</span>
            <span>{profile.level_progress.progress_pct}% to Level {profile.level + 1}</span>
            <span>{profile.level_progress.next_level_xp} XP</span>
          </div>
          <div className="h-2.5 w-full overflow-hidden rounded-full bg-surface-2">
            <div
              className="h-full rounded-full bg-gradient-to-r from-sky-500 via-violet-500 to-emerald-400 transition-all"
              style={{ width: `${profile.level_progress.progress_pct}%` }}
            />
          </div>
        </div>
      </div>

      {/* Privacy & Pure Scoreboard Mode */}
      <div className="flex flex-wrap items-center gap-4 rounded-2xl border border-border bg-surface/50 p-3 text-xs">
        <span className="inline-flex items-center gap-1 font-semibold text-text">
          <Shield className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" /> Privacy
        </span>
        <label className="inline-flex items-center gap-1.5 text-text-muted">
          <input
            type="checkbox"
            aria-label="Enable gamification"
            checked={profile.privacy.gamification_enabled}
            onChange={(e) => void updatePref({ gamification_enabled: e.target.checked })}
          />
          <span>Gamification ({profile.privacy.gamification_enabled ? "On" : "Pure Scoreboard Mode"})</span>
        </label>
        <label className="inline-flex items-center gap-1.5 text-text-muted">
          <input
            type="checkbox"
            aria-label="Leaderboard opt-in"
            disabled={!profile.privacy.gamification_enabled}
            checked={profile.privacy.leaderboard_opted_in}
            onChange={(e) => void updatePref({ leaderboard_opted_in: e.target.checked })}
          />
          <span>Leaderboard opt-in</span>
        </label>
        <label className="inline-flex items-center gap-1.5 text-text-muted">
          <input
            type="checkbox"
            aria-label="Show detailed stats"
            checked={profile.privacy.show_stats}
            onChange={(e) => void updatePref({ show_stats: e.target.checked })}
          />
          <span>Show stats</span>
        </label>
        {notice && <span className="ml-auto text-[11px] text-accent-text">{notice}</span>}
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        {/* Daily Quests */}
        <div className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
          <h3 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Sparkles className="h-4 w-4 text-accent-text" aria-hidden="true" /> Daily Quests
          </h3>
          {profile.daily_quests.map((q) => (
            <div key={q.id} className="space-y-1 rounded-xl border border-border bg-bg/60 p-2.5 text-xs">
              <div className="flex items-center justify-between gap-2">
                <span className="flex items-center gap-1.5 font-semibold text-text">
                  {q.completed && <CheckCircle2 className="h-3.5 w-3.5 text-ok" aria-hidden="true" />}
                  {q.title}
                </span>
                <span className="font-mono text-[11px] text-ok">+{q.exp_reward} XP</span>
              </div>
              <p className="text-[11px] text-text-muted">{q.description} ({q.current_value}/{q.target_value})</p>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-surface-2">
                <div className="h-full rounded-full bg-emerald-400" style={{ width: `${q.progress_pct}%` }} />
              </div>
            </div>
          ))}
        </div>

        {/* Cosmetics */}
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4 text-xs">
          <h3 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Award className="h-4 w-4 text-warn" aria-hidden="true" /> Cosmetics
          </h3>
          <div className="space-y-1">
            <label className="text-text-muted">Title ({profile.unlocked_titles.length}/{profile.all_titles_count})</label>
            <select
              aria-label="Equipped title"
              value={profile.cosmetics.selected_title}
              onChange={(e) => void updatePref({ selected_title: e.target.value })}
              className="w-full rounded-xl border border-border bg-bg px-2.5 py-1.5 text-text"
            >
              {profile.unlocked_titles.map((t) => <option key={t.id} value={t.id}>{t.label} ({t.rarity})</option>)}
            </select>
          </div>
          <div className="space-y-1">
            <label className="text-text-muted">Avatar Frame ({profile.unlocked_frames.length}/{profile.all_frames_count})</label>
            <select
              aria-label="Equipped frame"
              value={profile.cosmetics.selected_frame}
              onChange={(e) => void updatePref({ selected_frame: e.target.value })}
              className="w-full rounded-xl border border-border bg-bg px-2.5 py-1.5 text-text"
            >
              {profile.unlocked_frames.map((f) => <option key={f.id} value={f.id}>{f.label} ({f.rarity})</option>)}
            </select>
          </div>
        </div>
      </div>

      {/* 5-Mode Privacy-Aware Leaderboard */}
      <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Trophy className="h-4 w-4 text-warn" aria-hidden="true" /> Leaderboard
          </h3>
          <div className="flex flex-wrap gap-1" role="tablist" aria-label="Leaderboard mode">
            {LEADERBOARD_MODES.map((m) => (
              <button
                key={m.id}
                role="tab"
                type="button"
                aria-selected={lbMode === m.id}
                onClick={() => setLbMode(m.id)}
                className={`rounded-lg px-2.5 py-1 font-semibold ${lbMode === m.id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/60 text-text-muted"}`}
              >
                {m.label}
              </button>
            ))}
          </div>
        </div>
        {lbMode === "game" && (
          <select aria-label="Leaderboard game filter" value={lbGameId} onChange={(e) => setLbGameId(e.target.value)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            {NEXSCORE_CATALOG.map((g) => {
              const id = g.scoreboardId ?? g.digitalId ?? g.deckId ?? "sudoku";
              return <option key={g.id} value={id}>{g.title}</option>;
            })}
          </select>
        )}
        {leaderboard && !leaderboard.leaderboard_visible ? (
          <div className="flex items-center gap-2 rounded-xl border border-dashed border-border bg-bg/60 p-4 text-text-muted">
            <Lock className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{leaderboard.reason ?? "Leaderboard hidden due to privacy settings."}</span>
          </div>
        ) : (leaderboard?.rankings ?? []).length === 0 ? (
          <p className="text-text-muted">No ranked hub entries yet for this mode.</p>
        ) : (
          <div className="space-y-1">
            {leaderboard?.rankings.map((row) => (
              <div key={row.player_id} className={`flex items-center justify-between rounded-xl border px-3 py-2 ${row.is_me ? "border-sky-400/50 bg-sky-500/10" : "border-border bg-bg/60"}`}>
                <div className="flex items-center gap-2">
                  <span className="font-mono font-bold text-text-muted">#{row.rank}</span>
                  <span className="font-semibold text-text">{row.display_name}</span>
                  <span className="text-[10px] text-text-muted">Lvl {row.level}</span>
                </div>
                <span className="font-mono font-bold text-accent-text">{lbMode === "alltime" ? `${row.xp} XP` : row.score}</span>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Achievement Showcase */}
      <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Award className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Achievements ({profile.unlocked_count}/{profile.total_achievements})
          </h3>
          <div className="flex flex-wrap gap-1.5">
            {(["all", "unlocked", "locked"] as const).map((s) => (
              <button
                key={s}
                type="button"
                aria-pressed={statusFilter === s}
                onClick={() => setStatusFilter(s)}
                className={`rounded-lg px-2 py-1 capitalize ${statusFilter === s ? "bg-sky-500/20 text-accent-text" : "border border-border bg-bg/60 text-text-muted"}`}
              >
                {s}
              </button>
            ))}
            <select aria-label="Achievement category filter" value={catFilter} onChange={(e) => setCatFilter(e.target.value)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              {categories.map((c) => <option key={c} value={c}>{c === "all" ? "All categories" : c}</option>)}
            </select>
            <select aria-label="Achievement rarity filter" value={rarityFilter} onChange={(e) => setRarityFilter(e.target.value)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              {RARITIES.map((r) => <option key={r} value={r}>{r === "all" ? "All rarities" : r}</option>)}
            </select>
          </div>
        </div>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {filteredAchievements.map((a) => (
            <div key={a.id} className={`space-y-1 rounded-xl border p-2.5 ${a.unlocked ? "border-amber-400/45 bg-amber-500/10" : "border-border bg-bg/60 opacity-85"}`}>
              <div className="flex items-center justify-between gap-2">
                <span className="font-semibold text-text">{a.secret && !a.unlocked ? "Secret Achievement" : a.title}</span>
                <span className="rounded bg-surface-2 px-1.5 py-0.5 text-[10px] text-text-muted">{a.rarity}</span>
              </div>
              <p className="text-[11px] text-text-muted">{a.secret && !a.unlocked ? "Keep playing to discover." : a.description}</p>
              <div className="flex items-center justify-between text-[10px] font-mono text-text-muted">
                <span>{a.unlocked ? "Unlocked" : `${a.progress_pct ?? 0}%`}</span>
                <span className="text-ok">+{a.exp_reward} XP</span>
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
