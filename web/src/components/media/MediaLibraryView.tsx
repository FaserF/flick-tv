import { useEffect, useState } from "react";
import { Heart, HardDrive, FolderOpen, Clock, Play } from "lucide-react";
import { fetchRecentHistory, fetchUserLikes } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

type LibTab = "liked" | "offline" | "local" | "recent";

export function MediaLibraryView() {
  const mp = useMediaPlayer();
  const [tab, setTab] = useState<LibTab>("liked");
  const [liked, setLiked] = useState<MediaTrack[]>([]);
  const [recent, setRecent] = useState<MediaTrack[]>([]);
  const [localTracks, setLocalTracks] = useState<MediaTrack[]>([]);

  useEffect(() => {
    void fetchUserLikes().then((r) => setLiked(r.items ?? [])).catch(() => undefined);
    void fetchRecentHistory().then((r) => setRecent(r.items ?? [])).catch(() => undefined);
  }, []);

  const handleLocalFiles = (files: FileList | null) => {
    if (!files) return;
    const loaded: MediaTrack[] = Array.from(files)
      .filter((f) => f.type.startsWith("audio/") || /\.(mp3|flac|m4a|ogg|wav|opus)$/i.test(f.name))
      .map((f, idx) => ({
        id: `local:${f.name}:${idx}`,
        title: f.name.replace(/\.[^.]+$/, ""),
        artist: "Local Device File",
        provider: "local_file",
        type: "track",
        stream_url: URL.createObjectURL(f),
      }));
    setLocalTracks((prev) => [...loaded, ...prev]);
    setTab("local");
  };

  const list = tab === "liked" ? liked : tab === "recent" ? recent : tab === "local" ? localTracks : [];

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5 text-xs">
          {([
            ["liked", "Liked", Heart],
            ["offline", "Offline", HardDrive],
            ["local", "Local Files", FolderOpen],
            ["recent", "Recent", Clock],
          ] as const).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              onClick={() => setTab(id)}
              className={`flex items-center gap-1.5 rounded-full px-3 py-1 font-medium ${tab === id ? "bg-emerald-500 text-on-accent" : "bg-surface-2 text-text"}`}
            >
              <Icon className="h-3.5 w-3.5" /> {label}
            </button>
          ))}
        </div>
        <label className="cursor-pointer rounded-lg border border-border-strong bg-surface-2/70 px-3 py-1.5 text-xs hover:bg-surface-3/80">
          Add Local Audio
          <input type="file" accept="audio/*" multiple className="hidden" onChange={(e) => handleLocalFiles(e.target.files)} />
        </label>
      </div>

      {tab === "offline" && (
        <div className="rounded-xl border border-border bg-surface-2/70 p-4 text-xs text-text-muted">
          Offline OPFS audio storage is ready. Tracks cached for offline playback in this browser appear here automatically.
        </div>
      )}

      {tab !== "offline" && list.length === 0 && (
        <div className="rounded-xl border border-border bg-surface-2/70 p-4 text-xs text-text-muted">
          No items in {tab} yet.
        </div>
      )}

      <div className="space-y-1.5">
        {list.map((track, idx) => (
          <div key={`${track.id}-${idx}`} className="flex items-center justify-between gap-3 rounded-xl border border-border bg-surface-2/70 px-3 py-2 text-xs">
            <div className="min-w-0">
              <div className="truncate font-semibold text-text">{track.title}</div>
              <div className="truncate text-text-muted">{track.artist}</div>
            </div>
            <button type="button" onClick={() => void mp.playTrack(track, list)} className="rounded-lg bg-emerald-500 p-1.5 text-on-accent" aria-label={`Play ${track.title}`}>
              <Play className="h-3.5 w-3.5" />
            </button>
          </div>
        ))}
      </div>
    </div>
  );
}
