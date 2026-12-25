import { useCallback, useEffect, useMemo, useState } from "react";
import {
  Bookmark,
  Clock,
  Flame,
  History,
  KeyRound,
  ListVideo,
  Play,
  Plus,
  RefreshCw,
  Search,
  Settings,
  Sparkles,
  Trash2,
  Users,
} from "lucide-react";
import {
  deleteVideoAuthSync,
  fetchVideoAuthStatus,
  fetchVideoComments,
  fetchVideoConfig,
  fetchVideoFeed,
  fetchVideoHealth,
  fetchVideoLibrary,
  fetchVideoSettings,
  resolveVideo,
  saveVideoAuthSync,
  saveVideoLibrary,
  saveVideoSettings,
  searchVideos,
} from "../../media/videoApi";
import {
  DEFAULT_VIDEO_SETTINGS,
  EMPTY_VIDEO_LIBRARY,
  filterVideoItems,
  formatDurationSec,
  getDisplayVideoThumbnail,
  getDisplayVideoTitle,
  type VideoAuthStatus,
  type VideoComment,
  type VideoItem,
  type VideoLibraryState,
  type VideoResolveResponse,
  type VideoRuntimeConfigInfo,
  type VideoSettingsConfig,
} from "../../media/videoTypes";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { VideoPlayerPanel } from "./VideoPlayerPanel";
import { VideoSettingsModal } from "./VideoSettingsModal";

type VideoSubTab = "for_you" | "subscriptions" | "search" | "watch_later" | "history" | "bookmarks" | "queue";

export interface VideoHubViewProps {
  initialItems?: VideoItem[];
  initialSettings?: VideoSettingsConfig;
}

