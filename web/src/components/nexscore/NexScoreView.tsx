// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Award, Gamepad2, HelpCircle, Search, Star, Wifi, WifiOff } from "lucide-react";
import { useI18n } from "../../i18n";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import { toggleExtensionState } from "../../lib/pluginsApi";
import {
  connectRoomSocket,
  deleteSyncRecord,
  fetchNexScoreStatus,
  loadLocalState,
  saveLocalState,
  syncNexScoreState,
  type RoomSocketHandle,
} from "../../lib/nexscore/api";
import {
  buildBackupJson,
  downloadTextFile,
  loadAutoSaves,
  loadFavorites,
  parseBackupJson,
  removeAutoSave,
  toggleFavorite,
} from "../../lib/nexscore/autoSave";
import {
  completeGamificationSession,
  createDefaultProfile,
  evaluateOfflineSession,
  fetchGamificationProfile,
  saveLocalGamificationProfile,
} from "../../lib/nexscore/gamification";
import { loadSfxPrefs, playAchievementChime, playBeep, type SfxPrefs } from "../../lib/nexscore/sfx";
import {
  applyIncomingRoomMessage,
  createInitialRoomLiveState,
  isClientLocked,
  type RoomLiveState,
} from "../../lib/nexscore/syncEngine";
import {
  NEXSCORE_CATALOG,
  type DigitalGameId,
  type GameCategory,
  type GamificationAchievement,
  type GamificationProfile,
  type GamificationSessionAward,
  type NexScoreActiveSave,
  type NexScoreGroup,
  type NexScorePlayer,
  type NexScoreRoom,
  type NexScoreSession,
  type NexScoreStatus,
  type PartyDeckId,
  type ScoreboardId,
} from "../../lib/nexscore/types";
import { AchievementToast } from "./AchievementToast";
import { DigitalGamesPanel } from "./DigitalGamesPanel";
import { GameEndCelebrationModal } from "./GameEndCelebrationModal";
import { GamificationPanel } from "./GamificationPanel";
import { MultiplayerClientOverlay } from "./MultiplayerClientOverlay";
import { MultiplayerTab } from "./MultiplayerTab";
import { PartyDecksPanel } from "./PartyDecksPanel";
import { PlayersHistoryTab } from "./PlayersHistoryTab";
import { ResumeBanner } from "./ResumeBanner";
import { RulesHelpModal } from "./RulesHelpModal";
import { ScoreboardsPanel } from "./ScoreboardsPanel";
import { SudokuPanel } from "./SudokuPanel";
import { WinnerConfettiOverlay } from "./WinnerConfettiOverlay";

export type NexScoreTabId = "games" | "gamification" | "history" | "multiplayer";

export interface NexScoreViewProps {
  optInDisabled?: boolean;
  onEnablePlugin?: () => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}

