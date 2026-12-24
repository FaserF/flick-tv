import { X, Trash2, ArrowUp, ArrowDown } from "lucide-react";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { DrawerTab } from "../../media/mediaTypes";
import { AudioLabPanel } from "./AudioLabPanel";
import { KaraokeLyricsView } from "./KaraokeLyricsView";

const TABS: ReadonlyArray<{ id: DrawerTab; label: string }> = [
  { id: "queue", label: "Queue" },
  { id: "lyrics", label: "Lyrics" },
  { id: "audiolab", label: "Audio Lab" },
  { id: "info", label: "Track Info" },
];

export function MediaRightDrawer() {
  const mp = useMediaPlayer();
  if (!mp.drawerOpen) return null;

  return (
    <aside className="fixed inset-y-0 right-0 z-50 flex w-full max-w-md flex-col border-l border-white/10 bg-[#0c0c14]/98 text-zinc-100 shadow-2xl backdrop-blur-xl">
      <div className="flex items-center justify-between border-b border-white/10 px-3 py-2.5">
        <div className="flex gap-1">
          {TABS.map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => mp.openDrawer(tab.id)}
              className={`rounded-lg px-2.5 py-1 text-xs font-medium ${mp.drawerTab === tab.id ? "bg-emerald-500 text-zinc-950" : "text-zinc-300 hover:bg-white/10"}`}
            >
              {tab.label}
            </button>
          ))}
        </div>
        <button type="button" aria-label="Close drawer" onClick={() => mp.setDrawerOpen(false)} className="rounded-lg p-1.5 text-zinc-400 hover:bg-white/10 hover:text-white">
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto">
        {mp.drawerTab === "queue" && (
          <div className="space-y-2 p-3">
            <div className="flex items-center justify-between text-xs text-zinc-400">
              <span>{mp.queue.length} track(s)</span>
              <button type="button" onClick={mp.clearQueue} className="rounded-md bg-white/5 px-2 py-1 hover:bg-white/15">Clear Queue</button>
            </div>
            {mp.queue.map((track, idx) => (
              <div key={`${track.id}-${idx}`} className={`flex items-center gap-2 rounded-xl border px-2.5 py-2 text-xs ${idx === mp.queueIndex ? "border-emerald-500/40 bg-emerald-500/10" : "border-white/5 bg-white/5"}`}>
                <button type="button" onClick={() => void mp.playTrack(track)} className="min-w-0 flex-1 text-left">
                  <div className="truncate font-semibold text-white">{track.title}</div>
                  <div className="truncate text-zinc-400">{track.artist}</div>
                </button>
                <button type="button" aria-label="Move up" disabled={idx === 0} onClick={() => mp.reorderQueue(idx, idx - 1)} className="rounded p-1 hover:bg-white/10 disabled:opacity-30"><ArrowUp className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Move down" disabled={idx === mp.queue.length - 1} onClick={() => mp.reorderQueue(idx, idx + 1)} className="rounded p-1 hover:bg-white/10 disabled:opacity-30"><ArrowDown className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Remove track" onClick={() => mp.removeQueueItem(idx)} className="rounded p-1 text-rose-300 hover:bg-rose-500/15"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))}
          </div>
        )}

        {mp.drawerTab === "lyrics" && (
          <KaraokeLyricsView
            lines={mp.lyrics.synced}
            positionMs={mp.positionSec * 1000}
            offsetMs={mp.lyricsOffsetMs}
            showRomanization={mp.showRomanization}
            showTranslation={mp.showTranslation}
            onSeekMs={(ms) => mp.seekTo(ms / 1000)}
          />
        )}

        {mp.drawerTab === "audiolab" && (
          <AudioLabPanel
            config={mp.audioLab}
            signalPath={mp.signalPath}
            positionSec={mp.positionSec}
            sleepRemainingSec={mp.sleepRemainingSec}
            onChange={(next) => mp.setAudioLab(next)}
          />
        )}

        {mp.drawerTab === "info" && (
          <div className="space-y-3 p-3 text-xs">
            <div className="rounded-xl bg-white/5 p-3">
              <div className="font-semibold text-emerald-300">Signal Path (Stats for Nerds)</div>
              <div className="mt-1 space-y-1 text-zinc-300">
                <div>Codec: {mp.signalPath.codec.toUpperCase()}</div>
                <div>Sample Rate: {mp.signalPath.sampleRateHz} Hz</div>
                <div>Bit Depth: {mp.signalPath.bitDepth}-bit</div>
                <div>Verdict: {mp.signalPath.label}</div>
                <div>Socket: {mp.socketPhase}</div>
              </div>
            </div>
            {mp.trackInfo && (
              <pre className="overflow-x-auto rounded-xl bg-black/40 p-3 text-[11px] text-zinc-300">
                {JSON.stringify(mp.trackInfo, null, 2)}
              </pre>
            )}
          </div>
        )}
      </div>
    </aside>
  );
}
