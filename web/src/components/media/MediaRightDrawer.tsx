import { useEffect } from "react";
import { X, Trash2, ArrowUp, ArrowDown } from "lucide-react";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { DrawerTab } from "../../media/mediaTypes";
import { AudioLabPanel } from "./AudioLabPanel";
import { KaraokeLyricsView } from "./KaraokeLyricsView";
import { QueueHistoryDrawerSection } from "./QueueHistoryDrawerSection";

const TABS: ReadonlyArray<{ id: DrawerTab; label: string }> = [
  { id: "queue", label: "Queue" },
  { id: "lyrics", label: "Lyrics" },
  { id: "audiolab", label: "Audio Lab" },
  { id: "info", label: "Track Info" },
];

export function MediaRightDrawer() {
  const mp = useMediaPlayer();
  useEffect(() => {
    if (!mp.drawerOpen) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") mp.setDrawerOpen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [mp.drawerOpen, mp.setDrawerOpen]);
  if (!mp.drawerOpen) return null;

  return (
    <aside
      role="dialog"
      aria-modal="true"
      aria-label="Media drawer"
      className="fixed inset-y-0 right-0 z-50 flex w-full max-w-md flex-col border-l border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)]/95 text-[var(--faserf-text)] shadow-2xl backdrop-blur-xl"
    >
      <div className="flex items-center justify-between border-b border-border px-3 py-2.5">
        <div className="flex gap-1">
          {TABS.map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => mp.openDrawer(tab.id)}
              className={`rounded-lg px-2.5 py-1 text-xs font-medium ${mp.drawerTab === tab.id ? "bg-emerald-500 text-on-accent" : "text-text-muted hover:bg-surface-2"}`}
            >
              {tab.label}
            </button>
          ))}
        </div>
        <button type="button" aria-label="Close drawer" onClick={() => mp.setDrawerOpen(false)} className="rounded-lg p-1.5 text-text-muted hover:bg-surface-2 hover:text-text">
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto">
        {mp.drawerTab === "queue" && (
          <div className="space-y-2 p-3">
            <div className="flex items-center justify-between text-xs text-text-muted">
              <span>{mp.queue.length} track(s)</span>
              <button type="button" onClick={mp.clearQueue} className="rounded-md bg-surface-2/70 px-2 py-1 hover:bg-surface-3/80">Clear Queue</button>
            </div>
            {mp.queue.map((track, idx) => (
              <div key={`${track.id}-${idx}`} className={`flex items-center gap-2 rounded-xl border px-2.5 py-2 text-xs ${idx === mp.queueIndex ? "border-emerald-500/40 bg-emerald-500/10" : "border-border bg-surface-2/70"}`}>
                <button type="button" onClick={() => void mp.playTrack(track)} className="min-w-0 flex-1 text-left">
                  <div className="truncate font-semibold text-text">{track.title}</div>
                  <div className="truncate text-text-muted">{track.artist}</div>
                </button>
                <button type="button" aria-label="Move up" disabled={idx === 0} onClick={() => mp.reorderQueue(idx, idx - 1)} className="rounded p-1 hover:bg-surface-2 disabled:opacity-30"><ArrowUp className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Move down" disabled={idx === mp.queue.length - 1} onClick={() => mp.reorderQueue(idx, idx + 1)} className="rounded p-1 hover:bg-surface-2 disabled:opacity-30"><ArrowDown className="h-3.5 w-3.5" /></button>
                <button type="button" aria-label="Remove track" onClick={() => mp.removeQueueItem(idx)} className="rounded p-1 text-err hover:bg-rose-500/15"><Trash2 className="h-3.5 w-3.5" /></button>
              </div>
            ))}
            <QueueHistoryDrawerSection onApplyQueue={(tracks) => { if (tracks[0]) void mp.playTrack(tracks[0], tracks); }} />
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
            <div className="rounded-xl bg-surface-2/70 p-3">
              <div className="font-semibold text-ok">Signal Path (Stats for Nerds)</div>
              <div className="mt-1 space-y-1 text-text-muted">
                <div>Codec: {mp.signalPath.codec.toUpperCase()}</div>
                <div>Sample Rate: {mp.signalPath.sampleRateHz} Hz</div>
                <div>Bit Depth: {mp.signalPath.bitDepth}-bit</div>
                <div>Verdict: {mp.signalPath.label}</div>
                <div>Socket: {mp.socketPhase}</div>
              </div>
            </div>
            {mp.trackInfo && (
              <pre className="overflow-x-auto rounded-xl bg-overlay/60 p-3 text-[11px] text-text-muted">
                {JSON.stringify(mp.trackInfo, null, 2)}
              </pre>
            )}
          </div>
        )}
      </div>
    </aside>
  );
}