export function NexScoreView({ optInDisabled = false, onEnablePlugin, onHandoff }: NexScoreViewProps) {
  const { t } = useI18n();
  const [tab, setTab] = useState<NexScoreTabId>("games");
  const [activeCategory, setActiveCategory] = useState<GameCategory>("scoreboard");
  const [selectedScoreboard, setSelectedScoreboard] = useState<ScoreboardId>("volleyball");
  const [selectedDigital, setSelectedDigital] = useState<DigitalGameId>("wizard");
  const [selectedDeck, setSelectedDeck] = useState<PartyDeckId>("sipdeck");
  const [searchQuery, setSearchQuery] = useState("");
  const [favorites, setFavorites] = useState<string[]>(() => loadFavorites());
  const [autoSaves, setAutoSaves] = useState<NexScoreActiveSave[]>(() => loadAutoSaves());
  const [helpOpen, setHelpOpen] = useState(false);
  const [sfxPrefs, setSfxPrefs] = useState<SfxPrefs>(() => loadSfxPrefs());

  const [status, setStatus] = useState<NexScoreStatus>({ online: false });
  const [enabling, setEnabling] = useState(false);
  const [syncNotice, setSyncNotice] = useState<string | null>(null);
  const [liveRoomNotice, setLiveRoomNotice] = useState<string | null>(null);

  const [players, setPlayers] = useState<NexScorePlayer[]>(() => loadLocalState().players);
  const [groups, setGroups] = useState<NexScoreGroup[]>(() => loadLocalState().groups);
  const [sessions, setSessions] = useState<NexScoreSession[]>(() => loadLocalState().sessions);
  const [sudokuStatsSnapshot, setSudokuStatsSnapshot] = useState<Record<string, unknown> | undefined>(() => loadLocalState().sudoku_stats);

  // Gamification state
  const primaryPlayer = players[0] ?? { id: "p-1", name: "Alex", color: "#38bdf8", wins: 0, gamesPlayed: 0 };
  const [gamProfile, setGamProfile] = useState<GamificationProfile>(() => createDefaultProfile(primaryPlayer.id, primaryPlayer.name));
  const [gamOffline, setGamOffline] = useState(true);
  const [celebration, setCelebration] = useState<{ award: GamificationSessionAward; title: string } | null>(null);
  const [toastAch, setToastAch] = useState<GamificationAchievement | null>(null);
  const [confettiActive, setConfettiActive] = useState(false);

  // Lifted Room WebSocket (persists across tab switches!)
  const [liveRoom, setLiveRoom] = useState<RoomLiveState | null>(null);
  const socketRef = useRef<RoomSocketHandle | null>(null);

  const refreshStatus = useCallback(async () => {
    setStatus(await fetchNexScoreStatus());
  }, []);

  useEffect(() => {
    if (optInDisabled) return;
    void refreshStatus();
  }, [optInDisabled, refreshStatus]);

  useEffect(() => {
    if (optInDisabled) return;
    void fetchGamificationProfile(primaryPlayer.id, primaryPlayer.name).then((res) => {
      setGamProfile(res.profile);
      setGamOffline(res.offline);
    });
  }, [optInDisabled, primaryPlayer.id, primaryPlayer.name]);

  useEffect(() => {
    saveLocalState(players, groups, sessions, { active_saves: autoSaves, sudoku_stats: sudokuStatsSnapshot });
  }, [players, groups, sessions, autoSaves, sudokuStatsSnapshot]);

  useEffect(() => () => { socketRef.current?.close(); socketRef.current = null; }, []);

  const handleLeaveRoom = useCallback(() => {
    socketRef.current?.close();
    socketRef.current = null;
    setLiveRoom(null);
    setLiveRoomNotice(null);
  }, []);

  const handleConnectRoom = useCallback((room: NexScoreRoom, playerName: string) => {
    socketRef.current?.close();
    const initial = createInitialRoomLiveState(room, primaryPlayer.id);
    setLiveRoom(initial);
    if (room.localOnly) return;
    socketRef.current = connectRoomSocket(room.code, {
      playerName,
      playerId: primaryPlayer.id,
      hubWsUrl: status.options?.hub_ws_url || undefined,
      onOpen: () => {
        setLiveRoom((prev) => (prev ? { ...prev, wsConnected: true, events: [`WS connected (${room.code}).`, ...prev.events].slice(0, 16) } : prev));
      },
      onClose: () => {
        setLiveRoom((prev) => (prev ? { ...prev, wsConnected: false } : prev));
      },
      onError: () => {
        setLiveRoom((prev) => (prev ? { ...prev, wsConnected: false } : prev));
      },
      onMessage: (msg) => {
        setLiveRoom((prev) => {
          if (!prev) return prev;
          const applied = applyIncomingRoomMessage(prev, msg);
          if (applied.notice) setLiveRoomNotice(applied.notice);
          if (applied.stateUpdated) {
            if (Array.isArray(applied.stateUpdated.players)) setPlayers(applied.stateUpdated.players as NexScorePlayer[]);
            if (Array.isArray(applied.stateUpdated.sessions)) setSessions(applied.stateUpdated.sessions as NexScoreSession[]);
          }
          if (applied.awardsByPlayer) {
            const mine = applied.awardsByPlayer[primaryPlayer.id];
            if (mine && !mine.skipped) {
              setCelebration({ award: mine, title: room.gameId });
              if (mine.unlocked_achievements[0]) setToastAch(mine.unlocked_achievements[0]);
            }
          }
          return applied.next;
        });
      },
    });
  }, [primaryPlayer.id, status.options?.hub_ws_url]);

  const handleSendRoomState = useCallback((state: Record<string, unknown>, opts?: { lockedClients?: string[] }) => {
    socketRef.current?.sendState(state, opts);
  }, []);

  const handleEnable = async () => {
    setEnabling(true);
    try { await toggleExtensionState("nexscore", true); } catch { /* offline ok */ }
    finally { setEnabling(false); onEnablePlugin?.(); }
  };

  const handleSaveSession = async (gameId: string, gameTitle: string, scores: Record<string, number>, lowestWins = false) => {
    playBeep(sfxPrefs);
    setConfettiActive(true);
    const entries = Object.entries(scores);
    const sorted = [...entries].sort((a, b) => (lowestWins ? a[1] - b[1] : b[1] - a[1]));
    const winnerId = sorted[0]?.[0];
    const entry: NexScoreSession = {
      id: `sess-${Date.now()}`,
      gameId,
      gameTitle,
      category: activeCategory,
      startedAt: new Date().toISOString(),
      durationSeconds: 180,
      scores,
      winnerId,
      lowestWins,
      roomCode: liveRoom?.room.code,
      updated_at_ms: Date.now(),
    };
    setSessions((prev) => [entry, ...prev]);
    setSyncNotice("Session saved locally.");

    const gamEnabled = status.gamificationEnabled !== false && gamProfile.privacy.gamification_enabled;
    if (gamEnabled) {
      const won = winnerId === primaryPlayer.id || winnerId === primaryPlayer.name;
      const offlineEval = evaluateOfflineSession(gamProfile, {
        id: entry.id,
        gameId: gameId.replace(/^(sb|dg|pd)-/, ""),
        category: activeCategory,
        won,
        playerCount: Math.max(1, entries.length),
        durationSeconds: entry.durationSeconds,
        isRoom: Boolean(liveRoom),
      });
      setGamProfile(offlineEval.profile);
      if (!offlineEval.award.skipped) {
        setCelebration({ award: offlineEval.award, title: gameTitle });
        if (offlineEval.award.unlocked_achievements[0]) {
          playAchievementChime(sfxPrefs);
          setToastAch(offlineEval.award.unlocked_achievements[0]);
        }
      }
      void completeGamificationSession({
        id: entry.id,
        game_id: gameId.replace(/^(sb|dg|pd)-/, ""),
        duration_s: entry.durationSeconds,
        room_code: liveRoom?.room.code,
        players: entries.map(([pid, pts], i) => ({
          id: pid,
          name: players.find((p) => p.id === pid)?.name ?? pid,
          rank: sorted.findIndex((s) => s[0] === pid) + 1 || i + 1,
          won: pid === winnerId,
          score: pts,
        })),
      });
    }
  };

  const handleDeleteSession = (id: string) => {
    setSessions((prev) => prev.filter((s) => s.id !== id));
    void deleteSyncRecord("sessions", id);
  };

  const handleSync = async () => {
    const res = await syncNexScoreState({
      players,
      groups,
      sessions,
      active_saves: autoSaves,
      sudoku_stats: sudokuStatsSnapshot,
      gamification: [gamProfile as unknown as Record<string, unknown>],
      updatedAt: new Date().toISOString(),
    });
    if (res.data) {
      setPlayers(res.data.players);
      setGroups(res.data.groups);
      setSessions(res.data.sessions);
    }
    setSyncNotice(res.offline ? "Saved locally (hub offline)." : "Synced & merged with hub.");
  };

  const handleImportBackup = (raw: string): boolean => {
    const parsed = parseBackupJson(raw);
    if (!parsed) return false;
    setPlayers(parsed.players);
    setGroups(parsed.groups);
    setSessions(parsed.sessions);
    if (parsed.favorites.length > 0) setFavorites(parsed.favorites);
    if (parsed.activeSaves.length > 0) setAutoSaves(parsed.activeSaves);
    return true;
  };

  const searchHits = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return [];
    return NEXSCORE_CATALOG.filter((g) => g.title.toLowerCase().includes(q) || g.tags.some((tg) => tg.toLowerCase().includes(q)));
  }, [searchQuery]);

  const openCatalogEntry = (entry: (typeof NEXSCORE_CATALOG)[number]) => {
    setActiveCategory(entry.category);
    if (entry.scoreboardId) setSelectedScoreboard(entry.scoreboardId);
    if (entry.digitalId) setSelectedDigital(entry.digitalId);
    if (entry.deckId) setSelectedDeck(entry.deckId);
    setSearchQuery("");
  };

  const categories: Array<{ id: GameCategory; label: string; count: number }> = [
    { id: "scoreboard", label: t("nexscore.cat_scoreboards"), count: NEXSCORE_CATALOG.filter((g) => g.category === "scoreboard").length },
    { id: "digital", label: t("nexscore.cat_digital"), count: NEXSCORE_CATALOG.filter((g) => g.category === "digital").length },
    { id: "party_deck", label: t("nexscore.cat_party"), count: NEXSCORE_CATALOG.filter((g) => g.category === "party_deck").length },
    { id: "sudoku", label: t("nexscore.cat_sudoku"), count: 4 },
  ];

  const lockedOverlayActive = isClientLocked(liveRoom);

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
          <button type="button" onClick={() => setHelpOpen(true)} aria-label="Rules, Audio & Backup" className="inline-flex items-center gap-1 rounded-full border border-border bg-surface-2 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface">
            <HelpCircle className="h-3.5 w-3.5" aria-hidden="true" /> Rules
          </button>
          <span data-nexscore-online={status.online ? "true" : "false"} className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium ${status.online ? "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30" : "bg-surface-2 text-text-muted ring-1 ring-border"}`}>
            {status.online ? <Wifi className="h-3.5 w-3.5" aria-hidden="true" /> : <WifiOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {status.online ? t("common.online") : t("common.offline")}
          </span>
          <HandoffActionButton onOpen={onHandoff} payload={{ kind: "virtual_app", title: t("nexscore.title"), virtual_app_id: "nexscore", virtual_app_route: "nexscore", virtual_app_state_json: JSON.stringify({ tab, activeCategory }) }} />
        </div>
      </div>

      {liveRoomNotice && !optInDisabled && (
        <div className="rounded-xl border border-emerald-400/30 bg-emerald-500/10 px-3 py-1.5 text-xs text-ok">{liveRoomNotice}</div>
      )}

      {optInDisabled ? (
        <div data-opt-in-banner="true" className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-dashed border-violet-400/40 bg-violet-500/10 p-6">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <span className="rounded bg-violet-500/20 px-1.5 py-0.5 text-[10px] font-semibold uppercase text-accent-text">{t("plugins.opt_in_badge")}</span>
              <span className="text-sm font-semibold text-text">{t("nexscore.opt_in_title")}</span>
            </div>
            <p className="text-xs text-text-muted">{t("nexscore.opt_in_hint")}</p>
          </div>
          <button type="button" disabled={enabling} onClick={() => void handleEnable()} className="rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50">
            {enabling ? t("common.loading") : t("nexscore.enable_button")}
          </button>
        </div>
      ) : (
        <>
          {autoSaves[0] && (
            <ResumeBanner save={autoSaves[0]} onResume={(sv) => { setTab("games"); setActiveCategory(sv.category); }} onDiscard={(id) => setAutoSaves(removeAutoSave(id))} />
          )}

          <div role="tablist" aria-label={t("nexscore.title")} className="flex flex-wrap items-center gap-2">
            {([
              ["games", t("nexscore.tab_games")],
              ["gamification", "Career & XP"],
              ["history", t("nexscore.tab_history")],
              ["multiplayer", t("nexscore.tab_multiplayer")],
            ] as const).map(([id, label]) => (
              <button key={id} role="tab" type="button" aria-selected={tab === id} onClick={() => setTab(id)}
                className={`inline-flex items-center gap-1 rounded-xl px-3.5 py-1.5 text-xs font-semibold transition ${tab === id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"}`}>
                {id === "gamification" && <Award className="h-3.5 w-3.5" aria-hidden="true" />}
                {label}
              </button>
            ))}
          </div>

          {tab === "games" && (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center gap-2">
                <div className="relative min-w-[200px] flex-1">
                  <Search className="pointer-events-none absolute top-2 left-2.5 h-3.5 w-3.5 text-text-muted" aria-hidden="true" />
                  <input value={searchQuery} onChange={(e) => setSearchQuery(e.target.value)} placeholder="Search games…" aria-label="Search games" className="w-full rounded-xl border border-border bg-surface/60 py-1.5 pr-3 pl-8 text-xs text-text" />
                </div>
                {favorites.slice(0, 4).map((fid) => {
                  const g = NEXSCORE_CATALOG.find((x) => x.id === fid);
                  return g ? (
                    <button key={fid} type="button" onClick={() => openCatalogEntry(g)} className="inline-flex items-center gap-1 rounded-xl border border-amber-400/40 bg-amber-500/10 px-2.5 py-1 text-[11px] font-medium text-warn">
                      <Star className="h-3 w-3 fill-current" aria-hidden="true" /> {g.title.replace(" (Digital + Bots)", "")}
                    </button>
                  ) : null;
                })}
              </div>

              {searchHits.length > 0 && (
                <div className="flex flex-wrap gap-1.5 rounded-xl border border-border bg-surface/50 p-2 text-xs">
                  {searchHits.map((g) => {
                    const isFav = favorites.includes(g.id);
                    return (
                      <div key={g.id} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1">
                        <button type="button" onClick={() => openCatalogEntry(g)} className="font-medium text-text hover:text-accent-text">{g.title}</button>
                        <button type="button" aria-label={`Favorite ${g.title}`} onClick={() => setFavorites(toggleFavorite(g.id))} className={isFav ? "text-warn" : "text-text-muted"}>
                          <Star className={`h-3 w-3 ${isFav ? "fill-current" : ""}`} />
                        </button>
                      </div>
                    );
                  })}
                </div>
              )}

              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                {categories.map((cat) => (
                  <button key={cat.id} type="button" aria-pressed={activeCategory === cat.id}
                    onClick={() => { setActiveCategory(cat.id); if (cat.id === "scoreboard") setSelectedScoreboard("volleyball"); if (cat.id === "digital") setSelectedDigital("wizard"); if (cat.id === "party_deck") setSelectedDeck("sipdeck"); }}
                    className={`rounded-2xl border p-3 text-left transition ${activeCategory === cat.id ? "border-sky-400/50 bg-sky-500/15 text-text" : "border-border bg-surface/50 text-text-muted hover:text-text"}`}>
                    <div className="text-xs font-semibold">{cat.label}</div>
                    <div className="mt-0.5 text-[11px] text-text-muted">{cat.count}</div>
                  </button>
                ))}
              </div>

              {activeCategory === "scoreboard" && <ScoreboardsPanel players={players} groups={groups} initialScoreboard={selectedScoreboard} onSaveSession={(gid, title, scores, lw) => void handleSaveSession(gid, title, scores, lw)} />}
              {activeCategory === "digital" && <DigitalGamesPanel initialGame={selectedDigital} onSaveSession={(gid, title, scores) => void handleSaveSession(gid, title, scores)} />}
              {activeCategory === "party_deck" && <PartyDecksPanel players={players} initialDeck={selectedDeck} pluginOptions={status.options} onSaveSession={(gid, title, scores) => void handleSaveSession(gid, title, scores)} />}
              {activeCategory === "sudoku" && <SudokuPanel coopClaims={liveRoom?.sudokuClaims} onSendClaim={(c) => socketRef.current?.sendSudokuClaim(c)} onStatsSync={(st) => setSudokuStatsSnapshot(st as unknown as Record<string, unknown>)} />}
            </div>
          )}

          {tab === "gamification" && (
            <GamificationPanel
              profile={gamProfile}
              onProfileChange={(next) => { setGamProfile(next); saveLocalGamificationProfile(next); }}
              offline={gamOffline}
            />
          )}

          {tab === "history" && (
            <PlayersHistoryTab
              players={players} groups={groups} sessions={sessions}
              onAddPlayer={(name, color) => setPlayers((prev) => [...prev, { id: `p-${Date.now()}`, name, color, wins: 0, gamesPlayed: 0, updated_at_ms: Date.now() }])}
              onUpdatePlayer={(id, name, color) => setPlayers((prev) => prev.map((p) => (p.id === id ? { ...p, name, color, updated_at_ms: Date.now() } : p)))}
              onDeletePlayer={(id) => { setPlayers((prev) => prev.filter((p) => p.id !== id)); setGroups((prev) => prev.map((g) => ({ ...g, playerIds: g.playerIds.filter((pid) => pid !== id) }))); void deleteSyncRecord("players", id); }}
              onAddGroup={(name, playerIds) => setGroups((prev) => [...prev, { id: `g-${Date.now()}`, name, playerIds, createdAt: new Date().toISOString(), updated_at_ms: Date.now() }])}
              onDeleteGroup={(id) => { setGroups((prev) => prev.filter((g) => g.id !== id)); void deleteSyncRecord("groups", id); }}
              onDeleteSession={handleDeleteSession}
              onSync={handleSync} syncNotice={syncNotice}
            />
          )}

          {tab === "multiplayer" && (
            <MultiplayerTab liveRoom={liveRoom} onConnectRoom={handleConnectRoom} onLeaveRoom={handleLeaveRoom} onSendState={handleSendRoomState} />
          )}
        </>
      )}

      {lockedOverlayActive && liveRoom && <MultiplayerClientOverlay live={liveRoom} onLeave={handleLeaveRoom} />}
      <WinnerConfettiOverlay active={confettiActive} onDone={() => setConfettiActive(false)} />
      <GameEndCelebrationModal award={celebration?.award ?? null} gameTitle={celebration?.title ?? ""} onClose={() => setCelebration(null)} />
      <AchievementToast achievement={toastAch} onClose={() => setToastAch(null)} />
      <RulesHelpModal
        open={helpOpen}
        onClose={() => setHelpOpen(false)}
        sfxPrefs={sfxPrefs}
        onSfxChange={setSfxPrefs}
        onExportBackup={() => downloadTextFile(buildBackupJson({ players, groups, sessions, favorites, activeSaves: autoSaves }), "nexscore-backup.json")}
        onImportBackup={handleImportBackup}
      />
    </div>
  );
}
