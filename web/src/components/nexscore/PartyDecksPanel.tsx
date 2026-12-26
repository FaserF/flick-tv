// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Bug, Droplets, ExternalLink, ShieldAlert, Shuffle, Trophy, Undo2, Volume2 } from "lucide-react";
import { useI18n } from "../../i18n";
import { fetchPartyDeck } from "../../lib/nexscore/api";
import { loadPersistedAdultMode, savePersistedAdultMode } from "../../lib/nexscore/autoSave";
import {
  PARTY_DECK_DEFINITIONS,
  type NexScoreOptions,
  type NexScorePlayer,
  type PartyCard,
  type PartyDeckId,
  type PartyDeckPayload,
} from "../../lib/nexscore/types";

function pickPair(players: NexScorePlayer[], seedKey: string): [string, string] {
  if (players.length === 0) return ["Player 1", "Player 2"];
  if (players.length === 1) return [players[0].name, "Player 2"];
  let h = 0;
  for (let i = 0; i < seedKey.length; i++) h = (h * 31 + seedKey.charCodeAt(i)) >>> 0;
  const i0 = h % players.length;
  const i1 = (i0 + 1 + ((h >>> 4) % (players.length - 1))) % players.length;
  return [players[i0].name, players[i1].name];
}

function formatCardText(text: string, p0: string, p1: string): string {
  return text.replace(/\{0\}/g, p0).replace(/\{1\}/g, p1);
}

function shuffledIds(cards: PartyCard[]): string[] {
  const arr = cards.map((c) => c.id);
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [arr[i], arr[j]] = [arr[j], arr[i]];
  }
  return arr;
}

