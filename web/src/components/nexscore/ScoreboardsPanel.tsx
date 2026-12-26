// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Share2, Trophy, Users } from "lucide-react";
import { useI18n } from "../../i18n";
import { getScoreboardRuleSummary } from "../../lib/nexscore/engines";
import { SCOREBOARD_DEFINITIONS, type NexScoreGroup, type NexScorePlayer, type ScoreboardId } from "../../lib/nexscore/types";
import { ScoreboardsCardPanel } from "./ScoreboardsCardPanel";
import { ScoreboardsDiceMiscPanel } from "./ScoreboardsDiceMiscPanel";
import { ShareableScorecard } from "./ShareableScorecard";
import { VolleyballScoreboard } from "./VolleyballScoreboard";

export interface ScoreboardsPanelProps {
  players: NexScorePlayer[];
  groups?: NexScoreGroup[];
  initialScoreboard?: ScoreboardId;
  onSaveSession?: (gameId: string, title: string, scores: Record<string, number>, lowestWins?: boolean) => void;
}

export function ScoreboardsPanel({
  players,
  groups = [],
  initialScoreboard = "volleyball",
  onSaveSession,
}: ScoreboardsPanelProps) {
  const { t } = useI18n();
  const [active, setActive] = useState<ScoreboardId>(initialScoreboard);
  const [selectedIds, setSelectedIds] = useState<string[]>(() => players.slice(0, Math.min(4, players.length)).map((p) => p.id));
  const [dartStart, setDartStart] = useState<301 | 501>(501);
  const [dartScores, setDartScores] = useState<Record<string, number>>(() =>
    Object.fromEntries(players.map((p) => [p.id, 501])),
  );
  const [totals, setTotals] = useState<Record<string, number>>(() =>
    Object.fromEntries(players.map((p) => [p.id, 0])),
  );
  const [shareOpen, setShareOpen] = useState(false);

  // Sync roster if players list changes
  useEffect(() => {
    setSelectedIds((prev) => {
      const valid = prev.filter((id) => players.some((p) => p.id === id));
      return valid.length > 0 ? valid.slice(0, 16) : players.slice(0, Math.min(4, players.length)).map((p) => p.id);
    });
  }, [players]);

  const activeDef = SCOREBOARD_DEFINITIONS.find((s) => s.id === active) ?? SCOREBOARD_DEFINITIONS[0];
  const roster = players.filter((p) => selectedIds.includes(p.id)).slice(0, 16);
  const effectiveRoster = roster.length > 0 ? roster : players.slice(0, 4);

  const switchScoreboard = (next: ScoreboardId) => {
    setActive(next);
    // Reset totals cleanly on game switch so stale scores never bleed across games
    setTotals(Object.fromEntries(players.map((p) => [p.id, 0])));
    setDartScores(Object.fromEntries(players.map((p) => [p.id, dartStart])));
  };

  const togglePlayer = (id: string) => {
    setSelectedIds((prev) => {
      if (prev.includes(id)) return prev.length > 1 ? prev.filter((x) => x !== id) : prev;
      return prev.length < 16 ? [...prev, id] : prev;
    });
  };

  const loadGroup = (groupId: string) => {
    const g = groups.find((x) => x.id === groupId);
    if (!g) return;
    const valid = g.playerIds.filter((id) => players.some((p) => p.id === id)).slice(0, 16);
    if (valid.length > 0) setSelectedIds(valid);
  };

  const isCardGame = active === "wizard" || active === "schafkopf" || active === "arschloch" || active === "phase10" || active === "romme";
  const isDiceOrMisc = active === "qwixx" || active === "kniffel" || active === "darts" || active === "generic";
  const isVolley = active === "volleyball" || active === "volleyball_beach";
  const lowestWins = active === "darts" || active === "romme" || active === "phase10";

  const currentScores = active === "darts" ? dartScores : totals;
  const shareRows = effectiveRoster.map((p) => ({ name: p.name, score: currentScores[p.id] ?? 0 }));

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("nexscore.cat_scoreboards")}>
        {SCOREBOARD_DEFINITIONS.map((sb) => (
          <button
            key={sb.id}
            role="tab"
            type="button"
            data-scoreboard-id={sb.id}
            aria-selected={active === sb.id}
            onClick={() => switchScoreboard(sb.id)}
            className={`rounded-xl px-2.5 py-1.5 text-xs font-medium transition ${
              active === sb.id
                ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            {sb.title}
          </button>
        ))}
      </div>

      {/* Dynamic player roster (up to 16) + PlayerGroup loader */}
      {!isVolley && (
        <div className="flex flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/40 px-3 py-2 text-xs">
          <span className="inline-flex items-center gap-1 font-semibold text-text-muted">
            <Users className="h-3.5 w-3.5" aria-hidden="true" />
            Roster ({effectiveRoster.length}/16):
          </span>
          {players.slice(0, 16).map((p) => {
            const on = selectedIds.includes(p.id);
            return (
              <button
                key={p.id}
                type="button"
                aria-pressed={on}
                onClick={() => togglePlayer(p.id)}
                className={`rounded-lg px-2 py-0.5 text-[11px] font-medium transition ${
                  on ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/35" : "border border-border bg-bg/50 text-text-muted"
                }`}
              >
                {p.name}
              </button>
            );
          })}
          {groups.length > 0 && (
            <select
              aria-label="Load player group"
              defaultValue=""
              onChange={(e) => { if (e.target.value) loadGroup(e.target.value); }}
              className="ml-auto rounded-lg border border-border bg-bg px-2 py-1 text-[11px] text-text"
            >
              <option value="">Load Group…</option>
              {groups.map((g) => <option key={g.id} value={g.id}>{g.name} ({g.playerIds.length})</option>)}
            </select>
          )}
        </div>
      )}

      <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{activeDef.title}</h2>
            <p className="text-xs text-text-muted">{getScoreboardRuleSummary(active)}</p>
          </div>
          {!isVolley && (
            <div className="flex flex-wrap gap-1.5">
              <button
                type="button"
                onClick={() => setShareOpen(true)}
                className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-2.5 py-1.5 text-xs text-text hover:bg-surface-2"
              >
                <Share2 className="h-3.5 w-3.5" aria-hidden="true" /> Scorecard
              </button>
              {onSaveSession && (
                <button
                  type="button"
                  onClick={() =>
                    onSaveSession(
                      `sb-${active}`,
                      activeDef.title,
                      Object.fromEntries(effectiveRoster.map((p) => [p.id, currentScores[p.id] ?? 0])),
                      lowestWins,
                    )
                  }
                  className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500/20 px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-sky-400/30 hover:bg-sky-500/30"
                >
                  <Trophy className="h-3.5 w-3.5" aria-hidden="true" />
                  Save Session
                </button>
              )}
            </div>
          )}
        </div>

        {isVolley && (
          <VolleyballScoreboard
            initialPreset={active === "volleyball_beach" ? "beach" : "dvv"}
            onRecordResult={
              onSaveSession ? (scores) => onSaveSession(`sb-${active}`, activeDef.title, scores) : undefined
            }
          />
        )}

        {isCardGame && (
          <ScoreboardsCardPanel
            active={active}
            roster={effectiveRoster}
            totals={totals}
            onTotalsChange={setTotals}
          />
        )}

        {isDiceOrMisc && (
          <ScoreboardsDiceMiscPanel
            active={active}
            roster={effectiveRoster}
            totals={totals}
            onTotalsChange={setTotals}
            dartStart={dartStart}
            dartScores={dartScores}
            onDartChange={(start, scores) => {
              setDartStart(start);
              setDartScores(scores);
            }}
          />
        )}
      </div>

      <ShareableScorecard open={shareOpen} title={activeDef.title} scores={shareRows} onClose={() => setShareOpen(false)} />
    </div>
  );
}
