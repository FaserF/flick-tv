// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Award, CheckCircle2, Sparkles, Trophy } from "lucide-react";
import { getLevelThresholds } from "../../lib/nexscore/gamification";
import { playFanfare, prefersReducedMotion } from "../../lib/nexscore/sfx";
import type { GamificationSessionAward } from "../../lib/nexscore/types";

interface ConfettiDot {
  left: number;
  delay: number;
  duration: number;
  size: number;
  color: string;
}

const CONFETTI_COLORS = ["bg-pink-500", "bg-cyan-400", "bg-yellow-400", "bg-emerald-400", "bg-purple-500", "bg-rose-500"];

const CELEBRATION_CSS = `
@keyframes nx-lvl-pulse { 0%, 100% { transform: scale(1) rotate(-2deg); } 50% { transform: scale(1.06) rotate(2deg); } }
@keyframes nx-lvl-fall { 0% { transform: translateY(-5vh) rotate(0deg); opacity: 1; } 100% { transform: translateY(105vh) rotate(720deg); opacity: 0; } }
@keyframes nx-lvl-rise { 0% { transform: scale(0.92) translateY(20px); opacity: 0; } 100% { transform: scale(1) translateY(0); opacity: 1; } }
`;

function getRankFlavor(level: number): { title: string; subtitle: string } {
  if (level <= 4) return { title: "Table Rookie Rising", subtitle: "Solid start! Keep playing to unlock titles & frames." };
  if (level <= 9) return { title: "Game Night Operator", subtitle: "Your leaderboard efficiency is heating up." };
  if (level <= 14) return { title: "Tabletop Tactician", subtitle: "Consistent strategy across decks & scoreboards." };
  if (level <= 20) return { title: "House Champion", subtitle: "Commanding every table in the suite." };
  return { title: "NexScore Legend", subtitle: "Peak tabletop mastery achieved." };
}

