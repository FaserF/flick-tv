import { useState } from "react";
import {
  ChevronDown, Play, Pause, SkipBack, SkipForward, Heart, Sliders, Cast, BookOpen, Disc3,
} from "lucide-react";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import { MeshBackdrop } from "./MeshBackdrop";
import { KaraokeLyricsView } from "./KaraokeLyricsView";

export function ImmersivePlayerOverlay() {
  const mp = useMediaPlayer();
  const [rightTab, setRightTab] = useState<"lyrics" | "meaning">("lyrics");
  if (!mp.immersiveOpen || !mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);
  const isClassic = mp.appearance.lookMode === "classic";

  return (
    <div className="fixed inset-0 z-50 flex flex-col overflow-hidden text-white">
      <MeshBackdrop
        enabled={mp.appearance.meshEnabled && !isClassic}
        amoledBlack={mp.appearance.amoledBlack}
        accentHex={mp.appearance.accentHex}
        intensity={mp.appearance.animationIntensity}
      />
      <div className="relative z-10 flex items-center justify-between border-b border-white/10 px-4 py-3">
        <button type="button" onClick={() => mp.setImmersiveOpen(false)} className="flex items-center gap-1 rounded-lg px-2 py-1 text-sm text-zinc-300 hover:bg-white/10">
          <ChevronDown className="h-5 w-5" /> Close
        </button>
        <div className="flex items-center gap-2 text-xs">
          <button
            type="button"
            onClick={() => mp.setAppearance({ lookMode: isClassic ? "immersive" : "classic" })}
            className="rounded-lg border border-white/15 bg-white/5 px-2.5 py-1 hover:bg-white/15"
          >
            Look: {isClassic ? "Classic" : "Immersive"}
          </button>
          <button type="button" onClick={() => mp.openDrawer("audiolab")} className="rounded-lg border border-white/15 bg-white/5 p-1.5 hover:bg-white/15" aria-label="Audio Lab">
            <Sliders className="h-4 w-4" />
          </button>
          <button type="button" onClick={() => mp.setCastModalOpen(true)} className="rounded-lg border border-white/15 bg-white/5 p-1.5 hover:bg-white/15" aria-label="Cast">
            <Cast className="h-4 w-4" />
          </button>
        </div>
      </div>

      <div className="relative z-10 mx-auto grid w-full max-w-6xl flex-1 gap-6 overflow-y-auto p-6 md:grid-cols-2">
        <div className="flex flex-col items-center justify-center gap-5">
          {mp.currentTrack.artwork ? (
            <img src={mp.currentTrack.artwork} alt={mp.currentTrack.title} className="aspect-square w-full max-w-sm rounded-3xl object-cover shadow-2xl" />
          ) : (
            <div className="flex aspect-square w-full max-w-sm items-center justify-center rounded-3xl bg-white/5">
              <Disc3 className="h-24 w-24 text-emerald-400/70" />
            </div>
          )}
          <div className="w-full max-w-sm text-center">
            <h2 className="truncate text-2xl font-bold">{mp.currentTrack.title}</h2>
            <p className="truncate text-sm text-zinc-300">{mp.currentTrack.artist}</p>
            <p className="mt-1 text-[11px] text-emerald-300">{mp.signalPath.label}</p>
          </div>
          {mp.currentTrack.type !== "radio" && (
            <input
              aria-label="Immersive seek"
              type="range"
              min={0}
              max={Math.max(1, mp.durationSec)}
              step={0.5}
              value={Math.min(mp.positionSec, Math.max(1, mp.durationSec))}
              onChange={(e) => mp.seekTo(Number(e.target.value))}
              className="w-full max-w-sm accent-emerald-400"
            />
          )}
          <div className="flex items-center gap-5">
            <button type="button" onClick={mp.prevTrack} className="rounded-full p-2 hover:bg-white/10" aria-label="Previous"><SkipBack className="h-6 w-6" /></button>
            <button type="button" onClick={mp.togglePlayPause} className="flex h-14 w-14 items-center justify-center rounded-full bg-emerald-500 text-zinc-950 hover:bg-emerald-400" aria-label={mp.isPlaying ? "Pause" : "Play"}>
              {mp.isPlaying ? <Pause className="h-6 w-6" /> : <Play className="h-6 w-6 pl-0.5" />}
            </button>
            <button type="button" onClick={mp.nextTrack} className="rounded-full p-2 hover:bg-white/10" aria-label="Next"><SkipForward className="h-6 w-6" /></button>
            <button type="button" onClick={() => void mp.toggleLike(mp.currentTrack!)} className={`rounded-full p-2 hover:bg-white/10 ${isLiked ? "text-rose-400" : "text-zinc-300"}`} aria-label="Like">
              <Heart className="h-5 w-5" fill={isLiked ? "currentColor" : "none"} />
            </button>
          </div>
        </div>

        <div className="flex flex-col overflow-hidden rounded-2xl border border-white/10 bg-black/30 backdrop-blur-md">
          <div className="flex items-center justify-between border-b border-white/10 px-3 py-2 text-xs">
            <div className="flex gap-1.5">
              <button type="button" onClick={() => setRightTab("lyrics")} className={`rounded-lg px-2.5 py-1 ${rightTab === "lyrics" ? "bg-emerald-500 text-zinc-950 font-semibold" : "bg-white/5"}`}>Lyrics</button>
              <button type="button" onClick={() => setRightTab("meaning")} className={`flex items-center gap-1 rounded-lg px-2.5 py-1 ${rightTab === "meaning" ? "bg-emerald-500 text-zinc-950 font-semibold" : "bg-white/5"}`}>
                <BookOpen className="h-3.5 w-3.5" /> Meaning
              </button>
            </div>
            {rightTab === "lyrics" && (
              <div className="flex items-center gap-1.5 text-[11px]">
                <button type="button" onClick={() => mp.setShowRomanization(!mp.showRomanization)} className={`rounded px-1.5 py-0.5 ${mp.showRomanization ? "bg-white/20" : "opacity-50"}`}>Rom</button>
                <button type="button" onClick={() => mp.setShowTranslation(!mp.showTranslation)} className={`rounded px-1.5 py-0.5 ${mp.showTranslation ? "bg-white/20" : "opacity-50"}`}>Trans</button>
                <button type="button" onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs - 250)} className="rounded bg-white/10 px-1.5 py-0.5">-</button>
                <span>{mp.lyricsOffsetMs}ms</span>
                <button type="button" onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs + 250)} className="rounded bg-white/10 px-1.5 py-0.5">+</button>
              </div>
            )}
          </div>
          <div className="flex-1 overflow-y-auto p-3">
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
                    <div className="font-semibold text-white">{mp.meaning.summary}</div>
                    {mp.meaning.annotations.map((ann, idx) => (
                      <div key={idx} className="rounded-xl bg-white/5 p-3">
                        <div className="text-xs font-semibold text-emerald-300">{ann.label}</div>
                        <div className="mt-1 text-xs text-zinc-200">{ann.text}</div>
                      </div>
                    ))}
                    {mp.meaning.url && (
                      <a href={mp.meaning.url} target="_blank" rel="noreferrer" className="inline-block text-xs text-emerald-300 underline">
                        Open on Genius
                      </a>
                    )}
                  </>
                ) : (
                  <p className="text-zinc-400">No song meaning metadata found for this track.</p>
                )}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
