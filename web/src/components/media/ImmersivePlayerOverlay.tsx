import { useState } from "react";
import { BookOpen, Cast, Heart, ListMusic, Repeat, Repeat1, Shuffle, Sliders } from "lucide-react";
import { ImmersivePlayerSheet } from "@faserf/addon-ui";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import { MeshBackdrop } from "./MeshBackdrop";
import { KaraokeLyricsView } from "./KaraokeLyricsView";

export function ImmersivePlayerOverlay() {
  const mp = useMediaPlayer();
  const [rightTab, setRightTab] = useState<"lyrics" | "meaning">("lyrics");
  if (!mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);

  return (
    <ImmersivePlayerSheet
      open={mp.immersiveOpen}
      onClose={() => mp.setImmersiveOpen(false)}
      title={mp.currentTrack.title}
      subtitle={mp.currentTrack.artist}
      badge={mp.signalPath.label}
      artwork={mp.currentTrack.artwork}
      isPlaying={mp.isPlaying}
      isLive={mp.currentTrack.type === "radio"}
      positionSec={mp.positionSec}
      durationSec={mp.durationSec}
      onSeek={mp.seekTo}
      onTogglePlayPause={mp.togglePlayPause}
      onPrevious={mp.prevTrack}
      onNext={mp.nextTrack}
      backdrop={
        <MeshBackdrop
          enabled={mp.appearance.meshEnabled}
          amoledBlack={mp.appearance.amoledBlack}
          accentHex={mp.artworkPalette.dominant}
          vibrantHex={mp.artworkPalette.vibrant}
          mutedHex={mp.artworkPalette.muted}
          intensity={mp.appearance.animationIntensity}
        />
      }
      headerActions={
        <>
          <button
            type="button"
            onClick={() => mp.openDrawer("queue")}
            aria-label="Queue"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <ListMusic className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => mp.openDrawer("audiolab")}
            aria-label="Audio Lab"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Sliders className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => mp.setCastModalOpen(true)}
            aria-label="Cast"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Cast className="h-4 w-4" />
          </button>
        </>
      }
      transportExtras={
        <>
          <button
            type="button"
            onClick={mp.toggleShuffle}
            aria-label="Toggle shuffle"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              mp.shuffle ? "text-[var(--faserf-accent)]" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            <Shuffle className="h-5 w-5" />
          </button>
          <button
            type="button"
            onClick={() => void mp.toggleLike(mp.currentTrack!)}
            aria-label="Like"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              isLiked ? "text-rose-400" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            <Heart className="h-5 w-5" fill={isLiked ? "currentColor" : "none"} />
          </button>
          <button
            type="button"
            onClick={mp.cycleRepeat}
            aria-label="Cycle repeat"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              mp.repeat !== "off" ? "text-[var(--faserf-accent)]" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            {mp.repeat === "one" ? <Repeat1 className="h-5 w-5" /> : <Repeat className="h-5 w-5" />}
          </button>
        </>
      }
      sidePanel={
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--faserf-glass-border)] px-4 py-3 text-xs">
            <div className="flex gap-1.5">
              <button
                type="button"
                onClick={() => setRightTab("lyrics")}
                className={`min-h-[34px] rounded-full px-3.5 font-semibold transition ${
                  rightTab === "lyrics"
                    ? "bg-[var(--faserf-accent)] text-white"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                Lyrics
              </button>
              <button
                type="button"
                onClick={() => setRightTab("meaning")}
                className={`flex min-h-[34px] items-center gap-1 rounded-full px-3.5 font-semibold transition ${
                  rightTab === "meaning"
                    ? "bg-[var(--faserf-accent)] text-white"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                <BookOpen className="h-3.5 w-3.5" /> Meaning
              </button>
            </div>
            {rightTab === "lyrics" && (
              <div className="flex items-center gap-1.5 text-[11px]">
                <button
                  type="button"
                  onClick={() => mp.setShowRomanization(!mp.showRomanization)}
                  className={`rounded-full px-2.5 py-1 font-medium ${mp.showRomanization ? "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text)]" : "opacity-50"}`}
                >
                  Rom
                </button>
                <button
                  type="button"
                  onClick={() => mp.setShowTranslation(!mp.showTranslation)}
                  className={`rounded-full px-2.5 py-1 font-medium ${mp.showTranslation ? "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text)]" : "opacity-50"}`}
                >
                  Trans
                </button>
                <button
                  type="button"
                  onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs - 250)}
                  className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-1"
                >
                  -
                </button>
                <span className="faserf-num text-[var(--faserf-text-muted)]">{mp.lyricsOffsetMs}ms</span>
                <button
                  type="button"
                  onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs + 250)}
                  className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-1"
                >
                  +
                </button>
              </div>
            )}
          </div>
          <div className="faserf-touch-scroll flex-1 overflow-y-auto p-4">
            {rightTab === "lyrics" ? (
              <KaraokeLyricsView
                lines={mp.lyrics.synced}
                positionMs={mp.positionSec * 1000}
                offsetMs={mp.lyricsOffsetMs}
                showRomanization={mp.showRomanization}
                showTranslation={mp.showTranslation}
                onSeekMs={(ms) => mp.seekTo(ms / 1000)}
              />
            ) : (
              <div className="space-y-3 p-2 text-sm">
                {mp.meaning?.found ? (
                  <>
                    <div className="font-semibold text-[var(--faserf-text)]">{mp.meaning.summary}</div>
                    {mp.meaning.annotations.map((ann, idx) => (
                      <div key={idx} className="rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3.5">
                        <div className="text-xs font-semibold text-[var(--faserf-accent)]">{ann.label}</div>
                        <div className="mt-1 text-xs leading-relaxed text-[var(--faserf-text)]">{ann.text}</div>
                      </div>
                    ))}
                    {mp.meaning.url && (
                      <a href={mp.meaning.url} target="_blank" rel="noreferrer" className="inline-block text-xs text-[var(--faserf-accent)] underline">
                        Open on Genius
                      </a>
                    )}
                  </>
                ) : (
                  <div className="py-10 text-center text-xs text-[var(--faserf-text-muted)]">
                    No Genius song meaning found for this track.
                  </div>
                )}
              </div>
            )}
          </div>
        </>
      }
    />
  );
}