export function GameEndCelebrationModal({
  award,
  gameTitle,
  onClose,
}: {
  award: GamificationSessionAward | null;
  gameTitle: string;
  onClose: () => void;
}) {
  const reduced = prefersReducedMotion();
  const [fillPct, setFillPct] = useState(0);
  const [confetti, setConfetti] = useState<ConfettiDot[]>([]);

  const leveledUp = Boolean(award && award.level_after > award.level_before);
  const thresholds = award ? getLevelThresholds(award.level_after) : { currentMin: 0, nextMin: 250 };
  const targetPct = award
    ? Math.min(100, Math.max(0, Math.round(((award.xp_total - thresholds.currentMin) / Math.max(1, thresholds.nextMin - thresholds.currentMin)) * 100)))
    : 0;

  useEffect(() => {
    if (!award || award.skipped) return;
    playFanfare();
    const t = window.setTimeout(() => setFillPct(targetPct), reduced ? 0 : 80);
    if (!reduced && (leveledUp || award.unlocked_achievements.length > 0)) {
      const list = Array.from({ length: 32 }).map(() => ({
        left: Math.random() * 100,
        delay: Math.random() * 1.4,
        duration: 2.2 + Math.random() * 2.2,
        size: 6 + Math.random() * 7,
        color: CONFETTI_COLORS[Math.floor(Math.random() * CONFETTI_COLORS.length)],
      }));
      setConfetti(list);
    } else {
      setConfetti([]);
    }
    return () => window.clearTimeout(t);
  }, [award, targetPct, reduced, leveledUp]);

  useEffect(() => {
    if (!award || award.skipped) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [award, onClose]);

  if (!award || award.skipped) return null;

  const flavor = getRankFlavor(award.level_after);
  const b = award.breakdown;

  const content = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Session complete celebration"
      data-celebration-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center overflow-hidden bg-bg/85 p-4 backdrop-blur-md"
    >
      {!reduced && <style>{CELEBRATION_CSS}</style>}
      {!reduced && confetti.length > 0 && (
        <div aria-hidden="true" className="pointer-events-none absolute inset-0 overflow-hidden">
          {confetti.map((item, i) => (
            <div
              key={i}
              className={`absolute rounded-sm ${item.color}`}
              style={{
                left: `${item.left}%`,
                top: "-5%",
                width: `${item.size}px`,
                height: `${item.size * 0.6}px`,
                animation: `nx-lvl-fall ${item.duration}s linear ${item.delay}s infinite`,
              }}
            />
          ))}
        </div>
      )}

      <div
        className="relative z-10 flex w-full max-w-md flex-col items-center space-y-4 rounded-3xl border border-sky-400/40 bg-surface p-6 text-center shadow-2xl"
        style={reduced ? undefined : { animation: "nx-lvl-rise 0.35s ease-out forwards" }}
      >
        <div className="inline-flex items-center gap-1.5 rounded-full bg-sky-500/15 px-3 py-1 text-[11px] font-semibold uppercase tracking-wide text-accent-text">
          <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
          {leveledUp ? "Level Up!" : gameTitle}
        </div>

        <div
          className="flex h-28 w-28 flex-col items-center justify-center rounded-full bg-gradient-to-tr from-pink-500 via-purple-600 to-cyan-400 p-1"
          style={reduced ? undefined : { animation: "nx-lvl-pulse 2.2s infinite" }}
        >
          <div className="flex h-full w-full flex-col items-center justify-center rounded-full bg-surface">
            <span className="text-[10px] font-semibold uppercase tracking-widest text-text-muted">Level</span>
            <span className="font-mono text-4xl font-black text-accent-text">{award.level_after}</span>
            <span className="text-[10px] font-semibold text-ok">+{award.xp_gained} XP</span>
          </div>
        </div>

        <div>
          <h2 className="text-lg font-bold text-text">{flavor.title}</h2>
          <p className="text-xs text-text-muted">{flavor.subtitle}</p>
        </div>

        <div className="w-full space-y-1">
          <div className="flex justify-between font-mono text-[10px] text-text-muted">
            <span>{award.xp_total} XP</span>
            <span>Next: {thresholds.nextMin} XP</span>
          </div>
          <div className="h-2.5 w-full overflow-hidden rounded-full bg-surface-2">
            <div
              className="h-full rounded-full bg-gradient-to-r from-sky-500 via-purple-500 to-emerald-400 transition-all duration-700"
              style={{ width: `${fillPct}%` }}
            />
          </div>
        </div>

        <div className="grid w-full grid-cols-2 gap-1.5 rounded-2xl border border-border bg-bg/60 p-3 text-left text-[11px]">
          <span className="text-text-muted">Base XP: <b className="font-mono text-text">+{b.base_xp}</b></span>
          <span className="text-text-muted">Placement: <b className="font-mono text-text">+{b.placement_bonus}</b></span>
          <span className="text-text-muted">Multiplayer: <b className="font-mono text-text">×{b.multiplayer_scale}</b></span>
          <span className="text-text-muted">Streak: <b className="font-mono text-text">×{b.play_streak_multiplier} (+{b.win_streak_bonus})</b></span>
        </div>

        {award.unlocked_achievements.length > 0 && (
          <div className="w-full space-y-1 rounded-2xl border border-amber-400/35 bg-amber-500/10 p-2.5 text-left text-xs">
            <div className="flex items-center gap-1 font-semibold text-warn"><Award className="h-3.5 w-3.5" /> Unlocked Achievements</div>
            {award.unlocked_achievements.map((a) => (
              <div key={a.id} className="flex justify-between text-[11px]">
                <span className="text-text">{a.title}</span>
                <span className="font-mono text-warn">+{a.exp_reward} XP</span>
              </div>
            ))}
          </div>
        )}

        {award.completed_quests.length > 0 && (
          <div className="w-full space-y-1 rounded-2xl border border-emerald-400/35 bg-emerald-500/10 p-2.5 text-left text-xs">
            <div className="flex items-center gap-1 font-semibold text-ok"><CheckCircle2 className="h-3.5 w-3.5" /> Quests Complete</div>
            {award.completed_quests.map((q) => (
              <div key={q.id} className="flex justify-between text-[11px]">
                <span className="text-text">{q.title}</span>
                <span className="font-mono text-ok">+{q.exp_reward} XP</span>
              </div>
            ))}
          </div>
        )}

        {award.level_capped && (
          <p className="text-[11px] text-warn">Daily level-up cap reached (max 3/day). Extra progress resumes tomorrow!</p>
        )}

        <button
          type="button"
          onClick={onClose}
          className="inline-flex w-full items-center justify-center gap-1.5 rounded-2xl bg-sky-500 py-2.5 text-xs font-bold uppercase tracking-wide text-on-accent hover:bg-sky-400"
        >
          <Trophy className="h-4 w-4" aria-hidden="true" />
          Claim XP &amp; Continue
        </button>
      </div>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
