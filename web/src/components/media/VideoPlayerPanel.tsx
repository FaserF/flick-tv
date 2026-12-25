import { useEffect, useMemo, useRef, useState } from "react";
import {
  Bookmark,
  Cast,
  Clock,
  FastForward,
  Maximize2,
  MessageSquare,
  PictureInPicture2,
  Play,
  Plus,
  SkipForward,
  Sparkles,
  Trash2,
  Undo2,
  Activity,
  ListVideo,
  Volume2,
  ThumbsUp,
  ThumbsDown,
} from "lucide-react";
import {
  SPONSOR_CATEGORY_META,
  evaluateSponsorSegment,
  formatDurationSec,
  getDisplayVideoThumbnail,
  getDisplayVideoTitle,
  type SponsorSegment,
  type VideoBookmark,
  type VideoComment,
  type VideoItem,
  type VideoResolveResponse,
  type VideoSettingsConfig,
} from "../../media/videoTypes";

export interface VideoPlayerPanelProps {
  video: VideoItem;
  resolved: VideoResolveResponse | null;
  loading: boolean;
  comments: VideoComment[];
  bookmarks: VideoBookmark[];
  queue: VideoItem[];
  inWatchLater: boolean;
  settings: VideoSettingsConfig;
  initialPositionSec?: number;
  onAddBookmark: (positionSec: number, label: string) => void;
  onDeleteBookmark: (bookmarkId: string) => void;
  onToggleWatchLater: (video: VideoItem) => void;
  onEnqueue: (video: VideoItem) => void;
  onPlayQueueItem: (video: VideoItem) => void;
  onRemoveQueueItem: (videoId: string) => void;
  onCast?: () => void;
  onProgress?: (positionSec: number) => void;
}

type InfoTab = "chapters" | "comments" | "bookmarks" | "queue";
const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3];

