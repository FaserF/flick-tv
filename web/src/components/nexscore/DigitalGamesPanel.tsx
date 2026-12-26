// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Bot, Dices, FastForward, Play, RotateCcw } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  QWIXX_NUMBERS,
  calcKniffelCategoryScore,
  createDigitalGameState,
  getLegalCardIds,
  getLegalQwixxCells,
  performDigitalHumanMove,
  stepDigitalAiTurn,
  type DigitalGameState,
  type QwixxColor,
} from "../../lib/nexscore/digitalEngines";
import { KNIFFEL_CATEGORIES } from "../../lib/nexscore/engines";
import { DIGITAL_GAME_DEFINITIONS, type DigitalGameId } from "../../lib/nexscore/types";

const QWIXX_COLOR_CLS: Record<QwixxColor, string> = {
  red: "bg-rose-500/20 text-rose-200 border-rose-400/40",
  yellow: "bg-amber-500/20 text-amber-200 border-amber-400/40",
  green: "bg-emerald-500/20 text-emerald-200 border-emerald-400/40",
  blue: "bg-sky-500/20 text-sky-200 border-sky-400/40",
};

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
  const [state, setState] = useState<DigitalGameState>(() => createDigitalGameState(initialGame, 3, "normal"));

  const activeDef = DIGITAL_GAME_DEFINITIONS.find((g) => g.id === gameId) ?? DIGITAL_GAME_DEFINITIONS[0];
  const currentIdx = state.turnIndex % state.players.length;
  const isHumanTurn = currentIdx === 0;
  const human = state.players[0];
  const legalCardIds = isHumanTurn ? new Set(getLegalCardIds(state, 0)) : new Set<string>();

  const switchGame = (next: DigitalGameId) => {
    setGameId(next);
    setState(createDigitalGameState(next, botCount, difficulty));
  };

  const resetTable = (count = botCount, diff = difficulty) => {
    setBotCount(count);
    setDifficulty(diff);
    setState(createDigitalGameState(gameId, count, diff));
  };

  const handleBotStep = () => setState((prev) => stepDigitalAiTurn(prev));

  const handlePlayRound = () => {
    setState((prev) => {
      let cur = prev;
      for (let i = 0; i < prev.players.length; i++) {
        cur = stepDigitalAiTurn(cur);
      }
      return cur;
    });
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("nexscore.cat_digital")}>
        {DIGITAL_GAME_DEFINITIONS.map((g) => (
          <button
            key={g.id} role="tab" type="button" data-digital-game={g.id} aria-selected={gameId === g.id}
            onClick={() => switchGame(g.id)}
            className={`inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 text-xs font-medium transition ${
              gameId === g.id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            <Bot className="h-3.5 w-3.5" aria-hidden="true" />
            {g.title.replace(" (Digital + Bots)", "")}
          </button>
        ))}
      </div>

      <div className="space-y-4 rounded-2xl border border-border bg-surface/50 p-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{activeDef.title}</h2>
            <p className="text-xs text-text-muted">{activeDef.description} · Phase: <b>{state.phaseLabel}</b></p>
          </div>
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <select aria-label="Bot count" value={botCount} onChange={(e) => resetTable(Number(e.target.value), difficulty)}
              className="rounded-lg border border-border bg-bg px-2 py-1 text-text" disabled={gameId === "schafkopf"}>
              {[1, 2, 3, 4, 5].map((n) => <option key={n} value={n}>{n} bots</option>)}
            </select>
            <select aria-label="Bot difficulty" value={difficulty} onChange={(e) => resetTable(botCount, e.target.value as "easy" | "normal" | "hard")}
              className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              <option value="easy">Easy</option>
              <option value="normal">Normal</option>
              <option value="hard">Hard</option>
            </select>
          </div>
        </div>

        <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
          {state.players.map((p, idx) => (
            <div key={p.name} className={`rounded-xl border p-2.5 ${currentIdx === idx ? "border-sky-400/60 bg-sky-500/15" : "border-border bg-bg/60"}`}>
              <div className="flex items-center justify-between text-xs">
                <span className="font-semibold text-text">{p.name}</span>
                <span className="text-[10px] text-text-muted">{p.isBot ? `AI (${p.hand.length || "—"})` : "YOU"}</span>
              </div>
              <div className="mt-0.5 font-mono text-xl font-bold text-text">{p.score}</div>
              {p.bid !== undefined && <div className="text-[10px] text-accent-text">Bid {p.bid} · Tricks {p.tricks ?? 0}</div>}
              {p.phase !== undefined && <div className="text-[10px] text-accent-text">Phase {p.phase}/10</div>}
            </div>
          ))}
        </div>

        {/* Interactive Human Legal Move Controls */}
        <div className="space-y-2.5 rounded-xl border border-sky-400/30 bg-bg/70 p-3">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold text-text">
              {isHumanTurn ? "Your Turn — Choose Legal Move" : `Waiting for ${state.players[currentIdx].name} (Bot)`}
            </span>
            {state.trumpSuit && <span className="rounded bg-surface-2 px-2 py-0.5 text-[10px] text-accent-text">Trump: {state.trumpSuit}</span>}
          </div>

          {state.trick.length > 0 && (
            <div className="flex flex-wrap gap-1.5 text-[11px] text-text-muted">
              <span>Trick:</span>
              {state.trick.map((t, i) => (
                <span key={i} className="rounded border border-border bg-surface px-1.5 py-0.5 font-mono text-text">
                  {state.players[t.playerIdx].name}: {t.card.label}
                </span>
              ))}
            </div>
          )}

          {(gameId === "wizard" && state.phaseLabel === "Bid" && isHumanTurn && human.bid === undefined) && (
            <div className="flex flex-wrap items-center gap-1.5 text-xs">
              <span className="text-text-muted">Your Bid:</span>
              {Array.from({ length: human.hand.length + 1 }, (_, b) => (
                <button key={b} type="button" onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "bid", value: b }))}
                  className="rounded-lg bg-sky-500/20 px-2.5 py-1 font-mono font-semibold text-accent-text ring-1 ring-sky-400/40 hover:bg-sky-500/35">
                  {b}
                </button>
              ))}
            </div>
          )}

          {(gameId === "wizard" || gameId === "schafkopf" || gameId === "arschloch" || gameId === "romme" || gameId === "phase10") && (
            <div className="space-y-2">
              {(gameId === "romme" || gameId === "phase10") && isHumanTurn && (
                <div className="flex flex-wrap gap-1.5 text-xs">
                  <button type="button" onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "draw", fromDiscard: false }))}
                    className="rounded-lg bg-sky-500/20 px-2.5 py-1 font-semibold text-accent-text">Draw Deck ({state.deck.length})</button>
                  {state.discard.length > 0 && (
                    <button type="button" onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "draw", fromDiscard: true }))}
                      className="rounded-lg border border-border bg-surface px-2.5 py-1 text-text">
                      Take Discard ({state.discard[state.discard.length - 1].label})
                    </button>
                  )}
                  <button type="button" onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "meld" }))}
                    className="rounded-lg bg-emerald-500/20 px-2.5 py-1 font-semibold text-ok">Meld</button>
                </div>
              )}
              <div className="flex flex-wrap gap-1.5" data-testid="human-hand">
                {human.hand.map((card) => {
                  const isRommeLike = gameId === "romme" || gameId === "phase10";
                  const canClick = isHumanTurn && (isRommeLike ? state.phaseLabel !== "Draw" : legalCardIds.has(card.id) && !(gameId === "wizard" && state.phaseLabel === "Bid"));
                  return (
                    <button
                      key={card.id} type="button" disabled={!canClick} data-card-id={card.id}
                      onClick={() => setState((s) => performDigitalHumanMove(s, isRommeLike ? { kind: "discard", cardId: card.id } : { kind: "play_card", cardId: card.id }))}
                      className={`rounded-lg border px-2.5 py-1.5 font-mono text-xs font-semibold transition ${
                        canClick ? "border-sky-400/60 bg-sky-500/20 text-text hover:bg-sky-500/35" : "border-border bg-surface/50 text-text-muted opacity-50"
                      }`}
                    >
                      {card.label}
                    </button>
                  );
                })}
                {gameId === "arschloch" && isHumanTurn && (
                  <button type="button" onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "pass" }))}
                    className="rounded-lg border border-amber-400/40 bg-amber-500/15 px-2.5 py-1.5 text-xs font-semibold text-warn">
                    Pass
                  </button>
                )}
              </div>
            </div>
          )}

          {gameId === "kniffel" && (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-2">
                {state.dice.map((die, idx) => (
                  <button key={idx} type="button" aria-pressed={state.heldDice[idx]} disabled={!isHumanTurn}
                    onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "toggle_hold", index: idx }))}
                    className={`flex h-10 w-10 items-center justify-center rounded-xl border font-mono text-base font-bold ${
                      state.heldDice[idx] ? "border-amber-400 bg-amber-500/25 text-warn" : "border-border bg-surface text-text"
                    }`}>
                    {die}
                  </button>
                ))}
                <button type="button" disabled={!isHumanTurn || state.rollsLeft <= 0}
                  onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "roll" }))}
                  className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent disabled:opacity-40">
                  <Dices className="h-3.5 w-3.5" /> Roll ({state.rollsLeft} left)
                </button>
              </div>
              <div className="flex flex-wrap gap-1.5">
                {KNIFFEL_CATEGORIES.map((cat) => {
                  const used = human.kniffelCard && cat.id in human.kniffelCard;
                  const preview = calcKniffelCategoryScore(state.dice, cat.id);
                  return (
                    <button key={cat.id} type="button" disabled={!isHumanTurn || used}
                      onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "score_category", category: cat.id }))}
                      className={`rounded-lg border px-2 py-1 text-[11px] ${used ? "border-border bg-surface/40 text-text-muted line-through" : "border-sky-400/40 bg-sky-500/15 text-text hover:bg-sky-500/30"}`}>
                      {cat.label}: <b>{used ? human.kniffelCard?.[cat.id] : preview}</b>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {gameId === "qwixx" && state.qwixxDice && (
            <div className="space-y-2">
              <div className="flex flex-wrap gap-2 font-mono text-xs">
                <span className="rounded-lg border border-border bg-white/10 px-2 py-1 text-text">W1: {state.qwixxDice.w1}</span>
                <span className="rounded-lg border border-border bg-white/10 px-2 py-1 text-text">W2: {state.qwixxDice.w2}</span>
                {(["red", "yellow", "green", "blue"] as QwixxColor[]).map((c) => (
                  <span key={c} className={`rounded-lg border px-2 py-1 capitalize ${QWIXX_COLOR_CLS[c]}`}>{c[0]}: {state.qwixxDice?.[c]}</span>
                ))}
              </div>
              {(["red", "yellow", "green", "blue"] as QwixxColor[]).map((color) => {
                const legal = new Map(getLegalQwixxCells(state, 0, color).map((m) => [m.value, m.isWhite]));
                const crossed = new Set(human.qwixxRows?.[color] ?? []);
                return (
                  <div key={color} className="flex flex-wrap items-center gap-1">
                    {QWIXX_NUMBERS[color].map((num) => {
                      const isLegal = legal.has(num);
                      const isCrossed = crossed.has(num);
                      return (
                        <button key={num} type="button" disabled={!isLegal}
                          onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "qwixx_cross", color, value: num, isWhite: Boolean(legal.get(num)) }))}
                          className={`h-7 w-7 rounded border font-mono text-[11px] font-bold ${isCrossed ? "border-emerald-400 bg-emerald-500/40 text-white" : isLegal ? `${QWIXX_COLOR_CLS[color]} ring-2 ring-white/60` : "border-border bg-surface/40 text-text-muted opacity-50"}`}>
                          {isCrossed ? "X" : num}
                        </button>
                      );
                    })}
                  </div>
                );
              })}
              <button type="button" disabled={!isHumanTurn}
                onClick={() => setState((s) => performDigitalHumanMove(s, { kind: "qwixx_misthrow" }))}
                className="rounded-lg border border-rose-400/40 bg-rose-950/40 px-2.5 py-1 text-xs font-semibold text-err">
                Misthrow (-5) ({human.qwixxMisthrows ?? 0}/4)
              </button>
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button type="button" onClick={handleBotStep}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400">
            <Play className="h-3.5 w-3.5" aria-hidden="true" />
            {t("nexscore.bot_step")}
          </button>
          <button type="button" onClick={handlePlayRound}
            className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-500/20 px-3.5 py-2 text-xs font-semibold text-ok ring-1 ring-emerald-400/30 hover:bg-emerald-500/30">
            <FastForward className="h-3.5 w-3.5" aria-hidden="true" />
            Play Round
          </button>
          <button type="button" onClick={() => resetTable()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text-muted hover:text-text">
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            Reset
          </button>
          {onSaveSession && (
            <button type="button" onClick={() => onSaveSession(`dg-${gameId}`, activeDef.title, Object.fromEntries(state.players.map((p) => [p.name, p.score])))}
              className="ml-auto rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              Save Match
            </button>
          )}
        </div>

        <div className="space-y-1 rounded-xl border border-border bg-bg/70 p-3">
          <div className="flex items-center justify-between text-[11px] font-semibold uppercase text-text-muted">
            <span>Table Log</span>
            <span>Round {state.round}</span>
          </div>
          <ul className="space-y-0.5 font-mono text-[11px] text-text-muted">
            {state.log.slice(0, 6).map((line, i) => (
              <li key={i} className={i === 0 ? "text-text" : ""}>{line}</li>
            ))}
          </ul>
        </div>
      </div>
    </div>
  );
}
