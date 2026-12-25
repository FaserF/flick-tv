import { useEffect, useState } from "react";
import { History, Play, Trash2, Undo2 } from "lucide-react";
import {
  deleteQueueSnapshot,
  fetchQueueHistory,
  replayQueueSnapshot,
  undoQueueMutation,
  type SavedQueueItem,
} from "../../media/mediaProApi";
import type { MediaTrack } from "../../media/mediaTypes";

export interface QueueHistoryDrawerSectionProps {
  onApplyQueue?: (tracks: MediaTrack[]) => void;
}

export function QueueHistoryDrawerSection({ onApplyQueue }: QueueHistoryDrawerSectionProps) {
  const [items, setItems] = useState<SavedQueueItem[]>([]);
  const [busy, setBusy] = useState(false);

  const load = () => {
    void fetchQueueHistory()
      .then((res) => setItems(res.items ?? []))
      .catch(() => setItems([]));
  };

  useEffect(() => {
    load();
  }, []);

  const handleReplay = async (id: string) => {
    setBusy(true);
    try {
      const res = await replayQueueSnapshot(id);
      if (res.ok && res.queue) onApplyQueue?.(res.queue);
    } finally {
      setBusy(false);
    }
  };

  const handleUndo = async () => {
    setBusy(true);
    try {
      const res = await undoQueueMutation();
      if (res.ok && res.queue) onApplyQueue?.(res.queue);
    } finally {
      setBusy(false);
    }
  };

  const handleDelete = async (id: string) => {
    await deleteQueueSnapshot(id);
    load();
  };

  return (
    <section className="space-y-2 border-t border-[var(--faserf-glass-border)] pt-3">
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-[var(--faserf-text-muted)]">
          <History className="h-3.5 w-3.5" /> Queue History
        </div>
        <button
          type="button"
          disabled={busy}
          onClick={() => void handleUndo()}
          className="inline-flex items-center gap-1 rounded-full bg-white/10 px-2.5 py-1 text-[10px] font-semibold hover:bg-white/20"
        >
          <Undo2 className="h-3 w-3" /> Undo
        </button>
      </div>
      {items.length === 0 ? (
        <p className="text-[11px] text-[var(--faserf-text-muted)]">No saved queues yet.</p>
      ) : (
        <ul className="space-y-1.5">
          {items.slice(0, 6).map((snap) => (
            <li
              key={snap.id}
              className="flex items-center justify-between gap-2 rounded-xl border border-[var(--faserf-glass-border)] bg-white/5 px-2.5 py-1.5"
            >
              <div className="min-w-0 flex-1">
                <div className="truncate text-xs font-medium text-[var(--faserf-text)]">{snap.context_title}</div>
                <div className="text-[10px] text-[var(--faserf-text-muted)]">{snap.tracks.length} tracks</div>
              </div>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleReplay(snap.id)}
                className="rounded-full bg-[var(--faserf-accent)] p-1.5 text-[var(--faserf-on-accent)]"
                aria-label={`Replay ${snap.context_title}`}
              >
                <Play className="h-3 w-3" fill="currentColor" />
              </button>
              <button
                type="button"
                onClick={() => void handleDelete(snap.id)}
                className="rounded-full p-1 text-[var(--faserf-text-muted)] hover:text-red-400"
                aria-label={`Delete ${snap.context_title}`}
              >
                <Trash2 className="h-3 w-3" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
