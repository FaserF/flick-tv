// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Bot, FastForward, Play, RotateCcw } from "lucide-react";
import { useI18n } from "../../i18n";
import { createDigitalBotState, stepDigitalBotTurn, type DigitalBotState } from "../../lib/nexscore/engines";
import { DIGITAL_GAME_DEFINITIONS, type DigitalGameId } from "../../lib/nexscore/types";

export function DigitalGamesPanel({
  initialGame = "wizard",
  onSaveSession,
}: {
  initialGame?: DigitalGameId;
  onSaveSession?: (gameId: string, title: string, scores: Record<string, number>) => void;
}) {
  const { t } = useI18n();
  const [gameId, setGameId] = useState<DigitalGameId>(initialGame);
  const [botCount, setBotCount] = useState(3);
  const [difficulty, setDifficulty] = useState<"easy" | "normal" | "hard">("normal");
  const [state, setState] = useState<DigitalBotState>(() => createDigitalBotState(initialGame, 3));

  const activeDef = DIGITAL_GAME_DEFINITIONS.find((g) => g.id === gameId) ?? DIGITAL_GAME_DEFINITIONS[0];

  const switchGame = (next: DigitalGameId) => {
    setGameId(next);
    setState(createDigitalBotState(next, botCount));
  };

  const resetTable = (count = botCount) => {
    setBotCount(count);
    setState(createDigitalBotState(gameId, count));
  };

  const handleStep = () => {
    setState((prev) => stepDigitalBotTurn(prev, difficulty));
  };

  const handlePlayRound = () => {
    setState((prev) => {
      let cur = prev;
      for (let i = 0; i < prev.players.length; i++) {
        cur = stepDigitalBotTurn(cur, difficulty);
      }
      return cur;
    });
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("nexscore.cat_digital")}>
        {DIGITAL_GAME_DEFINITIONS.map((g) => (
          <button
            key={g.id}
            role="tab"
            type="button"
            data-digital-game={g.id}
            aria-selected={gameId === g.id}
            onClick={() => switchGame(g.id)}
            className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 text-xs font-medium transition ${
              gameId === g.id
                ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            <Bot className="h-3.5 w-3.5" aria-hidden="true" />
            {g.title.replace(" (Digital + Bots)", "")}
          </button>
        ))}
      </div>

      <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{activeDef.title}</h2>
            <p className="text-xs text-text-muted">{activeDef.description}</p>
          </div>
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <select
              aria-label="Bot count"
              value={botCount}
              onChange={(e) => resetTable(Number(e.target.value))}
              className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
            >
              {[1, 2, 3, 4, 5].map((n) => (
                <option key={n} value={n}>{n} bots</option>
              ))}
            </select>
            <select
              aria-label="Bot difficulty"
              value={difficulty}
              onChange={(e) => setDifficulty(e.target.value as "easy" | "normal" | "hard")}
              className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
            >
              <option value="easy">Easy</option>
              <option value="normal">Normal</option>
              <option value="hard">Hard</option>
            </select>
          </div>
        </div>

        <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
          {state.players.map((p, idx) => {
            const isTurn = state.turnIndex % state.players.length === idx;
            return (
              <div
                key={p.name}
                className={`rounded-xl border p-3 ${
                  isTurn ? "border-sky-400/60 bg-sky-500/15" : "border-border bg-bg/60"
                }`}
              >
                <div className="flex items-center justify-between text-xs">
                  <span className="font-semibold text-text">{p.name}</span>
                  {p.isBot && <span className="text-[10px] text-text-muted">AI</span>}
                </div>
                <div className="mt-1 font-mono text-2xl font-bold text-text">{p.score}</div>
                {p.phase !== undefined && <div className="text-[11px] text-accent-text">Phase {p.phase}/10</div>}
              </div>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={handleStep}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400"
          >
            <Play className="h-3.5 w-3.5" aria-hidden="true" />
            {t("nexscore.bot_step")}
          </button>
          <button
            type="button"
            onClick={handlePlayRound}
            className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-500/20 px-3.5 py-2 text-xs font-semibold text-ok ring-1 ring-emerald-400/30 hover:bg-emerald-500/30"
          >
            <FastForward className="h-3.5 w-3.5" aria-hidden="true" />
            Play Round
          </button>
          <button
            type="button"
            onClick={() => resetTable()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text-muted hover:text-text"
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            Reset
          </button>
          {onSaveSession && (
            <button
              type="button"
              onClick={() =>
                onSaveSession(
                  `dg-${gameId}`,
                  activeDef.title,
                  Object.fromEntries(state.players.map((p) => [p.name, p.score])),
                )
              }
              className="ml-auto rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
            >
              Save Match
            </button>
          )}
        </div>

        <div className="space-y-1 rounded-xl border border-border bg-bg/70 p-3">
          <div className="flex items-center justify-between text-[11px] font-semibold uppercase text-text-muted">
            <span>Table Log</span>
            <span>Round {state.round}</span>
          </div>
          <ul className="space-y-1 font-mono text-[11px] text-text-muted">
            {state.log.slice(0, 6).map((line, i) => (
              <li key={i} className={i === 0 ? "text-text" : ""}>{line}</li>
            ))}
          </ul>
        </div>
      </div>
    </div>
  );
}