export function VideoPlayerPanel({
  video,
  resolved,
  loading,
  comments,
  bookmarks,
  queue,
  inWatchLater,
  settings,
  initialPositionSec = 0,
  onAddBookmark,
  onDeleteBookmark,
  onToggleWatchLater,
  onEnqueue,
  onPlayQueueItem,
  onRemoveQueueItem,
  onCast,
  onProgress,
}: VideoPlayerPanelProps) {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const [infoTab, setInfoTab] = useState<InfoTab>("chapters");
  const [currentSec, setCurrentSec] = useState(0);
  const [durationSec, setDurationSec] = useState(Math.max(0, (resolved?.duration_ms ?? video.duration_ms) / 1000));
  const [speed, setSpeed] = useState(settings.defaultSpeed);
  const [selectedAudioId, setSelectedAudioId] = useState<string>("");
  const [showStats, setShowStats] = useState(false);
  const [bookmarkLabel, setBookmarkLabel] = useState("");
  const [toastSeg, setToastSeg] = useState<SponsorSegment | null>(null);
  const [undoInfo, setUndoInfo] = useState<{ fromSec: number; category: string } | null>(null);
  const skippedIdsRef = useRef<Set<string>>(new Set());

  const mergedMeta = useMemo(
    () => ({
      title: resolved?.title || video.title,
      thumbnail_url: resolved?.thumbnail_url || video.thumbnail_url,
      dearrow: resolved?.dearrow ?? video.dearrow,
      ryd: resolved?.ryd ?? video.ryd,
    }),
    [resolved, video],
  );

  const displayTitle = getDisplayVideoTitle(mergedMeta, settings);
  const displayThumb = getDisplayVideoThumbnail(mergedMeta, settings);
  const segments = resolved?.sponsor_segments ?? [];
  const chapters = resolved?.chapters ?? [];
  const audioTracks = resolved?.audio_tracks ?? [];
  const videoBookmarks = useMemo(() => bookmarks.filter((b) => b.video_id === video.video_id), [bookmarks, video.video_id]);

  // Reset per-video state when switching video
  useEffect(() => {
    skippedIdsRef.current = new Set();
    setToastSeg(null);
    setUndoInfo(null);
    setSpeed(settings.defaultSpeed);
    const tracks = resolved?.audio_tracks ?? [];
    if (settings.forceOriginalAudio && tracks.length > 0) {
      const orig = tracks.find((t) => t.is_original) ?? tracks[0];
      setSelectedAudioId(orig.id);
    } else if (tracks.length > 0) {
      setSelectedAudioId(tracks[0].id);
    } else {
      setSelectedAudioId("");
    }
  }, [video.video_id, resolved?.audio_tracks, settings.defaultSpeed, settings.forceOriginalAudio]);

  // Apply playbackRate & pitch preservation
  useEffect(() => {
    const el = videoRef.current;
    if (!el) return;
    el.playbackRate = speed;
    const withPitch = el as HTMLVideoElement & { preservesPitch?: boolean };
    if ("preservesPitch" in withPitch) withPitch.preservesPitch = settings.pitchLock;
  }, [speed, settings.pitchLock]);

  // Pick playable source (HLS fallback when native support exists)
  const streamSrc = useMemo(() => {
    if (!resolved) return "";
    const testEl = typeof document !== "undefined" ? document.createElement("video") : null;
    const hlsSupported = Boolean(testEl?.canPlayType("application/vnd.apple.mpegurl") || testEl?.canPlayType("application/x-mpegURL"));
    if (resolved.hls_url && hlsSupported) return resolved.hls_url;
    if (resolved.mime_type.toLowerCase().includes("mpegurl") && !hlsSupported) {
      const mp4 = resolved.formats?.find((f) => !f.video_only && f.mime_type.includes("mp4"));
      return mp4?.url ?? resolved.stream_url;
    }
    return resolved.stream_url;
  }, [resolved]);

  const seekTo = (sec: number) => {
    const el = videoRef.current;
    if (el) el.currentTime = Math.max(0, sec);
    setCurrentSec(Math.max(0, sec));
  };

  const handleTimeUpdate = () => {
    const el = videoRef.current;
    if (!el) return;
    const t = el.currentTime;
    setCurrentSec(t);
    if (Number.isFinite(el.duration) && el.duration > 0) setDurationSec(el.duration);
    onProgress?.(t);

    const evalRes = evaluateSponsorSegment(t, segments, settings, skippedIdsRef.current);
    if (!evalRes) {
      setToastSeg(null);
      return;
    }
    if (evalRes.action === "auto_skip" && evalRes.jumpToSec !== null) {
      skippedIdsRef.current.add(evalRes.segment.uuid);
      setUndoInfo({ fromSec: t, category: SPONSOR_CATEGORY_META[evalRes.segment.category].label });
      el.currentTime = evalRes.jumpToSec;
      setToastSeg(null);
      window.setTimeout(() => setUndoInfo(null), 6000);
    } else if (evalRes.action === "toast") {
      setToastSeg(evalRes.segment);
    } else {
      setToastSeg(null);
    }
  };

  const handlePiP = async () => {
    const el = videoRef.current as (HTMLVideoElement & { requestPictureInPicture?: () => Promise<void> }) | null;
    if (el?.requestPictureInPicture) await el.requestPictureInPicture().catch(() => undefined);
  };

  const handleFullscreen = async () => {
    const el = videoRef.current;
    if (el?.requestFullscreen) await el.requestFullscreen().catch(() => undefined);
  };

  const rydTotal = (mergedMeta.ryd?.likes ?? 0) + (mergedMeta.ryd?.dislikes ?? 0);
  const likeRatio = rydTotal > 0 ? Math.round(((mergedMeta.ryd?.likes ?? 0) / rydTotal) * 100) : null;
  const activeTrack = audioTracks.find((t) => t.id === selectedAudioId);

  const glass = settings.liquidGlassEnabled
    ? "border-border-strong bg-black/45 backdrop-blur-xl"
    : "border-border bg-bg";

  return (
    <div className={`space-y-3 rounded-2xl border p-3.5 ${glass}`}>
      <div className="relative aspect-video w-full overflow-hidden rounded-xl bg-bg">
        {loading ? (
          <div className="flex h-full items-center justify-center text-xs text-text-muted">Resolving video stream...</div>
        ) : streamSrc ? (
          <video
            ref={videoRef}
            src={streamSrc}
            poster={displayThumb}
            controls
            playsInline
            onLoadedMetadata={() => {
              const el = videoRef.current;
              if (el && Number.isFinite(el.duration)) setDurationSec(el.duration);
              if (el && initialPositionSec > 1) el.currentTime = initialPositionSec;
            }}
            onTimeUpdate={handleTimeUpdate}
            className="h-full w-full bg-bg object-contain"
          />
        ) : (
          <div className="relative flex h-full items-center justify-center">
            {displayThumb && <img src={displayThumb} alt="" className="h-full w-full object-cover opacity-35" />}
            <div className="absolute rounded-xl bg-black/75 px-3 py-2 text-xs text-text">
              No direct stream resolved. Try another video or check sidecar status.
            </div>
          </div>
        )}

        {/* SponsorBlock Undo / Skip Toast overlays */}
        {undoInfo && (
          <div className="absolute bottom-14 left-3 flex items-center gap-2 rounded-xl border border-emerald-400/40 bg-black/85 px-3 py-1.5 text-xs text-text backdrop-blur-md">
            <span>Skipped {undoInfo.category}</span>
            <button
              type="button"
              onClick={() => {
                seekTo(undoInfo.fromSec);
                setUndoInfo(null);
              }}
              className="flex items-center gap-1 rounded-lg bg-emerald-500 px-2 py-0.5 font-semibold text-on-accent"
            >
              <Undo2 className="h-3 w-3" /> Undo
            </button>
          </div>
        )}
        {toastSeg && (
          <div className="absolute bottom-14 right-3 flex items-center gap-2 rounded-xl border border-amber-400/40 bg-black/85 px-3 py-1.5 text-xs text-text backdrop-blur-md">
            <span className="h-2 w-2 rounded-full" style={{ backgroundColor: SPONSOR_CATEGORY_META[toastSeg.category].color }} />
            <span>{SPONSOR_CATEGORY_META[toastSeg.category].label}</span>
            <button
              type="button"
              onClick={() => {
                skippedIdsRef.current.add(toastSeg.uuid);
                seekTo(toastSeg.end_sec);
                setToastSeg(null);
              }}
              className="flex items-center gap-1 rounded-lg bg-amber-400 px-2 py-0.5 font-semibold text-on-accent"
            >
              <SkipForward className="h-3 w-3" /> Skip
            </button>
          </div>
        )}

        {showStats && (
          <div className="pointer-events-none absolute left-3 top-3 rounded-xl border border-border-strong bg-black/80 px-3 py-2 font-mono text-[10px] text-ok backdrop-blur-md">
            <div>ID: {video.video_id} · Source: {resolved?.source ?? "piped"}</div>
            <div>MIME: {resolved?.mime_type || "unknown"} · Speed: {speed}x ({settings.pitchLock ? "pitch-lock" : "raw"})</div>
            <div>SB Segments: {segments.length} · Time: {formatDurationSec(currentSec)} / {formatDurationSec(durationSec)}</div>
          </div>
        )}
      </div>

      {/* Timeline scrub bar with SponsorBlock colored markers */}
      {durationSec > 0 && (
        <div
          role="slider"
          aria-label="Timeline with SponsorBlock markers"
          aria-valuemin={0}
          aria-valuemax={Math.round(durationSec)}
          aria-valuenow={Math.round(currentSec)}
          tabIndex={0}
          onClick={(e) => {
            const rect = e.currentTarget.getBoundingClientRect();
            const frac = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
            seekTo(frac * durationSec);
          }}
          className="relative h-2.5 cursor-pointer overflow-hidden rounded-full bg-surface-2"
        >
          <div className="h-full bg-emerald-500/80" style={{ width: `${Math.min(100, (currentSec / durationSec) * 100)}%` }} />
          {settings.sponsorBlockEnabled &&
            segments.map((seg) => {
              const action = seg.action ?? settings.sponsorActions[seg.category];
              if (action === "off") return null;
              const left = Math.max(0, (seg.start_sec / durationSec) * 100);
              const width = Math.max(0.8, ((seg.end_sec - seg.start_sec) / durationSec) * 100);
              return (
                <span
                  key={seg.uuid || `${seg.category}-${seg.start_sec}`}
                  title={`${SPONSOR_CATEGORY_META[seg.category].label} (${action})`}
                  className="pointer-events-none absolute top-0 h-full opacity-85"
                  style={{ left: `${left}%`, width: `${width}%`, backgroundColor: SPONSOR_CATEGORY_META[seg.category].color }}
                />
              );
            })}
        </div>
      )}

      {/* Title, DeArrow badge, RYD ratio bar & action toolbar */}
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="truncate text-sm font-semibold text-text">{displayTitle}</h3>
            {settings.deArrowEnabled && mergedMeta.dearrow?.title && (
              <span className="flex items-center gap-1 rounded-full bg-sky-500/15 px-2 py-0.5 text-[10px] text-accent-text">
                <Sparkles className="h-2.5 w-2.5" /> DeArrow
              </span>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2 text-[11px] text-text-muted">
            <span>{video.channel_name}</span>
            {activeTrack && (
              <span className="flex items-center gap-1 rounded-full bg-surface-2 px-2 py-0.5 text-[10px] text-text">
                <Volume2 className="h-2.5 w-2.5" /> {activeTrack.label || activeTrack.language}{activeTrack.is_original ? " · Original" : ""}
              </span>
            )}
          </div>
          {settings.rydEnabled && likeRatio !== null && (
            <div className="max-w-xs space-y-0.5 pt-0.5">
              <div className="flex items-center justify-between text-[10px] text-text-muted">
                <span className="flex items-center gap-1 text-ok"><ThumbsUp className="h-2.5 w-2.5" /> {mergedMeta.ryd?.likes.toLocaleString()}</span>
                <span className="flex items-center gap-1 text-err"><ThumbsDown className="h-2.5 w-2.5" /> {mergedMeta.ryd?.dislikes.toLocaleString()}</span>
              </div>
              <div className="h-1 w-full overflow-hidden rounded-full bg-rose-500/50">
                <div className="h-full bg-emerald-400" style={{ width: `${likeRatio}%` }} />
              </div>
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
          <label className="flex items-center gap-1 rounded-lg border border-border bg-surface-2/70 px-2 py-1">
            <FastForward className="h-3 w-3 text-emerald-400" />
            <select aria-label="Playback speed" value={String(speed)} onChange={(e) => setSpeed(Number(e.target.value))} className="rounded bg-transparent text-[11px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              {SPEEDS.map((s) => <option key={s} value={String(s)} className="bg-surface">{s}x</option>)}
            </select>
          </label>
          {audioTracks.length > 1 && (
            <select aria-label="Audio track" value={selectedAudioId} onChange={(e) => setSelectedAudioId(e.target.value)} className="rounded-lg border border-border bg-surface-2/70 px-2 py-1 text-[11px]">
              {audioTracks.map((t) => <option key={t.id} value={t.id} className="bg-surface">{t.label || t.language}{t.is_original ? " (Orig)" : ""}</option>)}
            </select>
          )}
          <button type="button" onClick={() => onToggleWatchLater(video)} className={`flex items-center gap-1 rounded-lg px-2 py-1 ${inWatchLater ? "bg-emerald-500 text-on-accent font-medium" : "bg-surface-2 hover:bg-surface-3"}`}>
            <Clock className="h-3 w-3" /> {inWatchLater ? "Saved" : "Later"}
          </button>
          <button type="button" onClick={() => onEnqueue(video)} className="flex items-center gap-1 rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
            <Plus className="h-3 w-3" /> Queue
          </button>
          <button type="button" onClick={() => onAddBookmark(currentSec, bookmarkLabel.trim() || `At ${formatDurationSec(currentSec)}`)} className="flex items-center gap-1 rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
            <Bookmark className="h-3 w-3" /> Bookmark
          </button>
          <button type="button" onClick={() => setShowStats((s) => !s)} aria-label="Stats for nerds" className={`rounded-lg p-1.5 ${showStats ? "bg-emerald-500/20 text-ok" : "bg-surface-2 hover:bg-surface-3"}`}>
            <Activity className="h-3.5 w-3.5" />
          </button>
          <button type="button" onClick={() => void handlePiP()} aria-label="Picture in picture" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><PictureInPicture2 className="h-3.5 w-3.5" /></button>
          <button type="button" onClick={() => void handleFullscreen()} aria-label="Fullscreen" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><Maximize2 className="h-3.5 w-3.5" /></button>
          {onCast && <button type="button" onClick={onCast} aria-label="Cast or handoff" className="rounded-lg bg-surface-2 p-1.5 hover:bg-surface-3"><Cast className="h-3.5 w-3.5" /></button>}
        </div>
      </div>

      {/* Sub-tabs: Chapters, Comments, Bookmarks, Up Next Queue */}
      <div className="space-y-2 border-t border-border pt-2.5">
        <div className="flex flex-wrap gap-1.5 text-[11px]">
          {([
            ["chapters", `Chapters (${chapters.length})`, ListVideo],
            ["comments", `Comments (${comments.length})`, MessageSquare],
            ["bookmarks", `Bookmarks (${videoBookmarks.length})`, Bookmark],
            ["queue", `Up Next (${queue.length})`, Play],
          ] as const).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              onClick={() => setInfoTab(id)}
              className={`flex items-center gap-1 rounded-lg px-2.5 py-1 ${infoTab === id ? "bg-emerald-500 font-medium text-on-accent" : "bg-surface-2/70 text-text-muted hover:bg-surface-2"}`}
            >
              <Icon className="h-3 w-3" /> {label}
            </button>
          ))}
        </div>

        {infoTab === "chapters" && (
          <div className="grid gap-1.5 sm:grid-cols-2">
            {chapters.length === 0 ? <p className="text-[11px] text-text-muted">No chapters reported for this video.</p> : chapters.map((ch) => (
              <button key={`${ch.start_sec}-${ch.title}`} type="button" onClick={() => seekTo(ch.start_sec)} className="flex items-center justify-between rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-left text-[11px] hover:bg-surface-2">
                <span className="truncate text-text">{ch.title}</span>
                <span className="font-mono text-ok">{formatDurationSec(ch.start_sec)}</span>
              </button>
            ))}
          </div>
        )}
        {infoTab === "comments" && (
          <div className="max-h-56 space-y-2 overflow-y-auto pr-1">
            {comments.length === 0 ? <p className="text-[11px] text-text-muted">No comments available.</p> : comments.map((c) => (
              <div key={c.id} className="space-y-0.5 rounded-lg bg-surface-2/70 p-2 text-[11px]">
                <div className="flex items-center justify-between text-text-muted">
                  <span className="font-medium text-text">{c.author}</span>
                  <span>{c.published_text}</span>
                </div>
                <p className="text-text-muted">{c.text}</p>
              </div>
            ))}
          </div>
        )}
        {infoTab === "bookmarks" && (
          <div className="space-y-2">
            <div className="flex gap-1.5">
              <input type="text" value={bookmarkLabel} onChange={(e) => setBookmarkLabel(e.target.value)} placeholder={`Label at ${formatDurationSec(currentSec)}...`} className="flex-1 rounded-lg border border-border bg-overlay/60 px-2.5 py-1 text-[11px]" />
              <button type="button" onClick={() => { onAddBookmark(currentSec, bookmarkLabel.trim() || `At ${formatDurationSec(currentSec)}`); setBookmarkLabel(""); }} className="rounded-lg bg-emerald-500 px-3 py-1 text-[11px] font-semibold text-on-accent">Add</button>
            </div>
            {videoBookmarks.map((b) => (
              <div key={b.id} className="flex items-center justify-between rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-[11px]">
                <button type="button" onClick={() => seekTo(b.position_sec)} className="flex items-center gap-2 text-left hover:text-ok">
                  <span className="font-mono text-emerald-400">{formatDurationSec(b.position_sec)}</span>
                  <span>{b.label}</span>
                </button>
                <button type="button" onClick={() => onDeleteBookmark(b.id)} aria-label={`Delete bookmark ${b.label}`} className="text-err hover:text-err"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))}
          </div>
        )}
        {infoTab === "queue" && (
          <div className="space-y-1.5">
            {queue.length === 0 ? <p className="text-[11px] text-text-muted">Queue is empty.</p> : queue.map((item) => (
              <div key={item.video_id} className="flex items-center justify-between gap-2 rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-[11px]">
                <button type="button" onClick={() => onPlayQueueItem(item)} className="truncate text-left hover:text-ok">{getDisplayVideoTitle(item, settings)} · {item.channel_name}</button>
                <button type="button" onClick={() => onRemoveQueueItem(item.video_id)} aria-label={`Remove ${item.title}`} className="text-err hover:text-err"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
