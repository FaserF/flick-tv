import { CloudOff, RefreshCw, Sparkles, UploadCloud, X } from "lucide-react";
import type { PwaRuntimeState } from "../../lib/usePwaRuntime";

export function PwaStatusBanners({ runtime }: { runtime: PwaRuntimeState }) {
  return (
    <div className="space-y-2">
      {runtime.needRefresh && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-accent/30 bg-accent-soft px-4 py-2.5 text-xs text-text backdrop-blur-xl">
          <div className="flex items-center gap-2">
            <Sparkles className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <span>A new version of Smart Home Launcher is ready.</span>
          </div>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => void runtime.applyUpdate()}
              className="rounded-full bg-accent px-3 py-1 font-semibold text-on-accent hover:bg-accent-hover"
            >
              Reload
            </button>
            <button
              type="button"
              aria-label="Dismiss update banner"
              onClick={runtime.dismissUpdate}
              className="rounded-full p-1 text-text-muted hover:bg-surface-2 hover:text-text"
            >
              <X className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>
      )}

      {!runtime.isOnline && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-warn/30 bg-warn-soft px-4 py-2.5 text-xs text-text backdrop-blur-xl">
          <div className="flex items-center gap-2">
            <CloudOff className="h-4 w-4 text-warn" aria-hidden="true" />
            <span>Offline mode — retrying backend in {runtime.secondsToRetry}s.</span>
          </div>
          <span className="font-mono text-[11px] text-warn">{runtime.queuedCount} queued</span>
        </div>
      )}

      {runtime.isOnline && runtime.queuedCount > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-ok/30 bg-ok-soft px-4 py-2.5 text-xs text-text backdrop-blur-xl">
          <div className="flex items-center gap-2">
            <UploadCloud className="h-4 w-4 text-ok" aria-hidden="true" />
            <span>{runtime.queuedCount} offline action(s) pending replay.</span>
          </div>
          <button
            type="button"
            disabled={runtime.flushingQueue}
            onClick={() => void runtime.flushQueue()}
            className="inline-flex items-center gap-1 rounded-full bg-ok px-3 py-1 font-semibold text-on-ok hover:bg-ok/90 disabled:opacity-50"
          >
            <RefreshCw className={`h-3 w-3 ${runtime.flushingQueue ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            Replay Now
          </button>
        </div>
      )}

      {runtime.offlineReady && (
        <div className="flex items-center justify-between gap-2 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-2 text-xs text-text">
          <span>Offline shell cached and ready for instant launch.</span>
          <button
            type="button"
            aria-label="Dismiss offline ready notice"
            onClick={runtime.dismissOfflineReady}
            className="rounded-full p-1 text-text-muted hover:text-text"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}
    </div>
  );
}
