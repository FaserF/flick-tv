// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Droplets, ExternalLink, Shuffle, Volume2, ShieldAlert } from "lucide-react";
import { useI18n } from "../../i18n";
import { fetchPartyDeck } from "../../lib/nexscore/api";
import { PARTY_DECK_DEFINITIONS, type NexScorePlayer, type PartyCard, type PartyDeckId, type PartyDeckPayload } from "../../lib/nexscore/types";

function formatCardText(text: string, players: NexScorePlayer[]): string {
  const p0 = players[0]?.name ?? "Player 1";
  const p1 = players[1]?.name ?? "Player 2";
  return text.replace(/\{0\}/g, p0).replace(/\{1\}/g, p1);
}

export function PartyDecksPanel({
  players,
  initialDeck = "sipdeck",
}: {
  players: NexScorePlayer[];
  initialDeck?: PartyDeckId;
}) {
  const { t, lang } = useI18n();
  const [deckId, setDeckId] = useState<PartyDeckId>(initialDeck);
  const [deckData, setDeckData] = useState<PartyDeckPayload | null>(null);
  const [offline, setOffline] = useState(false);
  const [loading, setLoading] = useState(false);
  const [cardIndex, setCardIndex] = useState(0);
  const [adultConfirmed, setAdultConfirmed] = useState(false);
  const [categoryFilter, setCategoryFilter] = useState<string>("all");
  const [tagFilter, setTagFilter] = useState<string>("all");
  const [intensity, setIntensity] = useState<"all" | "mild" | "wild">("all");
  const [twoPlayerOnly, setTwoPlayerOnly] = useState(false);
  const [showHydration, setShowHydration] = useState(false);

  const loadDeck = useCallback(async (id: PartyDeckId) => {
    setLoading(true);
    try {
      const res = await fetchPartyDeck(id);
      setDeckData(res.payload);
      setOffline(res.offline);
      setCardIndex(0);
      setCategoryFilter("all");
      setTagFilter("all");
      setIntensity("all");
      setTwoPlayerOnly(false);
      setShowHydration(false);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadDeck(deckId);
  }, [deckId, loadDeck]);

  const categories = useMemo(() => {
    const set = new Set<string>();
    for (const c of deckData?.cards ?? []) if (c.category) set.add(c.category);
    return Array.from(set);
  }, [deckData]);

  const tags = useMemo(() => {
    const set = new Set<string>();
    for (const c of deckData?.cards ?? []) for (const tg of c.tags ?? []) set.add(tg);
    return Array.from(set);
  }, [deckData]);

  const filteredCards = useMemo<PartyCard[]>(() => {
    return (deckData?.cards ?? []).filter((c) => {
      if (categoryFilter !== "all" && c.category !== categoryFilter) return false;
      if (tagFilter !== "all" && !(c.tags ?? []).includes(tagFilter)) return false;
      if (twoPlayerOnly && c.twoPlayerSafe === false) return false;
      if (intensity === "mild" && (c.sips ?? 0) > 2) return false;
      if (intensity === "wild" && (c.sips ?? 0) < 3) return false;
      return true;
    });
  }, [deckData, categoryFilter, tagFilter, twoPlayerOnly, intensity]);

  const activeDef = PARTY_DECK_DEFINITIONS.find((d) => d.id === deckId) ?? PARTY_DECK_DEFINITIONS[0];
  const currentCard = filteredCards[cardIndex % Math.max(1, filteredCards.length)] ?? null;
  const requiresGate = activeDef.adultOnly && !adultConfirmed;

  const speakCurrent = () => {
    if (!currentCard || typeof window === "undefined" || !("speechSynthesis" in window)) return;
    const text = formatCardText(lang === "de" ? currentCard.de : currentCard.en, players);
    const utt = new SpeechSynthesisUtterance(text);
    utt.lang = lang === "de" ? "de-DE" : "en-US";
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(utt);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("nexscore.cat_party")}>
          {PARTY_DECK_DEFINITIONS.map((d) => (
            <button
              key={d.id}
              role="tab"
              type="button"
              aria-selected={deckId === d.id}
              onClick={() => setDeckId(d.id)}
              className={`rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                deckId === d.id
                  ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                  : "border border-border bg-surface/60 text-text-muted hover:text-text"
              }`}
            >
              {d.title} {d.adultOnly ? "18+" : ""}
            </button>
          ))}
        </div>
        {offline && <span className="rounded-full bg-surface-2 px-2.5 py-1 text-[10px] text-text-muted">Offline sample deck</span>}
      </div>

      {deckId === "sipdeck" && (
        <div className="flex flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/50 p-3 text-xs">
          <select
            aria-label="Category filter"
            value={categoryFilter}
            onChange={(e) => {
              setCategoryFilter(e.target.value);
              setCardIndex(0);
            }}
            className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
          >
            <option value="all">All categories</option>
            {categories.map((cat) => (
              <option key={cat} value={cat}>{cat}</option>
            ))}
          </select>
          <select
            aria-label="Tag filter"
            value={tagFilter}
            onChange={(e) => {
              setTagFilter(e.target.value);
              setCardIndex(0);
            }}
            className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
          >
            <option value="all">All tags</option>
            {tags.map((tg) => (
              <option key={tg} value={tg}>{tg}</option>
            ))}
          </select>
          <select
            aria-label="Intensity filter"
            value={intensity}
            onChange={(e) => {
              setIntensity(e.target.value as "all" | "mild" | "wild");
              setCardIndex(0);
            }}
            className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
          >
            <option value="all">Any intensity</option>
            <option value="mild">Mild (≤ 2 sips)</option>
            <option value="wild">Wild (3+ sips)</option>
          </select>
          <label className="inline-flex items-center gap-1.5 text-text-muted">
            <input
              type="checkbox"
              checked={twoPlayerOnly}
              onChange={(e) => {
                setTwoPlayerOnly(e.target.checked);
                setCardIndex(0);
              }}
            />
            <span>2P safe</span>
          </label>
          {deckData?.hydration && (
            <button
              type="button"
              onClick={() => setShowHydration((v) => !v)}
              className="ml-auto inline-flex items-center gap-1 rounded-lg bg-cyan-500/20 px-2.5 py-1 font-medium text-cyan-200"
            >
              <Droplets className="h-3.5 w-3.5" aria-hidden="true" />
              Hydration
            </button>
          )}
        </div>
      )}

      {requiresGate ? (
        <div className="space-y-3 rounded-2xl border border-rose-500/35 bg-rose-950/30 p-6 text-center">
          <ShieldAlert className="mx-auto h-7 w-7 text-rose-300" aria-hidden="true" />
          <p className="text-sm font-semibold text-text">{t("nexscore.adult_gate_title")}</p>
          <p className="text-xs text-text-muted">{t("nexscore.adult_gate_hint")}</p>
          <button
            type="button"
            onClick={() => setAdultConfirmed(true)}
            className="rounded-xl bg-rose-500 px-4 py-2 text-xs font-semibold text-white hover:bg-rose-400"
          >
            {t("nexscore.adult_confirm")}
          </button>
        </div>
      ) : showHydration && deckData?.hydration ? (
        <div className="space-y-3 rounded-2xl border border-cyan-400/40 bg-cyan-500/15 p-6 text-center">
          <div className="text-3xl">{deckData.hydration.emoji ?? "💧"}</div>
          <p className="text-base font-semibold text-text">{lang === "de" ? deckData.hydration.de : deckData.hydration.en}</p>
          <button
            type="button"
            onClick={() => setShowHydration(false)}
            className="rounded-xl bg-cyan-500 px-4 py-2 text-xs font-semibold text-on-accent"
          >
            Back to Deck
          </button>
        </div>
      ) : loading ? (
        <div className="rounded-2xl border border-border bg-surface/50 p-6 text-center text-xs text-text-muted">
          {t("common.loading")}
        </div>
      ) : !currentCard ? (
        <div className="rounded-2xl border border-dashed border-border bg-surface/30 p-6 text-center text-xs text-text-muted">
          No cards match the current filters.
        </div>
      ) : (
        <div className="space-y-4 rounded-2xl border border-border bg-surface/60 p-6">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="rounded bg-sky-500/15 px-2 py-0.5 text-[10px] font-semibold uppercase text-accent-text">
                {currentCard.category}
              </span>
              {currentCard.isVirus && (
                <span className="rounded bg-violet-500/20 px-2 py-0.5 text-[10px] font-semibold uppercase text-violet-300">
                  Virus Card
                </span>
              )}
              {typeof currentCard.sips === "number" && currentCard.sips > 0 && (
                <span className="rounded bg-amber-500/20 px-2 py-0.5 text-[10px] font-semibold text-warn">
                  {currentCard.sips} sips
                </span>
              )}
            </div>
            <span className="font-mono text-text-muted">
              {(cardIndex % filteredCards.length) + 1} / {filteredCards.length}
            </span>
          </div>

          <p className="text-lg font-semibold leading-snug text-text">
            {currentCard.emoji && !((lang === "de" ? currentCard.de : currentCard.en).startsWith(currentCard.emoji))
              ? `${currentCard.emoji} `
              : ""}
            {formatCardText(lang === "de" ? currentCard.de : currentCard.en, players)}
          </p>

          {(currentCard.explanationEn || currentCard.explanationDe) && (
            <p className="text-xs text-text-muted">
              {lang === "de" ? currentCard.explanationDe ?? currentCard.explanationEn : currentCard.explanationEn ?? currentCard.explanationDe}
            </p>
          )}

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => setCardIndex((i) => i + 1)}
              className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400"
            >
              <Shuffle className="h-3.5 w-3.5" aria-hidden="true" />
              Next Card
            </button>
            {(deckId === "wayquest" || currentCard.ttsReady) && (
              <button
                type="button"
                onClick={speakCurrent}
                className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
              >
                <Volume2 className="h-3.5 w-3.5" aria-hidden="true" />
                {t("nexscore.tts_read")}
              </button>
            )}
            {currentCard.sourceUrl && (
              <a
                href={currentCard.sourceUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-accent-text hover:bg-surface-2"
              >
                <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                Source
              </a>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
