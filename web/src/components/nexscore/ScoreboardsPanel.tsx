// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { RotateCcw, Trophy } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  applyDartsThrow,
  getDartsCheckout,
  getScoreboardRuleSummary,
  scoreKniffelTotal,
  scoreQwixxTotal,
  scoreRommeHand,
  scoreSchafkopfHand,
  scoreTableTennisWon,
  scoreWizardRound,
} from "../../lib/nexscore/engines";
import { SCOREBOARD_DEFINITIONS, type NexScorePlayer, type ScoreboardId } from "../../lib/nexscore/types";
import { VolleyballScoreboard } from "./VolleyballScoreboard";

export interface ScoreboardsPanelProps {
  players: NexScorePlayer[];
  initialScoreboard?: ScoreboardId;
  onSaveSession?: (gameId: string, title: string, scores: Record<string, number>) => void;
}

export function ScoreboardsPanel({
  players,
  initialScoreboard = "volleyball",
  onSaveSession,
}: ScoreboardsPanelProps) {
  const { t } = useI18n();
  const [active, setActive] = useState<ScoreboardId>(initialScoreboard);
  const [dartStart, setDartStart] = useState<301 | 501>(501);
  const [dartScores, setDartScores] = useState<Record<string, number>>(() =>
    Object.fromEntries(players.slice(0, 4).map((p) => [p.id, 501])),
  );
  const [dartInput, setDartInput] = useState("60");
  const [dartNote, setDartNote] = useState<string | null>(null);

  const [ttPoints, setTtPoints] = useState({ a: 0, b: 0 });
  const [totals, setTotals] = useState<Record<string, number>>(() =>
    Object.fromEntries(players.slice(0, 4).map((p) => [p.id, 0])),
  );
  const [deltaA, setDeltaA] = useState("1");
  const [deltaB, setDeltaB] = useState("1");
  const [roundFlag, setRoundFlag] = useState(false);

  const activeDef = SCOREBOARD_DEFINITIONS.find((s) => s.id === active) ?? SCOREBOARD_DEFINITIONS[0];
  const roster = players.slice(0, 4);

  const resetDarts = (start: 301 | 501) => {
    setDartStart(start);
    setDartScores(Object.fromEntries(roster.map((p) => [p.id, start])));
    setDartNote(null);
  };

  const throwDarts = (pid: string) => {
    const val = Math.max(0, Math.min(180, Number(dartInput) || 0));
    const cur = dartScores[pid] ?? dartStart;
    const res = applyDartsThrow(cur, val, true);
    setDartScores((prev) => ({ ...prev, [pid]: res.next }));
    if (res.bust) setDartNote("BUST! Score unchanged (double-out rule).");
    else if (res.finished) setDartNote("Checkout! Leg finished.");
    else setDartNote(null);
  };

  const applyQuickRound = (pid: string) => {
    const a = Number(deltaA) || 0;
    const b = Number(deltaB) || 0;
    let inc = a;
    if (active === "wizard") inc = scoreWizardRound(a, b);
    else if (active === "schafkopf") inc = scoreSchafkopfHand("sauspiel", roundFlag);
    else if (active === "kniffel") inc = scoreKniffelTotal(a, b).total;
    else if (active === "qwixx") inc = scoreQwixxTotal([a, b, 0, 0], roundFlag ? 1 : 0);
    else if (active === "romme") inc = scoreRommeHand(a, roundFlag);
    else if (active === "phase10") inc = a;
    setTotals((prev) => ({ ...prev, [pid]: (prev[pid] ?? 0) + inc }));
  };

  const ttWinner = scoreTableTennisWon(ttPoints.a, ttPoints.b);
  const ttServer = Math.floor((ttPoints.a + ttPoints.b) / 2) % 2 === 0 ? "A" : "B";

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
            onClick={() => setActive(sb.id)}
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

      <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{activeDef.title}</h2>
            <p className="text-xs text-text-muted">{getScoreboardRuleSummary(active)}</p>
          </div>
          {onSaveSession && active !== "volleyball" && (
            <button
              type="button"
              onClick={() =>
                onSaveSession(
                  `sb-${active}`,
                  activeDef.title,
                  active === "darts" ? dartScores : active === "table_tennis" ? { teamA: ttPoints.a, teamB: ttPoints.b } : totals,
                )
              }
              className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500/20 px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-sky-400/30 hover:bg-sky-500/30"
            >
              <Trophy className="h-3.5 w-3.5" aria-hidden="true" />
              Save Session
            </button>
          )}
        </div>

        {active === "volleyball" && (
          <VolleyballScoreboard
            onRecordResult={
              onSaveSession ? (scores) => onSaveSession("sb-volleyball", "Volleyball", scores) : undefined
            }
          />
        )}

        {active === "darts" && (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              {([301, 501] as const).map((start) => (
                <button
                  key={start}
                  type="button"
                  aria-pressed={dartStart === start}
                  onClick={() => resetDarts(start)}
                  className={`rounded-xl px-3 py-1.5 text-xs font-semibold ${
                    dartStart === start ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/70 text-text-muted"
                  }`}
                >
                  {start}
                </button>
              ))}
              <input
                type="number"
                min={0}
                max={180}
                value={dartInput}
                aria-label="Throw score"
                onChange={(e) => setDartInput(e.target.value)}
                className="w-24 rounded-xl border border-border bg-bg/70 px-3 py-1.5 font-mono text-xs text-text"
              />
              {dartNote && <span className="text-xs font-medium text-warn">{dartNote}</span>}
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              {roster.map((p) => {
                const rem = dartScores[p.id] ?? dartStart;
                const checkout = getDartsCheckout(rem);
                return (
                  <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-3">
                    <div>
                      <div className="text-xs font-semibold text-text">{p.name}</div>
                      <div className="font-mono text-2xl font-bold text-text">{rem}</div>
                      {checkout && <div className="text-[11px] font-medium text-ok">Checkout: {checkout}</div>}
                    </div>
                    <button
                      type="button"
                      onClick={() => throwDarts(p.id)}
                      className="rounded-xl bg-emerald-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-emerald-400"
                    >
                      -{dartInput || 0}
                    </button>
                  </div>
                );
              })}
            </div>
          </div>
        )}

        {active === "table_tennis" && (
          <div className="space-y-3">
            <div className="grid grid-cols-2 gap-3">
              {(["a", "b"] as const).map((side) => {
                const label = side === "a" ? "Player A" : "Player B";
                const serving = ttServer === side.toUpperCase();
                return (
                  <div key={side} className="space-y-2 rounded-xl border border-border bg-bg/60 p-4 text-center">
                    <div className="text-xs font-semibold text-text">
                      {label} {serving && <span className="ml-1 text-[10px] text-ok">• SERVE</span>}
                    </div>
                    <div className="font-mono text-4xl font-bold text-text">{ttPoints[side]}</div>
                    <button
                      type="button"
                      onClick={() => setTtPoints((prev) => ({ ...prev, [side]: prev[side] + 1 }))}
                      className="w-full rounded-xl bg-emerald-500 py-1.5 text-xs font-semibold text-on-accent"
                    >
                      +1 Point
                    </button>
                  </div>
                );
              })}
            </div>
            <div className="flex items-center justify-between text-xs text-text-muted">
              <span>{ttWinner ? `Set won by Player ${ttWinner}!` : "First to 11, win by 2."}</span>
              <button
                type="button"
                onClick={() => setTtPoints({ a: 0, b: 0 })}
                className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 hover:text-text"
              >
                <RotateCcw className="h-3 w-3" aria-hidden="true" /> Reset
              </button>
            </div>
          </div>
        )}

        {active !== "volleyball" && active !== "darts" && active !== "table_tennis" && (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2 text-xs">
              <input
                type="number"
                value={deltaA}
                aria-label="Primary round input"
                onChange={(e) => setDeltaA(e.target.value)}
                className="w-20 rounded-xl border border-border bg-bg/70 px-2.5 py-1.5 font-mono text-text"
                placeholder={active === "wizard" ? "Bid" : "Pts"}
              />
              {(active === "wizard" || active === "kniffel" || active === "qwixx") && (
                <input
                  type="number"
                  value={deltaB}
                  aria-label="Secondary round input"
                  onChange={(e) => setDeltaB(e.target.value)}
                  className="w-20 rounded-xl border border-border bg-bg/70 px-2.5 py-1.5 font-mono text-text"
                  placeholder={active === "wizard" ? "Tricks" : "Bonus"}
                />
              )}
              {(active === "schafkopf" || active === "qwixx" || active === "romme") && (
                <label className="inline-flex items-center gap-1.5 text-text-muted">
                  <input type="checkbox" checked={roundFlag} onChange={(e) => setRoundFlag(e.target.checked)} />
                  <span>{active === "schafkopf" ? "Won" : active === "romme" ? "Hand-Rommé (×2)" : "Penalty -5"}</span>
                </label>
              )}
              <button
                type="button"
                onClick={() => setTotals(Object.fromEntries(roster.map((p) => [p.id, 0])))}
                className="ml-auto inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-2.5 py-1.5 text-text-muted hover:text-text"
              >
                <RotateCcw className="h-3 w-3" aria-hidden="true" /> Reset
              </button>
            </div>

            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              {roster.map((p) => (
                <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-3">
                  <div>
                    <div className="text-xs font-semibold text-text">{p.name}</div>
                    <div className="font-mono text-2xl font-bold text-text">{totals[p.id] ?? 0}</div>
                  </div>
                  <button
                    type="button"
                    onClick={() => applyQuickRound(p.id)}
                    className="rounded-xl bg-sky-500/20 px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-sky-400/30 hover:bg-sky-500/30"
                  >
                    Apply Round
                  </button>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