export function PartyDecksPanel({
  players,
  initialDeck = "sipdeck",
  pluginOptions,
  onSaveSession,
}: {
  players: NexScorePlayer[];
  initialDeck?: PartyDeckId;
  pluginOptions?: NexScoreOptions;
  onSaveSession?: (gameId: string, title: string, scores: Record<string, number>) => void;
}) {
  const { t, lang: i18nLang } = useI18n();
  const effectiveLang = pluginOptions?.default_language ?? (i18nLang === "de" ? "de" : "en");
  const ttsEnabled = pluginOptions?.enable_tts ?? true;

  const [deckId, setDeckId] = useState<PartyDeckId>(initialDeck);
  const [deckData, setDeckData] = useState<PartyDeckPayload | null>(null);
  const [offline, setOffline] = useState(false);
  const [loading, setLoading] = useState(false);
  const [adultModeEnabled, setAdultModeEnabled] = useState(() =>
    loadPersistedAdultMode(pluginOptions?.adult_mode_enabled ?? false),
  );
  const [categoryFilter, setCategoryFilter] = useState<string>("all");
  const [tagFilter, setTagFilter] = useState<string>("all");
  const [intensity, setIntensity] = useState<"all" | "mild" | "wild">("all");
  const [twoPlayerOnly, setTwoPlayerOnly] = useState(false);
  const [showHydration, setShowHydration] = useState(false);

  const [order, setOrder] = useState<string[]>([]);
  const [cursor, setCursor] = useState(0);
  const [seenIds, setSeenIds] = useState<string[]>([]);
  const [history, setHistory] = useState<number[]>([]);
  const [viruses, setViruses] = useState<Array<{ id: string; text: string }>>([]);
  const [sips, setSips] = useState<Record<string, number>>({});
  const [wayScores, setWayScores] = useState<Record<string, number>>({});
  const [drawNonce, setDrawNonce] = useState(0);

  const loadDeck = useCallback(async (id: PartyDeckId, includeAdult: boolean) => {
    setLoading(true);
    try {
      const res = await fetchPartyDeck(id, { includeAdult, lang: effectiveLang });
      setDeckData(res.payload);
      setOffline(res.offline);
      setOrder(res.payload.cards.map((c) => c.id));
      setCursor(0);
      setSeenIds([]);
      setHistory([]);
      setCategoryFilter("all");
      setTagFilter("all");
      setIntensity("all");
      setTwoPlayerOnly(false);
      setShowHydration(false);
    } finally {
      setLoading(false);
    }
  }, [effectiveLang]);

  useEffect(() => {
    void loadDeck(deckId, adultModeEnabled);
  }, [deckId, adultModeEnabled, loadDeck]);

  const categories = useMemo(() => Array.from(new Set((deckData?.cards ?? []).map((c) => c.category).filter(Boolean))), [deckData]);
  const tags = useMemo(() => Array.from(new Set((deckData?.cards ?? []).flatMap((c) => c.tags ?? []))), [deckData]);

  const filteredCards = useMemo<PartyCard[]>(() => {
    const byId = new Map((deckData?.cards ?? []).map((c) => [c.id, c]));
    const ordered = order.length > 0 ? order.map((id) => byId.get(id)).filter((c): c is PartyCard => Boolean(c)) : (deckData?.cards ?? []);
    return ordered.filter((c) => {
      if (categoryFilter !== "all" && c.category !== categoryFilter) return false;
      if (tagFilter !== "all" && !(c.tags ?? []).includes(tagFilter)) return false;
      if (twoPlayerOnly && c.twoPlayerSafe === false) return false;
      if (intensity === "mild" && (c.sips ?? 0) > 2) return false;
      if (intensity === "wild" && (c.sips ?? 0) < 3) return false;
      return true;
    });
  }, [deckData, order, categoryFilter, tagFilter, twoPlayerOnly, intensity]);

  const activeDef = PARTY_DECK_DEFINITIONS.find((d) => d.id === deckId) ?? PARTY_DECK_DEFINITIONS[0];
  const safeCursor = filteredCards.length > 0 ? cursor % filteredCards.length : 0;
  const currentCard = filteredCards[safeCursor] ?? null;
  const requiresGate = activeDef.adultOnly && !adultModeEnabled;

  const [p0, p1] = useMemo(() => pickPair(players, `${currentCard?.id ?? ""}-${drawNonce}`), [players, currentCard?.id, drawNonce]);

  const enableAdultMode = () => {
    savePersistedAdultMode(true);
    setAdultModeEnabled(true);
  };

  const handleNext = () => {
    if (!currentCard) return;
    if (currentCard.isVirus) {
      const text = formatCardText(effectiveLang === "de" ? currentCard.de : currentCard.en, p0, p1);
      setViruses((v) => (v.some((x) => x.id === currentCard.id) ? v : [{ id: currentCard.id, text }, ...v]));
    }
    setSeenIds((s) => (s.includes(currentCard.id) ? s : [...s, currentCard.id]));
    setHistory((h) => [...h, safeCursor]);
    setCursor((c) => c + 1);
    setDrawNonce((n) => n + 1);
  };

  const handleUndo = () => {
    const prev = history[history.length - 1];
    if (prev === undefined) return;
    setHistory((h) => h.slice(0, -1));
    setCursor(prev);
  };

  const handleShuffle = () => {
    setOrder(shuffledIds(deckData?.cards ?? []));
    setSeenIds([]);
    setHistory([]);
    setCursor(0);
    setDrawNonce((n) => n + 1);
  };

  const speakCurrent = () => {
    if (!ttsEnabled || !currentCard || typeof window === "undefined" || !("speechSynthesis" in window)) return;
    const text = formatCardText(effectiveLang === "de" ? currentCard.de : currentCard.en, p0, p1);
    const utt = new SpeechSynthesisUtterance(text);
    utt.lang = effectiveLang === "de" ? "de-DE" : "en-US";
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(utt);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("nexscore.cat_party")}>
          {PARTY_DECK_DEFINITIONS.map((d) => (
            <button key={d.id} role="tab" type="button" aria-selected={deckId === d.id} onClick={() => setDeckId(d.id)}
              className={`rounded-xl px-3 py-1.5 text-xs font-semibold transition ${deckId === d.id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"}`}>
              {d.title} {d.adultOnly ? "18+" : ""}
            </button>
          ))}
        </div>
        <div className="flex items-center gap-2 text-[11px]">
          <span className="text-text-muted">Seen: {seenIds.length}/{filteredCards.length}</span>
          {offline && <span className="rounded-full bg-surface-2 px-2.5 py-0.5 text-[10px] text-text-muted">Offline sample deck</span>}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/50 p-3 text-xs">
        <select aria-label="Category filter" value={categoryFilter} onChange={(e) => { setCategoryFilter(e.target.value); setCursor(0); }} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
          <option value="all">All categories</option>
          {categories.map((cat) => <option key={cat} value={cat}>{cat}</option>)}
        </select>
        {tags.length > 0 && (
          <select aria-label="Tag filter" value={tagFilter} onChange={(e) => { setTagFilter(e.target.value); setCursor(0); }} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            <option value="all">All tags</option>
            {tags.map((tg) => <option key={tg} value={tg}>{tg}</option>)}
          </select>
        )}
        {activeDef.adultOnly && (
          <>
            <select aria-label="Intensity filter" value={intensity} onChange={(e) => { setIntensity(e.target.value as "all" | "mild" | "wild"); setCursor(0); }} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              <option value="all">Any intensity</option>
              <option value="mild">Mild (≤ 2 sips)</option>
              <option value="wild">Wild (3+ sips)</option>
            </select>
            <label className="inline-flex items-center gap-1.5 text-text-muted">
              <input type="checkbox" checked={twoPlayerOnly} onChange={(e) => { setTwoPlayerOnly(e.target.checked); setCursor(0); }} />
              <span>2P safe</span>
            </label>
          </>
        )}
        <button type="button" onClick={handleShuffle} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-text"><Shuffle className="h-3.5 w-3.5" /> Shuffle</button>
        {deckData?.hydration && (
          <button type="button" onClick={() => setShowHydration((v) => !v)} className="ml-auto inline-flex items-center gap-1 rounded-lg bg-cyan-500/20 px-2.5 py-1 font-medium text-accent-text"><Droplets className="h-3.5 w-3.5" /> Hydration</button>
        )}
      </div>

      {requiresGate ? (
        <div className="space-y-3 rounded-2xl border border-rose-500/35 bg-rose-500/10 p-6 text-center">
          <ShieldAlert className="mx-auto h-7 w-7 text-err" aria-hidden="true" />
          <p className="text-sm font-semibold text-text">{t("nexscore.adult_gate_title")}</p>
          <p className="text-xs text-text-muted">{t("nexscore.adult_gate_hint")}</p>
          <button type="button" onClick={enableAdultMode} className="rounded-xl bg-rose-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-rose-400">
            {t("nexscore.adult_confirm")}
          </button>
        </div>
      ) : showHydration && deckData?.hydration ? (
        <div className="space-y-3 rounded-2xl border border-cyan-400/40 bg-cyan-500/15 p-6 text-center">
          <div className="text-3xl">{deckData.hydration.emoji ?? "💧"}</div>
          <p className="text-base font-semibold text-text">{effectiveLang === "de" ? deckData.hydration.de : deckData.hydration.en}</p>
          <button type="button" onClick={() => setShowHydration(false)} className="rounded-xl bg-cyan-500 px-4 py-2 text-xs font-semibold text-on-accent">Back to Deck</button>
        </div>
      ) : loading ? (
        <div className="rounded-2xl border border-border bg-surface/50 p-6 text-center text-xs text-text-muted">{t("common.loading")}</div>
      ) : !currentCard ? (
        <div className="rounded-2xl border border-dashed border-border bg-surface/30 p-6 text-center text-xs text-text-muted">No cards match the current filters.</div>
      ) : (
        <div className="space-y-4 rounded-2xl border border-border bg-surface/60 p-6">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="rounded bg-sky-500/15 px-2 py-0.5 text-[10px] font-semibold uppercase text-accent-text">{currentCard.category}</span>
              {currentCard.isVirus && <span className="rounded bg-violet-500/20 px-2 py-0.5 text-[10px] font-semibold uppercase text-accent-text">Virus Card</span>}
              {typeof currentCard.sips === "number" && currentCard.sips > 0 && <span className="rounded bg-amber-500/20 px-2 py-0.5 text-[10px] font-semibold text-warn">{currentCard.sips} sips</span>}
            </div>
            <span className="font-mono text-text-muted">{safeCursor + 1} / {filteredCards.length}</span>
          </div>
          <p className="text-lg font-semibold leading-snug text-text">
            {currentCard.emoji && !((effectiveLang === "de" ? currentCard.de : currentCard.en).startsWith(currentCard.emoji)) ? `${currentCard.emoji} ` : ""}
            {formatCardText(effectiveLang === "de" ? currentCard.de : currentCard.en, p0, p1)}
          </p>
          {(currentCard.explanationEn || currentCard.explanationDe) && (
            <p className="text-xs text-text-muted">{effectiveLang === "de" ? currentCard.explanationDe ?? currentCard.explanationEn : currentCard.explanationEn ?? currentCard.explanationDe}</p>
          )}
          <div className="flex flex-wrap items-center gap-2">
            <button type="button" onClick={handleNext} className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400">Next Card</button>
            <button type="button" onClick={handleUndo} disabled={history.length === 0} className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text disabled:opacity-40"><Undo2 className="h-3.5 w-3.5" /> Undo</button>
            {ttsEnabled && (
              <button type="button" onClick={speakCurrent} className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"><Volume2 className="h-3.5 w-3.5" /> {t("nexscore.tts_read")}</button>
            )}
            {currentCard.sourceUrl && (
              <a href={currentCard.sourceUrl} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-accent-text hover:bg-surface-2"><ExternalLink className="h-3.5 w-3.5" /> Source</a>
            )}
          </div>
        </div>
      )}

      {viruses.length > 0 && (
        <div className="space-y-1.5 rounded-2xl border border-violet-400/35 bg-violet-500/10 p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold text-text"><Bug className="h-3.5 w-3.5" /> Active Viruses ({viruses.length})</div>
          {viruses.map((v) => (
            <div key={v.id} className="flex items-center justify-between gap-2 rounded-lg bg-bg/60 px-2.5 py-1.5">
              <span className="text-text">{v.text}</span>
              <button type="button" onClick={() => setViruses((list) => list.filter((x) => x.id !== v.id))} className="shrink-0 rounded bg-emerald-500/20 px-2 py-0.5 font-semibold text-ok">Cure</button>
            </div>
          ))}
        </div>
      )}

      {activeDef.adultOnly && !requiresGate && players.length > 0 && (
        <div className="rounded-2xl border border-border bg-surface/50 p-3 text-xs">
          <div className="mb-2 flex items-center justify-between">
            <span className="font-semibold text-text">Sip Tracker</span>
            <div className="flex gap-2">
              {onSaveSession && <button type="button" onClick={() => onSaveSession(deckId, activeDef.title, sips)} className="text-accent-text hover:underline">Save</button>}
              <button type="button" onClick={() => setSips({})} className="text-text-muted hover:text-text">Reset Sips</button>
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            {players.map((p) => (
              <div key={p.id} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-2.5 py-1.5">
                <span className="truncate font-medium text-text">{p.name}</span>
                <div className="flex items-center gap-1">
                  <button type="button" aria-label={`Minus sip ${p.name}`} onClick={() => setSips((s) => ({ ...s, [p.id]: Math.max(0, (s[p.id] ?? 0) - 1) }))} className="h-5 w-5 rounded border border-border text-text-muted">-</button>
                  <span className="w-5 text-center font-mono font-bold text-warn">{sips[p.id] ?? 0}</span>
                  <button type="button" aria-label={`Plus sip ${p.name}`} onClick={() => setSips((s) => ({ ...s, [p.id]: (s[p.id] ?? 0) + 1 }))} className="h-5 w-5 rounded bg-amber-500/20 font-bold text-warn">+</button>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {deckId === "wayquest" && players.length > 0 && (
        <div className="rounded-2xl border border-border bg-surface/50 p-3 text-xs">
          <div className="mb-2 flex items-center justify-between">
            <span className="flex items-center gap-1.5 font-semibold text-text"><Trophy className="h-3.5 w-3.5 text-warn" /> WayQuest Score Tracker</span>
            <div className="flex gap-2">
              {onSaveSession && <button type="button" onClick={() => onSaveSession("wayquest", "WayQuest", wayScores)} className="text-accent-text hover:underline">Save</button>}
              <button type="button" onClick={() => setWayScores({})} className="text-text-muted hover:text-text">Reset</button>
            </div>
          </div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            {players.map((p) => (
              <div key={p.id} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-2.5 py-1.5">
                <span className="truncate font-medium text-text">{p.name}</span>
                <div className="flex items-center gap-1">
                  <button type="button" aria-label={`Minus point ${p.name}`} onClick={() => setWayScores((s) => ({ ...s, [p.id]: Math.max(0, (s[p.id] ?? 0) - 1) }))} className="h-5 w-5 rounded border border-border text-text-muted">-</button>
                  <span className="w-5 text-center font-mono font-bold text-ok">{wayScores[p.id] ?? 0}</span>
                  <button type="button" aria-label={`Plus point ${p.name}`} onClick={() => setWayScores((s) => ({ ...s, [p.id]: (s[p.id] ?? 0) + 1 }))} className="h-5 w-5 rounded bg-emerald-500/20 font-bold text-ok">+</button>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
