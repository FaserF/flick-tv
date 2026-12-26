// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Gamepad2, Wifi, WifiOff } from "lucide-react";
import { useI18n } from "../../i18n";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import { toggleExtensionState } from "../../lib/pluginsApi";
import {
  fetchNexScoreStatus,
  loadLocalState,
  saveLocalState,
  syncNexScoreState,
} from "../../lib/nexscore/api";
import {
  NEXSCORE_CATALOG,
  type DigitalGameId,
  type GameCategory,
  type NexScoreGroup,
  type NexScorePlayer,
  type NexScoreSession,
  type NexScoreStatus,
  type PartyDeckId,
  type ScoreboardId,
} from "../../lib/nexscore/types";
import { DigitalGamesPanel } from "./DigitalGamesPanel";
import { MultiplayerTab } from "./MultiplayerTab";
import { PartyDecksPanel } from "./PartyDecksPanel";
import { PlayersHistoryTab } from "./PlayersHistoryTab";
import { ScoreboardsPanel } from "./ScoreboardsPanel";
import { SudokuPanel } from "./SudokuPanel";

export type NexScoreTabId = "games" | "history" | "multiplayer";

export interface NexScoreViewProps {
  optInDisabled?: boolean;
  onEnablePlugin?: () => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}

export function NexScoreView({
  optInDisabled = false,
  onEnablePlugin,
  onHandoff,
}: NexScoreViewProps) {
  const { t } = useI18n();
  const [tab, setTab] = useState<NexScoreTabId>("games");
  const [activeCategory, setActiveCategory] = useState<GameCategory>("scoreboard");
  const [selectedScoreboard, setSelectedScoreboard] = useState<ScoreboardId>("volleyball");
  const [selectedDigital, setSelectedDigital] = useState<DigitalGameId>("wizard");
  const [selectedDeck, setSelectedDeck] = useState<PartyDeckId>("sipdeck");
  const [status, setStatus] = useState<NexScoreStatus>({ online: false });
  const [enabling, setEnabling] = useState(false);
  const [syncNotice, setSyncNotice] = useState<string | null>(null);
  const [liveRoomNotice, setLiveRoomNotice] = useState<string | null>(null);

  const [players, setPlayers] = useState<NexScorePlayer[]>(() => loadLocalState().players);
  const [groups, setGroups] = useState<NexScoreGroup[]>(() => loadLocalState().groups);
  const [sessions, setSessions] = useState<NexScoreSession[]>(() => loadLocalState().sessions);

  const refreshStatus = useCallback(async () => {
    setStatus(await fetchNexScoreStatus());
  }, []);

  useEffect(() => {
    if (optInDisabled) return;
    void refreshStatus();
  }, [optInDisabled, refreshStatus]);

  useEffect(() => {
    saveLocalState(players, groups, sessions);
  }, [players, groups, sessions]);

  const handleEnable = async () => {
    setEnabling(true);
    try {
      await toggleExtensionState("nexscore", true);
    } catch {
      // Allow local feature flag activation even when offline
    } finally {
      setEnabling(false);
      onEnablePlugin?.();
    }
  };

  const handleSaveSession = (gameId: string, gameTitle: string, scores: Record<string, number>, lowestWins = false) => {
    const entry: NexScoreSession = {
      id: `sess-${Date.now()}`,
      gameId,
      gameTitle,
      category: activeCategory,
      startedAt: new Date().toISOString(),
      scores,
      lowestWins,
      updated_at_ms: Date.now(),
    };
    setSessions((prev) => [entry, ...prev]);
    setSyncNotice("Session saved locally.");
  };

  const handleAddPlayer = (name: string, color: string) => {
    setPlayers((prev) => [...prev, { id: `p-${Date.now()}`, name, color, wins: 0, gamesPlayed: 0, updated_at_ms: Date.now() }]);
  };

  const handleUpdatePlayer = (id: string, name: string, color: string) => {
    setPlayers((prev) => prev.map((p) => (p.id === id ? { ...p, name, color, updated_at_ms: Date.now() } : p)));
  };

  const handleDeletePlayer = (id: string) => {
    setPlayers((prev) => prev.filter((p) => p.id !== id));
    setGroups((prev) => prev.map((g) => ({ ...g, playerIds: g.playerIds.filter((pid) => pid !== id) })));
  };

  const handleAddGroup = (name: string, playerIds: string[]) => {
    setGroups((prev) => [...prev, { id: `g-${Date.now()}`, name, playerIds, createdAt: new Date().toISOString(), updated_at_ms: Date.now() }]);
  };

  const handleDeleteGroup = (id: string) => {
    setGroups((prev) => prev.filter((g) => g.id !== id));
  };

  const handleDeleteSession = (id: string) => {
    setSessions((prev) => prev.filter((s) => s.id !== id));
  };

  const handleSync = async () => {
    const res = await syncNexScoreState({
      players,
      groups,
      sessions,
      updatedAt: new Date().toISOString(),
    });
    if (res.data) {
      setPlayers(res.data.players);
      setGroups(res.data.groups);
      setSessions(res.data.sessions);
    }
    setSyncNotice(res.offline ? "Saved locally (hub offline)." : "Synced & merged with hub.");
  };

  const handleIncomingRoomState = (roomCode: string, state: Record<string, unknown>) => {
    if (Array.isArray(state.players)) {
      setPlayers(state.players as NexScorePlayer[]);
    }
    if (Array.isArray(state.sessions)) {
      setSessions(state.sessions as NexScoreSession[]);
    }
    setLiveRoomNotice(`Live update from room ${roomCode}`);
  };

  const categories: Array<{ id: GameCategory; label: string; count: number }> = [
    { id: "scoreboard", label: t("nexscore.cat_scoreboards"), count: NEXSCORE_CATALOG.filter((g) => g.category === "scoreboard").length },
    { id: "digital", label: t("nexscore.cat_digital"), count: NEXSCORE_CATALOG.filter((g) => g.category === "digital").length },
    { id: "party_deck", label: t("nexscore.cat_party"), count: NEXSCORE_CATALOG.filter((g) => g.category === "party_deck").length },
    { id: "sudoku", label: t("nexscore.cat_sudoku"), count: 4 },
  ];

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-text">
            <Gamepad2 className="h-5 w-5 text-accent-text" aria-hidden="true" />
            {t("nexscore.title")}
          </h1>
          <p className="text-sm text-text-muted">{t("nexscore.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span
            data-nexscore-online={status.online ? "true" : "false"}
            className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium ${
              status.online ? "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30" : "bg-surface-2 text-text-muted ring-1 ring-border"
            }`}
          >
            {status.online ? <Wifi className="h-3.5 w-3.5" aria-hidden="true" /> : <WifiOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {status.online ? t("common.online") : t("common.offline")}
          </span>
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("nexscore.title"),
              virtual_app_id: "nexscore",
              virtual_app_route: "nexscore",
              virtual_app_state_json: JSON.stringify({ tab, activeCategory }),
            }}
          />
        </div>
      </div>

      {liveRoomNotice && !optInDisabled && (
        <div className="rounded-xl border border-emerald-400/30 bg-emerald-500/10 px-3 py-1.5 text-xs text-ok">
          {liveRoomNotice}
        </div>
      )}

      {optInDisabled ? (
        <div
          data-opt-in-banner="true"
          className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-dashed border-violet-400/40 bg-violet-500/10 p-6"
        >
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <span className="rounded bg-violet-500/20 px-1.5 py-0.5 text-[10px] font-semibold uppercase text-violet-300">
                {t("plugins.opt_in_badge")}
              </span>
              <span className="text-sm font-semibold text-text">{t("nexscore.opt_in_title")}</span>
            </div>
            <p className="text-xs text-text-muted">{t("nexscore.opt_in_hint")}</p>
          </div>
          <button
            type="button"
            disabled={enabling}
            onClick={() => void handleEnable()}
            className="rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
          >
            {enabling ? t("common.loading") : t("nexscore.enable_button")}
          </button>
        </div>
      ) : (
        <>
          <div role="tablist" aria-label={t("nexscore.title")} className="flex flex-wrap gap-2">
            {([
              ["games", t("nexscore.tab_games")],
              ["history", t("nexscore.tab_history")],
              ["multiplayer", t("nexscore.tab_multiplayer")],
            ] as const).map(([id, label]) => (
              <button
                key={id} role="tab" type="button" aria-selected={tab === id}
                onClick={() => setTab(id)}
                className={`rounded-xl px-3.5 py-1.5 text-xs font-semibold transition ${
                  tab === id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          {tab === "games" && (
            <div className="space-y-4">
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                {categories.map((cat) => (
                  <button
                    key={cat.id} type="button" aria-pressed={activeCategory === cat.id}
                    onClick={() => {
                      setActiveCategory(cat.id);
                      if (cat.id === "scoreboard") setSelectedScoreboard("volleyball");
                      if (cat.id === "digital") setSelectedDigital("wizard");
                      if (cat.id === "party_deck") setSelectedDeck("sipdeck");
                    }}
                    className={`rounded-2xl border p-3 text-left transition ${
                      activeCategory === cat.id ? "border-sky-400/50 bg-sky-500/15 text-text" : "border-border bg-surface/50 text-text-muted hover:text-text"
                    }`}
                  >
                    <div className="text-xs font-semibold">{cat.label}</div>
                    <div className="mt-0.5 text-[11px] text-text-muted">{cat.count}</div>
                  </button>
                ))}
              </div>

              {activeCategory === "scoreboard" && <ScoreboardsPanel players={players} initialScoreboard={selectedScoreboard} onSaveSession={handleSaveSession} />}
              {activeCategory === "digital" && <DigitalGamesPanel initialGame={selectedDigital} onSaveSession={handleSaveSession} />}
              {activeCategory === "party_deck" && <PartyDecksPanel players={players} initialDeck={selectedDeck} />}
              {activeCategory === "sudoku" && <SudokuPanel />}
            </div>
          )}

          {tab === "history" && (
            <PlayersHistoryTab
              players={players} groups={groups} sessions={sessions}
              onAddPlayer={handleAddPlayer} onUpdatePlayer={handleUpdatePlayer} onDeletePlayer={handleDeletePlayer}
              onAddGroup={handleAddGroup} onDeleteGroup={handleDeleteGroup} onDeleteSession={handleDeleteSession}
              onSync={handleSync} syncNotice={syncNotice}
            />
          )}

          {tab === "multiplayer" && <MultiplayerTab onIncomingState={handleIncomingRoomState} />}
        </>
      )}
    </div>
  );
}
