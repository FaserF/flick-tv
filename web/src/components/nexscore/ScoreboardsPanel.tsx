// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Trophy } from "lucide-react";
import { useI18n } from "../../i18n";
import { getScoreboardRuleSummary } from "../../lib/nexscore/engines";
import { SCOREBOARD_DEFINITIONS, type NexScorePlayer, type ScoreboardId } from "../../lib/nexscore/types";
import { ScoreboardsCardPanel } from "./ScoreboardsCardPanel";
import { ScoreboardsDiceMiscPanel } from "./ScoreboardsDiceMiscPanel";
import { VolleyballScoreboard } from "./VolleyballScoreboard";

export interface ScoreboardsPanelProps {
  players: NexScorePlayer[];
  initialScoreboard?: ScoreboardId;
  onSaveSession?: (gameId: string, title: string, scores: Record<string, number>, lowestWins?: boolean) => void;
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
  const [totals, setTotals] = useState<Record<string, number>>(() =>
    Object.fromEntries(players.slice(0, 4).map((p) => [p.id, 0])),
  );

  const activeDef = SCOREBOARD_DEFINITIONS.find((s) => s.id === active) ?? SCOREBOARD_DEFINITIONS[0];
  const roster = players.slice(0, 4);
  const isCardGame = active === "wizard" || active === "schafkopf" || active === "arschloch" || active === "phase10" || active === "romme";
  const isDiceOrMisc = active === "qwixx" || active === "kniffel" || active === "darts" || active === "generic";
  const isVolley = active === "volleyball" || active === "volleyball_beach";
  const lowestWins = active === "darts" || active === "romme" || active === "phase10";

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

      <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{activeDef.title}</h2>
            <p className="text-xs text-text-muted">{getScoreboardRuleSummary(active)}</p>
          </div>
          {onSaveSession && !isVolley && (
            <button
              type="button"
              onClick={() =>
                onSaveSession(
                  `sb-${active}`,
                  activeDef.title,
                  active === "darts" ? dartScores : totals,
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
            roster={roster}
            totals={totals}
            onTotalsChange={setTotals}
          />
        )}

        {isDiceOrMisc && (
          <ScoreboardsDiceMiscPanel
            active={active}
            roster={roster}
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
    </div>
  );
}
