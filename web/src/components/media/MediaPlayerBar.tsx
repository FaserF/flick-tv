import {
  Play, Pause, SkipBack, SkipForward, Heart, Shuffle, Repeat, Repeat1,
  Volume2, VolumeX, Maximize2, ListMusic, Sliders, Cast, Radio,
} from "lucide-react";
import { useMediaPlayer } from "../../media/MediaPlayerContext";

function fmtTime(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return "0:00";
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, "0")}`;
}

export function MediaPlayerBar() {
  const mp = useMediaPlayer();
  if (!mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);
  const isRadio = mp.currentTrack.type === "radio";

  return (
    <div
      data-testid="media-player-bar"
      className="fixed inset-x-0 bottom-0 z-40 border-t border-border bg-[#0b0b12]/95 px-3 py-2 backdrop-blur-xl"
    >
      <div className="mx-auto flex max-w-7xl items-center justify-between gap-3">
        <button
          type="button"
          onClick={() => mp.setImmersiveOpen(true)}
          className="flex min-w-0 flex-1 items-center gap-3 text-left sm:flex-none sm:w-64"
        >
          {mp.currentTrack.artwork ? (
            <img src={mp.currentTrack.artwork} alt="" className="h-11 w-11 shrink-0 rounded-lg object-cover" />
          ) : (
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-emerald-500/20 text-ok">
              <Radio className="h-5 w-5" />
            </div>
          )}
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold text-text">{mp.currentTrack.title}</div>
            <div className="truncate text-xs text-text-muted">{mp.currentTrack.artist}</div>
          </div>
        </button>

        <div className="flex flex-col items-center gap-1 sm:flex-1 sm:max-w-lg">
          <div className="flex items-center gap-2">
            <button type="button" aria-label="Toggle shuffle" onClick={mp.toggleShuffle} className={`hidden rounded-full p-1.5 sm:inline-flex ${mp.shuffle ? "text-emerald-400" : "text-text-muted hover:text-text"}`}>
              <Shuffle className="h-4 w-4" />
            </button>
            <button type="button" aria-label="Previous track" onClick={mp.prevTrack} className="rounded-full p-1.5 text-text-muted hover:text-text">
              <SkipBack className="h-4 w-4" />
            </button>
            <button type="button" aria-label={mp.isPlaying ? "Pause" : "Play"} onClick={mp.togglePlayPause} className="flex h-9 w-9 items-center justify-center rounded-full bg-emerald-500 text-on-accent hover:bg-emerald-400">
              {mp.isPlaying ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4 pl-0.5" />}
            </button>
            <button type="button" aria-label="Next track" onClick={mp.nextTrack} className="rounded-full p-1.5 text-text-muted hover:text-text">
              <SkipForward className="h-4 w-4" />
            </button>
            <button type="button" aria-label="Cycle repeat" onClick={mp.cycleRepeat} className={`hidden rounded-full p-1.5 sm:inline-flex ${mp.repeat !== "off" ? "text-emerald-400" : "text-text-muted hover:text-text"}`}>
              {mp.repeat === "one" ? <Repeat1 className="h-4 w-4" /> : <Repeat className="h-4 w-4" />}
            </button>
          </div>
          {!isRadio && (
            <div className="hidden w-full items-center gap-2 text-[10px] text-text-muted sm:flex">
              <span>{fmtTime(mp.positionSec)}</span>
              <input
                aria-label="Seek"
                type="range"
                min={0}
                max={Math.max(1, mp.durationSec)}
                step={0.5}
                value={Math.min(mp.positionSec, Math.max(1, mp.durationSec))}
                onChange={(e) => mp.seekTo(Number(e.target.value))}
                className="h-1 flex-1 accent-emerald-400"
              />
              <span>{fmtTime(mp.durationSec)}</span>
            </div>
          )}
        </div>

        <div className="hidden items-center gap-1.5 sm:flex">
          <button type="button" aria-label="Toggle like" onClick={() => void mp.toggleLike(mp.currentTrack!)} className={`rounded-full p-1.5 ${isLiked ? "text-rose-400" : "text-text-muted hover:text-text"}`}>
            <Heart className="h-4 w-4" fill={isLiked ? "currentColor" : "none"} />
          </button>
          <button type="button" aria-label="Open Audio Lab" onClick={() => mp.openDrawer("audiolab")} className="rounded-full p-1.5 text-text-muted hover:text-text">
            <Sliders className="h-4 w-4" />
          </button>
          <button type="button" aria-label="Open Queue" onClick={() => mp.openDrawer("queue")} className="rounded-full p-1.5 text-text-muted hover:text-text">
            <ListMusic className="h-4 w-4" />
          </button>
          <button type="button" aria-label="Cast" onClick={() => mp.setCastModalOpen(true)} className="rounded-full p-1.5 text-text-muted hover:text-text">
            <Cast className="h-4 w-4" />
          </button>
          <button type="button" aria-label={mp.muted ? "Unmute" : "Mute"} onClick={mp.toggleMute} className="rounded-full p-1.5 text-text-muted hover:text-text">
            {mp.muted || mp.volume === 0 ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
          </button>
          <input
            aria-label="Volume"
            type="range"
            min={0}
            max={1}
            step={0.02}
            value={mp.muted ? 0 : mp.volume}
            onChange={(e) => mp.setVolume(Number(e.target.value))}
            className="w-20 accent-emerald-400"
          />
          <button type="button" aria-label="Expand player" onClick={() => mp.setImmersiveOpen(true)} className="rounded-full p-1.5 text-text-muted hover:text-text">
            <Maximize2 className="h-4 w-4" />
          </button>
        </div>
      </div>
    </div>
  );
}