export function VideoHubView({ initialItems, initialSettings }: VideoHubViewProps = {}) {
  const mp = useOptionalMediaPlayer();
  const [subTab, setSubTab] = useState<VideoSubTab>("for_you");
  const [settings, setSettings] = useState<VideoSettingsConfig>(initialSettings ?? DEFAULT_VIDEO_SETTINGS);
  const [library, setLibrary] = useState<VideoLibraryState>(EMPTY_VIDEO_LIBRARY);
  const [feedItems, setFeedItems] = useState<VideoItem[]>(initialItems ?? []);
  const [searchQuery, setSearchQuery] = useState("");
  const [searchResults, setSearchResults] = useState<VideoItem[]>([]);
  const [loadingList, setLoadingList] = useState(false);

  const [activeVideo, setActiveVideo] = useState<VideoItem | null>(null);
  const [activeStartSec, setActiveStartSec] = useState(0);
  const [resolved, setResolved] = useState<VideoResolveResponse | null>(null);
  const [resolving, setResolving] = useState(false);
  const [comments, setComments] = useState<VideoComment[]>([]);

  const [settingsOpen, setSettingsOpen] = useState(false);
  const [runtimeConfig, setRuntimeConfig] = useState<VideoRuntimeConfigInfo | null>(null);
  const [sidecarOk, setSidecarOk] = useState<boolean | null>(null);
  const [authStatus, setAuthStatus] = useState<VideoAuthStatus | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const loadFeed = useCallback(async (tab: "for_you" | "subscriptions") => {
    setLoadingList(true);
    try {
      const res = await fetchVideoFeed(tab === "subscriptions" ? "subscriptions" : "for_you", "DE", 24);
      setFeedItems(res.items ?? []);
    } catch {
      if (!initialItems) setFeedItems([]);
    } finally {
      setLoadingList(false);
    }
  }, [initialItems]);

  useEffect(() => {
    let active = true;
    void fetchVideoSettings().then((s) => { if (active && !initialSettings) setSettings(s); });
    void fetchVideoLibrary().then((l) => { if (active) setLibrary(l); });
    void fetchVideoAuthStatus().then((a) => { if (active) setAuthStatus(a); }).catch(() => undefined);
    void fetchVideoHealth().then((h) => { if (active) setSidecarOk(Boolean(h.sidecar_ok ?? h.ok)); }).catch(() => { if (active) setSidecarOk(false); });
    void fetchVideoConfig(false).then((c) => { if (active) setRuntimeConfig(c); }).catch(() => undefined);
    return () => { active = false; };
  }, [initialSettings]);

  useEffect(() => {
    if (subTab === "for_you" || subTab === "subscriptions") {
      if (initialItems && subTab === "for_you") return;
      if (settings.disableAutoFeedRefresh && feedItems.length > 0 && subTab === "for_you") return;
      void loadFeed(subTab);
    }
  }, [subTab, loadFeed, initialItems, settings.disableAutoFeedRefresh]);

  const persistLibrary = (next: VideoLibraryState) => {
    setLibrary(next);
    void saveVideoLibrary(next);
  };

  const openVideo = async (item: VideoItem, startSec = 0) => {
    setActiveVideo(item);
    setActiveStartSec(startSec);
    setResolved(null);
    setComments([]);
    setResolving(true);

    if (!settings.incognitoMode) {
      const nextHist = [
        { ...item, position_sec: startSec, watched_at: new Date().toISOString() },
        ...library.history.filter((h) => h.video_id !== item.video_id),
      ].slice(0, 100);
      persistLibrary({ ...library, history: nextHist });
    }

    try {
      const [res, cmt] = await Promise.allSettled([
        resolveVideo(item.video_id, {
          quality: settings.force4k ? "2160p" : settings.qualityCap,
          codec: settings.codecPreference,
          originalAudio: settings.forceOriginalAudio,
        }),
        fetchVideoComments(item.video_id, 30),
      ]);
      if (res.status === "fulfilled") setResolved(res.value);
      if (cmt.status === "fulfilled") setComments(cmt.value.comments ?? []);
    } finally {
      setResolving(false);
    }
  };

  const handleSearch = async () => {
    const q = searchQuery.trim();
    if (!q) return;
    setLoadingList(true);
    try {
      const res = await searchVideos(q, 24);
      setSearchResults(res.items ?? []);
    } catch {
      setSearchResults([]);
    } finally {
      setLoadingList(false);
    }
  };

  const toggleWatchLater = (item: VideoItem) => {
    const exists = library.watch_later.some((v) => v.video_id === item.video_id);
    const watch_later = exists
      ? library.watch_later.filter((v) => v.video_id !== item.video_id)
      : [item, ...library.watch_later];
    persistLibrary({ ...library, watch_later });
  };

  const enqueueVideo = (item: VideoItem) => {
    if (library.queue.some((v) => v.video_id === item.video_id)) return;
    persistLibrary({ ...library, queue: [...library.queue, item] });
  };

  const removeQueueItem = (videoId: string) => {
    persistLibrary({ ...library, queue: library.queue.filter((v) => v.video_id !== videoId) });
  };

  const addBookmark = (positionSec: number, label: string) => {
    if (!activeVideo) return;
    const entry = {
      id: `${activeVideo.video_id}-${Math.floor(positionSec)}-${Date.now()}`,
      video_id: activeVideo.video_id,
      video_title: getDisplayVideoTitle(activeVideo, settings),
      thumbnail_url: getDisplayVideoThumbnail(activeVideo, settings),
      position_sec: Math.floor(positionSec),
      label,
      created_at: new Date().toISOString(),
    };
    persistLibrary({ ...library, bookmarks: [entry, ...library.bookmarks] });
  };

  const deleteBookmark = (bookmarkId: string) => {
    persistLibrary({ ...library, bookmarks: library.bookmarks.filter((b) => b.id !== bookmarkId) });
  };

  const handleSaveSettings = async (next: VideoSettingsConfig) => {
    setSettings(next);
    const saved = await saveVideoSettings(next);
    setSettings(saved);
    setSettingsOpen(false);
    setNotice("Video settings saved.");
    window.setTimeout(() => setNotice(null), 3000);
  };

  const handleRefreshRules = async () => {
    try {
      const cfg = await fetchVideoConfig(true);
      setRuntimeConfig(cfg);
      setSidecarOk(cfg.sidecar_ok ?? sidecarOk);
      setNotice("Runtime rules refreshed.");
    } catch {
      setNotice("Could not refresh runtime rules.");
    }
    window.setTimeout(() => setNotice(null), 3000);
  };

  const handleSyncAuth = async (payload: { token_json?: string; device_code?: string; sync_across_devices: boolean }) => {
    try {
      const res = await saveVideoAuthSync(payload);
      setAuthStatus(res);
      setNotice(res.authenticated ? "YouTube account synced across devices." : "Sync request submitted.");
    } catch {
      setNotice("YouTube sync endpoint unavailable.");
    }
    window.setTimeout(() => setNotice(null), 3500);
  };

  const handleSignOutAuth = async () => {
    try {
      await deleteVideoAuthSync();
      setAuthStatus({ authenticated: false, provider: "youtube_oauth", synced_across_devices: false });
      setNotice("Signed out across all synced devices.");
    } catch {
      setNotice("Could not sign out synced account.");
    }
    window.setTimeout(() => setNotice(null), 3500);
  };

  const rawList =
    subTab === "search"
      ? searchResults
      : subTab === "watch_later"
        ? library.watch_later
        : subTab === "history"
          ? library.history
          : subTab === "queue"
            ? library.queue
            : feedItems;

  const visibleItems = useMemo(() => filterVideoItems(rawList, settings), [rawList, settings]);
  const hiddenCount = rawList.length - visibleItems.length;

  const renderCard = (item: VideoItem) => {
    const title = getDisplayVideoTitle(item, settings);
    const thumb = getDisplayVideoThumbnail(item, settings);
    const saved = library.watch_later.some((v) => v.video_id === item.video_id);
    return (
      <article key={item.video_id} className="group flex flex-col overflow-hidden rounded-xl border border-border bg-surface transition hover:border-emerald-500/40 hover:bg-surface-2">
        <button type="button" onClick={() => void openVideo(item)} className="relative aspect-video w-full overflow-hidden bg-surface-2 text-left">
          {thumb && <img src={thumb} alt="" className="h-full w-full object-cover transition duration-300 group-hover:scale-105" />}
          <span className="absolute bottom-1.5 right-1.5 rounded bg-black/80 px-1.5 py-0.5 font-mono text-[10px] text-white">
            {item.is_live ? "LIVE" : item.is_short ? "SHORT" : formatDurationSec(item.duration_ms / 1000)}
          </span>
          {settings.deArrowEnabled && item.dearrow?.title && (
            <span className="absolute left-1.5 top-1.5 flex items-center gap-0.5 rounded bg-sky-500/85 px-1.5 py-0.5 text-[9px] font-semibold text-white">
              <Sparkles className="h-2.5 w-2.5" /> DeArrow
            </span>
          )}
        </button>
        <div className="flex flex-1 flex-col justify-between gap-2 p-2.5 text-xs">
          <div className="space-y-0.5">
            <button type="button" onClick={() => void openVideo(item)} className="line-clamp-2 text-left font-semibold text-text hover:text-ok">
              {title}
            </button>
            <div className="truncate text-[11px] text-text-muted">{item.channel_name}</div>
          </div>
          <div className="flex items-center gap-1.5 text-[10px]">
            <button type="button" onClick={() => void openVideo(item)} className="flex items-center gap-1 rounded-lg bg-emerald-500 px-2 py-1 font-semibold text-on-accent">
              <Play className="h-3 w-3" /> Play
            </button>
            <button type="button" onClick={() => toggleWatchLater(item)} className={`rounded-lg px-2 py-1 ${saved ? "bg-emerald-500/20 text-ok" : "bg-surface-2 text-text hover:bg-surface-3"}`}>
              <Clock className="h-3 w-3" />
            </button>
            <button type="button" onClick={() => enqueueVideo(item)} aria-label={`Queue ${title}`} className="rounded-lg bg-surface-2 px-2 py-1 text-text hover:bg-surface-3">
              <Plus className="h-3 w-3" />
            </button>
          </div>
        </div>
      </article>
    );
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5 text-xs">
          {([
            ["for_you", "For You", Flame],
            ["subscriptions", "Subscriptions", Users],
            ["search", "Search", Search],
            ["watch_later", "Watch Later", Clock],
            ["history", "History", History],
            ["bookmarks", "Bookmarks", Bookmark],
            ["queue", "Queue", ListVideo],
          ] as const).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              onClick={() => setSubTab(id)}
              className={`flex items-center gap-1 rounded-xl px-2.5 py-1.5 font-medium transition ${
                subTab === id ? "bg-emerald-500 text-on-accent" : "bg-surface-2 text-text-muted hover:bg-surface-3 hover:text-text"
              }`}
            >
              <Icon className="h-3.5 w-3.5" /> {label}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          <span className={`flex items-center gap-1 rounded-full border px-2.5 py-1 ${authStatus?.authenticated ? "border-emerald-500/30 bg-emerald-500/10 text-ok" : "border-border bg-surface-2 text-text-muted"}`}>
            <KeyRound className="h-3 w-3" />
            {authStatus?.authenticated ? authStatus.account_name || "YouTube Synced" : "Guest"}
          </span>
          {(subTab === "for_you" || subTab === "subscriptions") && (
            <button type="button" onClick={() => void loadFeed(subTab)} aria-label="Refresh video feed" className="rounded-xl border border-border bg-surface-2 p-1.5 text-text hover:bg-surface-3">
              <RefreshCw className={`h-3.5 w-3.5 ${loadingList ? "faserf-nonlinear-spin" : ""}`} />
            </button>
          )}
          <button type="button" onClick={() => setSettingsOpen(true)} className="flex items-center gap-1 rounded-xl border border-border bg-surface-2 px-2.5 py-1.5 text-text hover:bg-surface-3">
            <Settings className="h-3.5 w-3.5" /> Settings
          </button>
        </div>
      </div>

      {notice && <div role="status" className="rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3 py-1.5 text-xs text-ok">{notice}</div>}

      {activeVideo && (
        <VideoPlayerPanel
          video={activeVideo}
          resolved={resolved}
          loading={resolving}
          comments={comments}
          bookmarks={library.bookmarks}
          queue={library.queue}
          inWatchLater={library.watch_later.some((v) => v.video_id === activeVideo.video_id)}
          settings={settings}
          initialPositionSec={activeStartSec}
          onAddBookmark={addBookmark}
          onDeleteBookmark={deleteBookmark}
          onToggleWatchLater={toggleWatchLater}
          onEnqueue={enqueueVideo}
          onPlayQueueItem={(item) => void openVideo(item)}
          onRemoveQueueItem={removeQueueItem}
          onCast={mp ? () => mp.setCastModalOpen(true) : undefined}
        />
      )}

      {subTab === "search" && (
        <form onSubmit={(e) => { e.preventDefault(); void handleSearch(); }} className="flex gap-2">
          <input
            type="search"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search videos, channels, lectures..."
            className="flex-1 rounded-xl border border-border bg-surface-2 px-3 py-2 text-xs text-text placeholder-[var(--faserf-text-subtle)] focus:border-emerald-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          />
          <button type="submit" className="rounded-xl bg-emerald-500 px-4 py-2 text-xs font-semibold text-on-accent">Search</button>
        </form>
      )}

      {hiddenCount > 0 && (
        <div className="text-[11px] text-text-muted">Filtered out {hiddenCount} item{hiddenCount === 1 ? "" : "s"} (Content Filter Engine).</div>
      )}

      {subTab === "bookmarks" ? (
        <div className="space-y-2">
          {library.bookmarks.length === 0 ? (
            <p className="py-6 text-center text-xs text-text-muted">No bookmarks yet. Pause any video and tap Bookmark.</p>
          ) : (
            library.bookmarks.map((b) => (
              <div key={b.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-surface-2 px-3 py-2 text-xs">
                <button
                  type="button"
                  onClick={() => void openVideo({
                    id: b.video_id,
                    video_id: b.video_id,
                    title: b.video_title || b.video_id,
                    channel_name: "",
                    thumbnail_url: b.thumbnail_url || "",
                    duration_ms: 0,
                  }, b.position_sec)}
                  className="flex items-center gap-2 text-left hover:text-ok"
                >
                  <span className="font-mono text-emerald-400">{formatDurationSec(b.position_sec)}</span>
                  <span className="font-medium text-text">{b.label}</span>
                  {b.video_title && <span className="text-text-muted">· {b.video_title}</span>}
                </button>
                <button type="button" onClick={() => deleteBookmark(b.id)} aria-label={`Delete bookmark ${b.label}`} className="text-err hover:text-err"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))
          )}
        </div>
      ) : loadingList ? (
        <div className="py-8 text-center text-xs text-text-muted">Loading videos...</div>
      ) : visibleItems.length === 0 ? (
        <div className="py-8 text-center text-xs text-text-muted">No videos to display.</div>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">{visibleItems.map(renderCard)}</div>
      )}

      <VideoSettingsModal
        open={settingsOpen}
        settings={settings}
        runtimeConfig={runtimeConfig}
        sidecarOk={sidecarOk}
        authStatus={authStatus}
        onClose={() => setSettingsOpen(false)}
        onChange={setSettings}
        onSave={handleSaveSettings}
        onRefreshRules={handleRefreshRules}
        onSyncAuth={handleSyncAuth}
        onSignOutAuth={handleSignOutAuth}
      />
    </div>
  );
}
