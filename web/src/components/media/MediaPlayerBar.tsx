import { Cast, Heart, ListMusic, PlaySquare, Sliders, Volume2, VolumeX } from "lucide-react";
import { FloatingMiniPlayer } from "@faserf/addon-ui";
import { useMediaPlayer } from "../../media/MediaPlayerContext";

export function MediaPlayerBar({ variant = "pill" }: { variant?: "pill" | "bar" }) {
  const mp = useMediaPlayer();
  if (!mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);
  const isRadio = mp.currentTrack.type === "radio";
  const progressRatio = isRadio ? 0 : mp.durationSec > 0 ? mp.positionSec / mp.durationSec : 0;

  return (
    <FloatingMiniPlayer
      dataTestId="media-player-bar"
      variant={variant}
      title={mp.currentTrack.title}
      subtitle={mp.currentTrack.artist}
      artwork={mp.currentTrack.artwork}
      isPlaying={mp.isPlaying}
      isLive={isRadio}
      progressRatio={progressRatio}
      onExpand={() => mp.setImmersiveOpen(true)}
      onTogglePlayPause={mp.togglePlayPause}
      onPrevious={mp.prevTrack}
      onNext={mp.nextTrack}
      trailingActions={
        <>
          <button
            type="button"
            aria-label="Toggle like"
            onClick={() => void mp.toggleLike(mp.currentTrack!)}
            className={`grid min-h-[40px] min-w-[40px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              isLiked ? "text-rose-400" : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
            }`}
          >
            <Heart className="h-4 w-4" fill={isLiked ? "currentColor" : "none"} />
          </button>
          {!isRadio && (
            <button
              type="button"
              aria-label="Switch to Video"
              title="Switch to Video at current timestamp"
              onClick={() => mp.switchToVideoAt(mp.positionSec)}
              className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-accent)]"
            >
              <PlaySquare className="h-4 w-4" />
            </button>
          )}
          <button
            type="button"
            aria-label="Open Audio Lab"
            onClick={() => mp.openDrawer("audiolab")}
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
          >
            <Sliders className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label="Open Queue"
            onClick={() => mp.openDrawer("queue")}
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
          >
            <ListMusic className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label="Cast"
            onClick={() => mp.setCastModalOpen(true)}
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
          >
            <Cast className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label={mp.muted ? "Unmute" : "Mute"}
            onClick={mp.toggleMute}
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
          >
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
            className="h-1 w-20 cursor-pointer accent-[var(--faserf-accent,#fa233b)]"
          />
        </>
      }
    />
  );
}
