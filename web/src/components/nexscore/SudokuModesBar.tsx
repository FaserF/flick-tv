// SPDX-License-Identifier: GPL-3.0-only
import { Bot, CheckCircle2, Map, Users } from "lucide-react";
import { SUDOKU_CAMPAIGN_LEVELS, type SudokuCampaignLevel } from "../../lib/nexscore/sudoku";
import type { SudokuMultiplayerMode } from "../../lib/nexscore/types";

export function SudokuModesBar({
  mpMode,
  onMpModeChange,
  campaignOpen,
  onToggleCampaign,
  completedLevels,
  onSelectCampaignLevel,
  botScore,
  humanScore,
  coopClaimsCount,
}: {
  mpMode: SudokuMultiplayerMode;
  onMpModeChange: (mode: SudokuMultiplayerMode) => void;
  campaignOpen: boolean;
  onToggleCampaign: () => void;
  completedLevels: number[];
  onSelectCampaignLevel: (lvl: SudokuCampaignLevel) => void;
  botScore: number;
  humanScore: number;
  coopClaimsCount: number;
}) {
  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center gap-1.5 text-xs">
        <button
          type="button"
          onClick={onToggleCampaign}
          aria-pressed={campaignOpen}
          className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 font-semibold ${campaignOpen ? "bg-amber-500/20 text-warn ring-1 ring-amber-400/40" : "border border-border bg-bg/70 text-text"}`}
        >
          <Map className="h-3.5 w-3.5" aria-hidden="true" />
          Campaign ({completedLevels.length}/21)
        </button>
        {(["solo", "coop", "vs_bots"] as SudokuMultiplayerMode[]).map((m) => (
          <button
            key={m}
            type="button"
            aria-pressed={mpMode === m}
            onClick={() => onMpModeChange(m)}
            className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 font-medium ${mpMode === m ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/70 text-text-muted"}`}
          >
            {m === "vs_bots" && <Bot className="h-3.5 w-3.5" aria-hidden="true" />}
            {m === "coop" && <Users className="h-3.5 w-3.5" aria-hidden="true" />}
            {m === "solo" ? "Solo" : m === "coop" ? "Co-op" : "Vs-Bots"}
          </button>
        ))}
        {mpMode === "coop" && (
          <span className="ml-auto rounded-lg bg-emerald-500/15 px-2 py-1 text-[11px] font-medium text-ok">
            Live claims: {coopClaimsCount}
          </span>
        )}
        {mpMode === "vs_bots" && (
          <span className="ml-auto rounded-lg bg-sky-500/15 px-2 py-1 font-mono text-[11px] text-accent-text">
            You {humanScore} · Bot {botScore}
          </span>
        )}
      </div>

      {campaignOpen && (
        <div
          data-sudoku-campaign="true"
          className="grid max-h-48 grid-cols-2 gap-1.5 overflow-y-auto rounded-2xl border border-border bg-bg/60 p-2.5 text-[11px] sm:grid-cols-3"
        >
          {SUDOKU_CAMPAIGN_LEVELS.map((lvl) => {
            const done = completedLevels.includes(lvl.level);
            return (
              <button
                key={lvl.level}
                type="button"
                onClick={() => onSelectCampaignLevel(lvl)}
                className={`flex items-center justify-between gap-1 rounded-xl border px-2.5 py-1.5 text-left transition ${
                  done ? "border-emerald-400/40 bg-emerald-500/10 text-text" : "border-border bg-surface/60 text-text hover:border-sky-400/40"
                }`}
              >
                <div className="min-w-0">
                  <div className="truncate font-semibold">{lvl.level}. {lvl.name}</div>
                  <div className="text-[10px] text-text-muted">{lvl.variant} · {lvl.difficulty}</div>
                </div>
                {done && <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-ok" aria-hidden="true" />}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
