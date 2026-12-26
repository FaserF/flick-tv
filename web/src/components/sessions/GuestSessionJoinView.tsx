// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Disc3, FastForward, Headphones, Loader2, Lock, Pause, Play,
  Radio, SkipBack, SkipForward, Users, Volume2, VolumeX,
} from "lucide-react";
import {
  fetchLiveGuestSession,
  fetchSessionJoinPreview,
  guestAddToQueue,
  guestPlaybackAction,
  guestReact,
  guestRemoveFromQueue,
  guestReorderQueue,
  guestVoteToSkip,
  joinSharedSession,
  searchGuestSessionCatalog,
} from "../../lib/sharedSessionApi";
import {
  getAppKindBadge,
  type GuestCatalogSearchItem,
  type SessionJoinPreview,
  type SharedSessionState,
} from "../../lib/sharedSessionTypes";
import { applyTheme, readStoredTheme } from "../../lib/theme";
import { GuestSessionQueueAndSearch } from "./GuestSessionQueueAndSearch";

const REACTIONS = ["🔥", "❤️", "🎉", "👏", "😂"] as const;

function formatMs(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  return `${Math.floor(totalSec / 60)}:${String(totalSec % 60).padStart(2, "0")}`;
}

export function GuestSessionJoinView({ shareToken }: { shareToken: string }) {
  const storageKey = `shl.guestSession.${shareToken}`;
  const [guestToken, setGuestToken] = useState<string>(() => {
    try { return sessionStorage.getItem(storageKey) ?? ""; } catch { return ""; }
  });
  const skipNextFetchRef = useRef(false);
  const [preview, setPreview] = useState<SessionJoinPreview | null>(null);
  const [state, setState] = useState<SharedSessionState | null>(null);
  const [loading, setLoading] = useState(true);
  const [joining, setJoining] = useState(false);
  const [pendingApproval, setPendingApproval] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [displayName, setDisplayName] = useState("");
  const [password, setPassword] = useState("");
  const [searchQuery, setSearchQuery] = useState("");
  const [searchResults, setSearchResults] = useState<GuestCatalogSearchItem[]>([]);
  const [searching, setSearching] = useState(false);
  const [manualInput, setManualInput] = useState("");
  const [lastReaction, setLastReaction] = useState<string | null>(null);

  useEffect(() => { applyTheme(readStoredTheme()); }, []);

  const loadPreviewOrSession = useCallback(async () => {
    if (skipNextFetchRef.current) {
      skipNextFetchRef.current = false;
      return;
    }
    setLoading(true);
    setError(null);
    try {
      if (guestToken) {
        const live = await fetchLiveGuestSession(shareToken, guestToken);
        setState(live);
        setPendingApproval(live.me?.status === "pending");
      } else {
        setPreview(await fetchSessionJoinPreview(shareToken));
      }
    } catch (err) {
      const status = (err as { status?: number })?.status;
      if (guestToken && (status === 401 || status === 403)) {
        try { sessionStorage.removeItem(storageKey); } catch { /* ignore */ }
        setGuestToken("");
        try {
          setPreview(await fetchSessionJoinPreview(shareToken));
        } catch (previewErr) {
          setError(previewErr instanceof Error ? previewErr.message : "Session unavailable");
        }
      } else {
        setError(err instanceof Error ? err.message : "Session unavailable");
      }
    } finally {
      setLoading(false);
    }
  }, [guestToken, shareToken, storageKey]);

  useEffect(() => { void loadPreviewOrSession(); }, [loadPreviewOrSession]);

  useEffect(() => {
    if (!guestToken || state?.ended || state?.expired) return;
    const id = window.setInterval(() => {
      void fetchLiveGuestSession(shareToken, guestToken)
        .then((next) => {
          setState(next);
          setPendingApproval(next.me?.status === "pending");
        })
        .catch(() => undefined);
    }, 5000);
    return () => window.clearInterval(id);
  }, [guestToken, shareToken, state?.ended, state?.expired]);

  const handleJoin = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!displayName.trim()) { setError("Please enter your display name."); return; }
    setJoining(true);
    setError(null);
    try {
      const res = await joinSharedSession(shareToken, {
        displayName: displayName.trim(),
        ...(password ? { password } : {}),
      });
      if (!res.ok || res.status === "denied") {
        setError(res.error || res.message || "Unable to join session.");
        return;
      }
      if (res.guestToken) {
        if (res.state) skipNextFetchRef.current = true;
        setGuestToken(res.guestToken);
        try { sessionStorage.setItem(storageKey, res.guestToken); } catch { /* ignore */ }
      }
      setPendingApproval(res.status === "pending");
      if (res.state) setState(res.state);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Unable to join session.");
    } finally {
      setJoining(false);
    }
  };

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    const q = searchQuery.trim();
    if (!q || !guestToken) return;
    setSearching(true);
    setError(null);
    try {
      setSearchResults(await searchGuestSessionCatalog(shareToken, q, guestToken));
    } catch (err) {
      setError(err instanceof Error ? err.message : "Search failed");
    } finally {
      setSearching(false);
    }
  };

  const handleAddItem = async (item: Partial<GuestCatalogSearchItem> & { title: string }) => {
    if (!guestToken) return;
    setError(null);
    try {
      setState(await guestAddToQueue(shareToken, item, guestToken));
      setManualInput("");
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not add track");
    }
  };

  const handleManualAdd = async (e: React.FormEvent) => {
    e.preventDefault();
    const raw = manualInput.trim();
    if (!raw) return;
    await handleAddItem(/^https?:\/\//i.test(raw) ? { title: raw, streamUrl: raw } : { title: raw });
  };

  const runAction = async (fn: () => Promise<SharedSessionState>) => {
    setError(null);
    try {
      setState(await fn());
    } catch (err) {
      setError(err instanceof Error ? err.message : "Action not permitted");
    }
  };

  const headerTitle = state?.title ?? preview?.title ?? "Shared Session";
  const headerKind = state?.appKind ?? preview?.appKind ?? "music_hub";
  const headerMode = state?.playbackMode ?? preview?.playbackMode ?? "host_speaker";
  const headerCount = state?.participantCount ?? preview?.participantCount ?? 0;
  const isExpired = Boolean(state?.expired || state?.ended || preview?.expired || preview?.ended || (preview && !preview.active));
  const perms = state?.permissions;
  const np = state?.nowPlaying;

  return (
    <div className="min-h-dvh bg-bg text-text">
      {/* Strictly scoped guest header: NO Settings, Devices, Admin, Integrations, or Account links */}
      <header className="sticky top-0 z-20 border-b border-border bg-bg/85 backdrop-blur-xl">
        <div className="mx-auto flex max-w-4xl flex-wrap items-center justify-between gap-2 px-4 py-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <span className="grid h-9 w-9 shrink-0 place-items-center rounded-2xl bg-[var(--faserf-accent-soft)] text-accent-text">
              <Disc3 className="h-5 w-5" aria-hidden="true" />
            </span>
            <div className="min-w-0">
              <h1 className="truncate text-sm font-semibold text-text">{headerTitle}</h1>
              <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-text-muted">
                <span className="inline-flex items-center gap-1 rounded-full border border-border bg-surface px-2 py-0.5 font-medium text-text">
                  <Radio className="h-2.5 w-2.5 text-accent-text" aria-hidden="true" />
                  {getAppKindBadge(headerKind)}
                </span>
                <span className="rounded-full bg-[var(--faserf-accent-soft)] px-2 py-0.5 font-medium text-text">
                  {headerMode === "synced" ? "Synced" : "Host Speaker"}
                </span>
              </div>
            </div>
          </div>
          <span aria-label="Participant count" className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface px-3 py-1 text-xs font-medium tabular-nums text-text">
            <Users className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            {headerCount}
          </span>
        </div>
      </header>

      <main className="mx-auto max-w-4xl space-y-5 px-4 py-6">
        {error && (
          <div role="alert" className="rounded-2xl border border-err/30 bg-err-soft px-4 py-3 text-xs text-err">
            {error}
          </div>
        )}

        {loading ? (
          <div className="flex min-h-[45vh] flex-col items-center justify-center gap-3 text-sm text-text-muted">
            <Loader2 className="h-6 w-6 faserf-nonlinear-spin text-accent-text" aria-hidden="true" />
            <span>Connecting to session...</span>
          </div>
        ) : isExpired ? (
          <section className="mx-auto max-w-md rounded-3xl border border-border bg-surface p-8 text-center">
            <div className="mx-auto mb-3 grid h-12 w-12 place-items-center rounded-2xl bg-surface-2 text-text-muted">
              <Headphones className="h-6 w-6" aria-hidden="true" />
            </div>
            <h2 className="text-lg font-semibold text-text">Session Ended or Expired</h2>
            <p className="mt-2 text-sm text-text-muted">
              This share link is no longer active. Ask the host for a new session link to join back in.
            </p>
          </section>
        ) : pendingApproval ? (
          <section className="mx-auto max-w-md rounded-3xl border border-border bg-surface p-8 text-center">
            <Loader2 className="mx-auto mb-3 h-8 w-8 faserf-nonlinear-spin text-accent-text" aria-hidden="true" />
            <h2 className="text-lg font-semibold text-text">Waiting for host to approve...</h2>
            <p className="mt-2 text-sm text-text-muted">
              You knocked to join <span className="font-medium text-text">{headerTitle}</span>. This screen will unlock automatically once approved.
            </p>
          </section>
        ) : !state ? (
          <section className="mx-auto max-w-md rounded-3xl border border-border bg-surface p-6 shadow-xl">
            <div className="mb-4 space-y-1">
              <h2 className="text-lg font-semibold text-text">Join {preview?.title ?? "Session"}</h2>
              <p className="text-xs text-text-muted">
                {preview?.hostName ? `Hosted by ${preview.hostName} · ` : ""}
                No account required — you only have access to this live session.
              </p>
            </div>
            <form onSubmit={(e) => void handleJoin(e)} className="space-y-3">
              <label className="block space-y-1 text-xs">
                <span className="font-medium text-text-muted">Display Name</span>
                <input required value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="Alex" className="w-full rounded-xl border border-border bg-bg px-3 py-2.5 text-sm text-text" />
              </label>
              {preview?.passwordRequired && (
                <label className="block space-y-1 text-xs">
                  <span className="flex items-center gap-1 font-medium text-text-muted"><Lock className="h-3 w-3" aria-hidden="true" /> Session Password / PIN</span>
                  <input required type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Enter PIN or password" className="w-full rounded-xl border border-border bg-bg px-3 py-2.5 text-sm text-text" />
                </label>
              )}
              <button type="submit" disabled={joining} className="w-full rounded-xl bg-[var(--faserf-accent)] py-2.5 text-sm font-semibold text-on-accent hover:opacity-90 disabled:opacity-50">
                {joining ? "Joining..." : "Join Session"}
              </button>
            </form>
          </section>
        ) : (
          <>
            <section className="overflow-hidden rounded-3xl border border-border bg-gradient-to-br from-surface via-surface to-bg p-5 shadow-xl">
              <div className="flex flex-col gap-5 sm:flex-row sm:items-center">
                <div className="grid h-28 w-28 shrink-0 place-items-center overflow-hidden rounded-2xl border border-border bg-surface-2">
                  {/* @allow-linear-spin: vinyl disc rotates at constant speed while playing */}
                  {np?.artworkUrl ? (
                    <img src={np.artworkUrl} alt={np.title} className="h-full w-full object-cover" />
                  ) : (
                    <Disc3 className={`h-12 w-12 text-accent-text ${np?.isPlaying ? "animate-spin" : ""}`} style={{ animationDuration: "8s" }} aria-hidden="true" />
                  )}
                </div>
                <div className="min-w-0 flex-1 space-y-3">
                  <div>
                    <div className="text-[11px] font-medium uppercase tracking-wider text-accent-text">Now Playing</div>
                    <h2 className="truncate text-xl font-bold text-text">{np?.title ?? "Nothing playing yet"}</h2>
                    <p className="truncate text-sm text-text-muted">{np?.artist ?? "Add a track below to get the session started"}</p>
                  </div>
                  <div className="space-y-1">
                    <input
                      aria-label="Playback progress"
                      type="range"
                      min={0}
                      max={Math.max(1, np?.durationMs ?? 1)}
                      value={Math.min(np?.positionMs ?? 0, Math.max(1, np?.durationMs ?? 1))}
                      disabled={!perms?.playbackSeek || !np}
                      onChange={(e) => void runAction(() => guestPlaybackAction(shareToken, "seek", guestToken, { positionMs: Number(e.target.value) }))}
                      className="h-1.5 w-full cursor-pointer accent-[var(--faserf-accent)] disabled:cursor-not-allowed disabled:opacity-60"
                    />
                    <div className="flex justify-between font-mono text-[11px] tabular-nums text-text-subtle">
                      <span>{formatMs(np?.positionMs ?? 0)}</span>
                      <span>{formatMs(np?.durationMs ?? 0)}</span>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <button type="button" aria-label="Previous" disabled={!perms?.playbackSkip} onClick={() => void runAction(() => guestPlaybackAction(shareToken, "previous", guestToken))} className="grid h-10 w-10 place-items-center rounded-full border border-border bg-bg text-text disabled:cursor-not-allowed disabled:opacity-40">
                      <SkipBack className="h-4 w-4" aria-hidden="true" />
                    </button>
                    <button type="button" aria-label={np?.isPlaying ? "Pause" : "Play"} disabled={!perms?.playbackPlayPause} onClick={() => void runAction(() => guestPlaybackAction(shareToken, np?.isPlaying ? "pause" : "play", guestToken))} className="grid h-11 w-11 place-items-center rounded-full bg-[var(--faserf-accent)] text-on-accent disabled:cursor-not-allowed disabled:opacity-40">
                      {np?.isPlaying ? <Pause className="h-5 w-5" aria-hidden="true" /> : <Play className="h-5 w-5" aria-hidden="true" />}
                    </button>
                    <button type="button" aria-label="Next" disabled={!perms?.playbackSkip} onClick={() => void runAction(() => guestPlaybackAction(shareToken, "next", guestToken))} className="grid h-10 w-10 place-items-center rounded-full border border-border bg-bg text-text disabled:cursor-not-allowed disabled:opacity-40">
                      <SkipForward className="h-4 w-4" aria-hidden="true" />
                    </button>
                    <button type="button" onClick={() => void runAction(() => guestVoteToSkip(shareToken, guestToken))} className="inline-flex items-center gap-1.5 rounded-full border border-border bg-bg px-3 py-2 text-xs font-medium text-text hover:bg-surface-2">
                      <FastForward className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                      <span>Vote to Skip</span>
                      <span className="rounded-full bg-[var(--faserf-accent-soft)] px-1.5 py-0.5 font-mono text-[10px] tabular-nums">
                        {state.voteToSkipCount} / {state.voteToSkipNeeded}
                      </span>
                    </button>
                    {perms?.volumeControl && (
                      <div className="ml-auto flex items-center gap-2 rounded-full border border-border bg-bg px-3 py-1.5">
                        <button type="button" aria-label={np?.muted ? "Unmute" : "Mute"} onClick={() => void runAction(() => guestPlaybackAction(shareToken, "mute", guestToken, { muted: !np?.muted }))} className="text-text-muted hover:text-text">
                          {np?.muted || (np?.volume ?? 0) === 0 ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
                        </button>
                        <input aria-label="Volume" type="range" min={0} max={1} step={0.02} value={np?.muted ? 0 : (np?.volume ?? 0.7)} onChange={(e) => void runAction(() => guestPlaybackAction(shareToken, "volume", guestToken, { volume: Number(e.target.value) }))} className="h-1 w-20 accent-[var(--faserf-accent)]" />
                      </div>
                    )}
                  </div>
                </div>
              </div>
              <div className="mt-4 flex flex-wrap items-center gap-2 border-t border-border pt-3">
                <span className="text-[11px] font-medium text-text-muted">React:</span>
                {REACTIONS.map((emoji) => (
                  <button key={emoji} type="button" aria-label={`React ${emoji}`} onClick={() => { setLastReaction(emoji); void runAction(() => guestReact(shareToken, emoji, guestToken)); }} className={`rounded-full border px-2.5 py-1 text-sm transition hover:scale-105 ${lastReaction === emoji ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent-soft)]" : "border-border bg-bg"}`}>
                    {emoji}
                  </button>
                ))}
              </div>
            </section>

            <GuestSessionQueueAndSearch
              state={state}
              searchQuery={searchQuery}
              searchResults={searchResults}
              searching={searching}
              manualInput={manualInput}
              onSearchQueryChange={setSearchQuery}
              onSearchSubmit={(e) => void handleSearch(e)}
              onManualInputChange={setManualInput}
              onManualAddSubmit={(e) => void handleManualAdd(e)}
              onAddItem={(item) => void handleAddItem(item)}
              onReorder={(itemId, direction) => void runAction(() => guestReorderQueue(shareToken, itemId, direction, guestToken))}
              onRemove={(itemId) => void runAction(() => guestRemoveFromQueue(shareToken, itemId, guestToken))}
            />
          </>
        )}
      </main>
    </div>
  );
}
