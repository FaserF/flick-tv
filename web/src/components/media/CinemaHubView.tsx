// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Clapperboard, Film, RefreshCw, Search, Server, Sparkles } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import {
  deleteDvrTimer,
  fetchCinemaContinueWatching,
  fetchCinemaEveningFeed,
  fetchCinemaItemDetail,
  fetchCinemaLibraries,
  fetchCinemaNewsletterPrefs,
  fetchCinemaPlayback,
  fetchCinemaServers,
  fetchCinemaWeeklyDigest,
  fetchDvrTimers,
  fetchSeerrDiscover,
  fetchSeerrRequests,
  fetchWatchParties,
  postWatchPartyAction,
  searchCinemaCatalog,
  submitSeerrRequest,
  updateCinemaNewsletterPrefs,
  type CinemaItem,
  type CinemaLibrary,
  type CinemaNewsletterPrefs,
  type CinemaPlaybackInfo,
  type CinemaServer,
  type DvrTimer,
  type EveningFeedResponse,
  type EveningRecommendationItem,
  type SeerrDiscoverItem,
  type SeerrRequestItem,
  type WatchPartyRoom,
  type WeeklyDigestResponse,
} from "../../media/cinemaApi";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import { CinemaEveningSection } from "./CinemaEveningSection";
import { CinemaPlayerPanel } from "./CinemaPlayerPanel";
import { CinemaPartyDvrPanels } from "./CinemaPartyDvrPanels";

export interface CinemaHubViewProps {
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}

