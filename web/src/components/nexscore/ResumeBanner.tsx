// SPDX-License-Identifier: GPL-3.0-only
import { PlayCircle, Trash2 } from "lucide-react";
import type { NexScoreActiveSave } from "../../lib/nexscore/types";

export function ResumeBanner({
  save,
  onResume,
  onDiscard,
}: {
  save: NexScoreActiveSave;
  onResume: (save: NexScoreActiveSave) => void;
  onDiscard: (id: string) => void;
}) {
  return (
    <div
      data-resume-banner="true"
      className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-warn/40 bg-warn-soft px-4 py-2.5 text-xs"
    >
      <div className="min-w-0">
        <span className="font-semibold text-text">Resume {save.title}</span>
        <span className="ml-2 text-text-muted">Saved {save.savedAt.slice(0, 16).replace("T", " ")}</span>
      </div>
      <div className="flex items-center gap-2">
        <button
          type="button"
          onClick={() => onResume(save)}
          className="inline-flex items-center gap-1 rounded-xl bg-warn px-3 py-1.5 font-semibold text-on-accent hover:bg-warn/90"
        >
          <PlayCircle className="h-3.5 w-3.5" aria-hidden="true" /> Resume
        </button>
        <button
          type="button"
          aria-label="Discard saved game"
          onClick={() => onDiscard(save.id)}
          className="rounded-xl border border-border bg-bg/70 p-1.5 text-text-muted hover:text-err"
        >
          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>
    </div>
  );
}