export function CinemaHubView({ onHandoff }: CinemaHubViewProps = {}) {
  const [servers, setServers] = useState<CinemaServer[]>([]);
  const [configured, setConfigured] = useState<boolean | null>(null);
  const [activeServerId, setActiveServerId] = useState("");
  const [libraries, setLibraries] = useState<CinemaLibrary[]>([]);
  const [continueWatching, setContinueWatching] = useState<CinemaItem[]>([]);
  const [collections, setCollections] = useState<CinemaItem[]>([]);
  const [searchQuery, setSearchQuery] = useState("");
  const [searchSource, setSearchSource] = useState("");
  const [searchResults, setSearchResults] = useState<CinemaItem[]>([]);
  const [searching, setSearching] = useState(false);

  const [seerrKind, setSeerrKind] = useState<"trending" | "movies" | "tv">("trending");
  const [seerrItems, setSeerrItems] = useState<SeerrDiscoverItem[]>([]);
  const [seerrRequests, setSeerrRequests] = useState<SeerrRequestItem[]>([]);
  const [dvrTimers, setDvrTimers] = useState<DvrTimer[]>([]);
  const [eveningPreset, setEveningPreset] = useState("all");
  const [eveningFeed, setEveningFeed] = useState<EveningFeedResponse | null>(null);
  const [eveningLoading, setEveningLoading] = useState(false);
  const [weeklyDigest, setWeeklyDigest] = useState<WeeklyDigestResponse | null>(null);
  const [newsletterPrefs, setNewsletterPrefs] = useState<CinemaNewsletterPrefs>({
    includeWatchedOrInProgress: false,
  });
  const [savingPrefs, setSavingPrefs] = useState(false);

  const [watchParties, setWatchParties] = useState<WatchPartyRoom[]>([]);
  const [activeParty, setActiveParty] = useState<WatchPartyRoom | null>(null);
  const [joinCode, setJoinCode] = useState("");

  const [selectedItem, setSelectedItem] = useState<CinemaItem | null>(null);
  const [playback, setPlayback] = useState<CinemaPlaybackInfo | null>(null);
  const [loadingPlayer, setLoadingPlayer] = useState(false);
  const [loading, setLoading] = useState(true);
  const [notice, setNotice] = useState<string | null>(null);

  const showNotice = (msg: string) => {
    setNotice(msg);
    window.setTimeout(() => setNotice(null), 3500);
  };

  const loadOverview = useCallback(async (serverId: string) => {
    setLoading(true);
    const [srvRes, libRes, cwRes, colRes, dvrRes, wpRes, seerrReqRes, digestRes, prefsRes] = await Promise.allSettled([
      fetchCinemaServers(false),
      fetchCinemaLibraries(serverId),
      fetchCinemaContinueWatching(20, serverId),
      searchCinemaCatalog("Collection", { mediaTypes: "BoxSet,CollectionFolder", useAi: false, serverId, limit: 12 }),
      fetchDvrTimers(serverId),
      fetchWatchParties(),
      fetchSeerrRequests(12),
      fetchCinemaWeeklyDigest({ serverId }),
      fetchCinemaNewsletterPrefs(serverId),
    ]);
    if (srvRes.status === "fulfilled") {
      setConfigured(srvRes.value.configured !== false && (srvRes.value.servers?.length ?? 0) > 0);
      setServers(srvRes.value.servers ?? []);
    } else {
      setConfigured(false);
    }
    if (libRes.status === "fulfilled") setLibraries(libRes.value.libraries ?? []);
    if (cwRes.status === "fulfilled") setContinueWatching(cwRes.value.items ?? []);
    if (colRes.status === "fulfilled") setCollections(colRes.value.items ?? []);
    if (dvrRes.status === "fulfilled") setDvrTimers(dvrRes.value.timers ?? []);
    if (wpRes.status === "fulfilled") setWatchParties(wpRes.value.rooms ?? []);
    if (seerrReqRes.status === "fulfilled") setSeerrRequests(seerrReqRes.value.requests ?? []);
    if (digestRes.status === "fulfilled") setWeeklyDigest(digestRes.value);
    if (prefsRes.status === "fulfilled") {
      setNewsletterPrefs({
        ...prefsRes.value,
        includeWatchedOrInProgress: Boolean(prefsRes.value.includeWatchedOrInProgress),
      });
    }
    setLoading(false);
  }, []);

  const loadEveningFeed = useCallback(async (serverId: string, preset: string, forceRefresh = false) => {
    setEveningLoading(true);
    try {
      const feed = await fetchCinemaEveningFeed({ serverId, preset, forceRefresh });
      setEveningFeed(feed);
    } catch {
      setEveningFeed(null);
    } finally {
      setEveningLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadOverview(activeServerId);
  }, [activeServerId, loadOverview]);

  useEffect(() => {
    void loadEveningFeed(activeServerId, eveningPreset, false);
  }, [activeServerId, eveningPreset, loadEveningFeed]);

  useEffect(() => {
    void fetchSeerrDiscover(seerrKind)
      .then((res) => setSeerrItems(res.results ?? []))
      .catch(() => setSeerrItems([]));
  }, [seerrKind]);

  const openCinemaItem = async (item: CinemaItem) => {
    setSelectedItem(item);
    setPlayback(null);
    setLoadingPlayer(true);
    const [detailRes, pbRes] = await Promise.allSettled([
      fetchCinemaItemDetail(item.id, activeServerId),
      fetchCinemaPlayback(item.id, activeServerId),
    ]);
    if (detailRes.status === "fulfilled" && detailRes.value.item) {
      setSelectedItem(detailRes.value.item);
    }
    if (pbRes.status === "fulfilled") {
      setPlayback(pbRes.value);
    }
    setLoadingPlayer(false);
  };

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    const q = searchQuery.trim();
    if (!q) return;
    setSearching(true);
    try {
      const res = await searchCinemaCatalog(q, { serverId: activeServerId, useAi: true, limit: 24 });
      setSearchResults(res.items ?? []);
      setSearchSource(res.source ?? "");
    } catch {
      setSearchResults([]);
    } finally {
      setSearching(false);
    }
  };

  const handleCreateParty = async () => {
    try {
      const res = await postWatchPartyAction({
        action: "create",
        item_id: selectedItem?.id ?? "",
        title: selectedItem?.title ?? "Cinema Watch Party",
        is_playing: false,
      });
      if (res.room) {
        setActiveParty(res.room);
        setWatchParties((prev) => [res.room!, ...prev.filter((r) => r.code !== res.room!.code)]);
        showNotice(`Watch Party ${res.room.code} created.`);
      }
    } catch {
      showNotice("Could not create Watch Party room.");
    }
  };

  const handleJoinParty = async (code: string) => {
    const clean = code.trim().toUpperCase();
    if (!clean) return;
    try {
      const res = await postWatchPartyAction({ action: "join", code: clean });
      if (res.room) {
        setActiveParty(res.room);
        setJoinCode("");
        showNotice(`Joined Watch Party ${res.room.code}.`);
      }
    } catch {
      showNotice(`Watch Party ${clean} not found.`);
    }
  };

  const handleLeaveParty = async () => {
    if (!activeParty) return;
    const code = activeParty.code;
    try {
      await postWatchPartyAction({ action: "leave", code });
    } catch (err) {
      showNotice(err instanceof Error ? `Watch Party leave error: ${err.message}` : "Failed to leave room.");
    }
    setActiveParty(null);
    setWatchParties((prev) => prev.filter((r) => r.code !== code));
  };

  const handleDeleteTimer = async (timerId: string) => {
    setDvrTimers((prev) => prev.filter((t) => (t.Id || t.id) !== timerId));
    try {
      await deleteDvrTimer(timerId, activeServerId);
      showNotice("DVR timer cancelled.");
    } catch (err) {
      showNotice(err instanceof Error ? `Could not cancel DVR timer: ${err.message}` : "DVR cancel failed.");
    }
  };

  const handleSeerrRequest = async (item: SeerrDiscoverItem) => {
    const mType = item.media_type === "tv" ? "tv" : "movie";
    try {
      await submitSeerrRequest(mType, item.id);
      showNotice(`Requested "${item.title}" via Seerr.`);
      const reqs = await fetchSeerrRequests(12);
      setSeerrRequests(reqs.requests ?? []);
    } catch {
      showNotice("Seerr request failed.");
    }
  };

  const handleToggleIncludeWatched = async (nextVal: boolean) => {
    setNewsletterPrefs((prev) => ({ ...prev, includeWatchedOrInProgress: nextVal }));
    setSavingPrefs(true);
    try {
      const saved = await updateCinemaNewsletterPrefs({ includeWatchedOrInProgress: nextVal }, activeServerId);
      setNewsletterPrefs({ ...saved, includeWatchedOrInProgress: Boolean(saved.includeWatchedOrInProgress) });
      showNotice("Newsletter-Einstellungen gespeichert.");
    } catch {
      showNotice("Newsletter-Einstellungen lokal vorgemerkt (StreamHub nicht erreichbar).");
    } finally {
      setSavingPrefs(false);
    }
  };

  const openRecommendation = (rec: EveningRecommendationItem) =>
    void openCinemaItem({
      id: rec.id,
      title: rec.title,
      type: rec.mediaType === "series" ? "Series" : "Movie",
      production_year: rec.year ?? undefined,
      image_url: rec.posterUrl ?? undefined,
      genres: rec.genres,
    });

  return (
    <div className="space-y-7">
      {/* Header + Server Selector + Search */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1.5 text-sm font-bold text-[var(--faserf-text)]">
            <Clapperboard className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Cinema Hub
          </span>
          {servers.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {servers.map((srv) => {
                const selected = activeServerId ? activeServerId === srv.id : srv.is_primary;
                return (
                  <button
                    key={srv.id}
                    type="button"
                    onClick={() => setActiveServerId(srv.id)}
                    className={`inline-flex min-h-[34px] items-center gap-1.5 rounded-full px-3 text-xs font-medium transition ${
                      selected
                        ? "bg-[var(--faserf-accent)] text-on-accent"
                        : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                    }`}
                  >
                    <Server className="h-3 w-3" aria-hidden="true" />
                    {srv.name}
                  </button>
                );
              })}
            </div>
          )}
        </div>
        <button
          type="button"
          onClick={() => void loadOverview(activeServerId)}
          aria-label="Refresh Cinema Hub"
          className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-xs text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          Refresh
        </button>
      </div>

      {notice && (
        <div
          role="status"
          className="rounded-2xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_12%,transparent)] px-3.5 py-2 text-xs text-[var(--faserf-text)]"
        >
          {notice}
        </div>
      )}

      {!loading && configured === false && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-dashed border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 text-xs text-[var(--faserf-text-muted)]"
        >
          <span>
            Jellyfin / Emby is not configured yet. Connect your media server in <strong className="text-[var(--faserf-text)]">Provider Vault</strong> or hub settings to stream movies, series, and DVR.
          </span>
        </div>
      )}

      {/* Cross-Server Cinema Search */}
      <form onSubmit={(e) => void handleSearch(e)} className="flex gap-2">
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--faserf-text-muted)]" />
          <input
            type="search"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search movies, series, episodes across Jellyfin / Emby…"
            className="min-h-[42px] w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] pl-10 pr-4 text-xs text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] backdrop-blur-xl focus:border-[var(--faserf-accent)] focus:outline-none"
          />
        </div>
        <button
          type="submit"
          disabled={searching}
          className="min-h-[42px] rounded-full bg-[var(--faserf-accent)] px-5 text-xs font-semibold text-on-accent transition hover:brightness-110 disabled:opacity-50"
        >
          {searching ? "Searching…" : "Search"}
        </button>
      </form>

      {selectedItem && (
        <CinemaPlayerPanel
          item={selectedItem}
          playback={playback}
          loading={loadingPlayer}
          serverId={activeServerId}
          watchParty={activeParty}
          onSyncWatchParty={
            activeParty
              ? (patch) =>
                  void postWatchPartyAction({
                    action: "sync",
                    code: activeParty.code,
                    item_id: selectedItem.id,
                    title: selectedItem.title,
                    ...patch,
                  })
                    .then((res) => {
                      if (res.room) setActiveParty(res.room);
                    })
                    .catch(() => undefined)
              : undefined
          }
          onHandoff={onHandoff}
          onClose={() => setSelectedItem(null)}
        />
      )}

      {/* Search Results */}
      {searchResults.length > 0 && (
        <HorizontalShelf
          title={
            <span className="inline-flex items-center gap-2">
              Search Results ({searchResults.length})
              {searchSource === "ai_search" && (
                <span className="inline-flex items-center gap-1 rounded-full bg-[color-mix(in_oklch,var(--faserf-accent)_16%,transparent)] px-2 py-0.5 text-[10px] font-semibold text-[var(--faserf-accent)]">
                  <Sparkles className="h-2.5 w-2.5" /> AI Search
                </span>
              )}
            </span>
          }
        >
          {searchResults.map((item) => (
            <div key={item.id} className="w-44 shrink-0">
              <ArtworkCard
                title={item.title}
                subtitle={item.series_name || (item.production_year ? String(item.production_year) : item.type)}
                artwork={item.image_url}
                shape="video"
                badge={item.official_rating || item.type}
                fallbackIcon={<Film className="h-6 w-6" />}
                onClick={() => void openCinemaItem(item)}
                onPlay={() => void openCinemaItem(item)}
              />
            </div>
          ))}
        </HorizontalShelf>
      )}

      {/* Evening Quick-Picker, 3 Canonical Rails, Weekly Digest & Newsletter Prefs */}
      <CinemaEveningSection
        presetId={eveningPreset}
        loading={eveningLoading}
        eveningFeed={eveningFeed}
        continueWatching={continueWatching}
        weeklyDigest={weeklyDigest}
        newsletterPrefs={newsletterPrefs}
        savingPrefs={savingPrefs}
        seerrKind={seerrKind}
        seerrItems={seerrItems}
        seerrRequests={seerrRequests}
        hasServers={servers.length > 0}
        onPresetChange={setEveningPreset}
        onRefreshFeed={() => void loadEveningFeed(activeServerId, eveningPreset, true)}
        onOpenItem={(item) => void openCinemaItem(item)}
        onOpenRecommendation={openRecommendation}
        onToggleIncludeWatched={(nextVal) => void handleToggleIncludeWatched(nextVal)}
        onSeerrKindChange={setSeerrKind}
        onSeerrRequest={(item) => void handleSeerrRequest(item)}
      />

      {/* Libraries & Collections */}
      {libraries.length > 0 && (
        <HorizontalShelf title="Libraries">
          {libraries.map((lib) => (
            <div key={lib.id || lib.name} className="w-48 shrink-0">
              <ArtworkCard
                title={lib.name}
                subtitle={lib.collection_type || "Library"}
                artwork={lib.image_url}
                shape="video"
                fallbackIcon={<Clapperboard className="h-6 w-6" />}
                onClick={() => {
                  setSearchQuery(lib.name);
                  void searchCinemaCatalog(lib.name, { serverId: activeServerId, useAi: false })
                    .then((r) => setSearchResults(r.items ?? []))
                    .catch(() => undefined);
                }}
              />
            </div>
          ))}
        </HorizontalShelf>
      )}

      {collections.length > 0 && (
        <HorizontalShelf title="Collections">
          {collections.map((col) => (
            <div key={col.id} className="w-44 shrink-0">
              <ArtworkCard
                title={col.title}
                subtitle={col.type || "Collection"}
                artwork={col.image_url}
                shape="square"
                fallbackIcon={<Film className="h-6 w-6" />}
                onClick={() => void openCinemaItem(col)}
              />
            </div>
          ))}
        </HorizontalShelf>
      )}

      {/* Watch Party v2 & DVR Timers */}
      <CinemaPartyDvrPanels
        watchParties={watchParties}
        activeParty={activeParty}
        joinCode={joinCode}
        dvrTimers={dvrTimers}
        onJoinCodeChange={setJoinCode}
        onCreateParty={() => void handleCreateParty()}
        onJoinParty={(code) => void handleJoinParty(code)}
        onLeaveParty={() => void handleLeaveParty()}
        onDeleteTimer={(tid) => void handleDeleteTimer(tid)}
      />
    </div>
  );
}
