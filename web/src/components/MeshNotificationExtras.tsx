import { useState } from "react";
import type {
  AiDraftReplySpec,
  AiReflexPromptSpec,
  NotificationSource,
} from "@faserf/notifications";
import { normalizeNotificationSource } from "../lib/notificationsMesh";

const SOURCE_STYLE_MAP: Record<NotificationSource, string> = {
  redroid: "bg-emerald-500/15 text-emerald-300 ring-1 ring-emerald-400/35",
  windows: "bg-sky-500/15 text-sky-300 ring-1 ring-sky-400/35",
  ha: "bg-amber-500/15 text-amber-300 ring-1 ring-amber-400/35",
  wellbeing: "bg-violet-500/15 text-violet-300 ring-1 ring-violet-400/35",
  native: "bg-surface-2 text-text-muted ring-1 ring-border",
  hub: "bg-surface-2 text-text-muted ring-1 ring-border",
  system: "bg-surface-2 text-text-muted ring-1 ring-border",
};

export function MeshSourceBadge({ source }: { source?: string }) {
  const norm = normalizeNotificationSource(source);
  if (!norm) return null;
  const label = norm.toUpperCase();
  return (
    <span
      data-source-badge={norm}
      className={`inline-flex items-center rounded px-1.5 py-0.5 font-mono text-[10px] font-semibold uppercase tracking-wide ${SOURCE_STYLE_MAP[norm]}`}
    >
      {label}
    </span>
  );
}

export function MeshDraftReplyBox({
  id,
  draft,
  onSendDraft,
}: {
  id: string;
  draft: AiDraftReplySpec;
  onSendDraft: (id: string, text: string) => void;
}) {
  const [editing, setEditing] = useState(false);
  const [text, setText] = useState(draft.text);
  const [sent, setSent] = useState(false);

  const handleSend = () => {
    const clean = text.trim();
    if (!clean) return;
    onSendDraft(id, clean);
    setSent(true);
    setEditing(false);
  };

  return (
    <div className="mt-2 rounded-lg border border-violet-400/25 bg-violet-500/10 p-2 text-xs">
      <div className="flex items-center justify-between gap-2">
        <span className="font-semibold text-violet-300">
          AI Draft Reply{typeof draft.confidence === "number" ? ` · ${Math.round(draft.confidence * 100)}%` : ""}
        </span>
        {!sent && (
          <button
            type="button"
            onClick={() => setEditing((v) => !v)}
            className="text-[11px] text-violet-200 underline-offset-2 hover:underline"
          >
            {editing ? "Cancel" : "Edit"}
          </button>
        )}
      </div>
      {editing ? (
        <input
          aria-label="Edit AI draft reply"
          value={text}
          onChange={(e) => setText(e.target.value)}
          className="mt-1.5 w-full rounded-md border border-violet-400/30 bg-bg/80 px-2 py-1 text-xs text-text focus:outline-none focus-visible:ring-2 focus-visible:ring-violet-400/60"
        />
      ) : (
        <p className="mt-1 text-text">{text}</p>
      )}
      <div className="mt-1.5 flex items-center gap-2">
        <button
          type="button"
          disabled={sent || !text.trim()}
          onClick={handleSend}
          className="rounded-md bg-violet-400 px-2.5 py-1 text-[11px] font-semibold text-slate-950 hover:bg-violet-300 disabled:opacity-50"
        >
          {sent ? "Draft Sent" : "Send Draft"}
        </button>
      </div>
    </div>
  );
}

export function MeshReflexPromptBox({
  id,
  prompt,
  onRespond,
}: {
  id: string;
  prompt: AiReflexPromptSpec;
  onRespond: (id: string, patternId: string, approved: boolean) => void;
}) {
  const [choice, setChoice] = useState<"allowed" | "denied" | null>(null);

  return (
    <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-400/25 bg-amber-500/10 p-2 text-xs">
      <div className="min-w-0">
        <span className="font-semibold text-amber-300">Allow next time?</span>{" "}
        <span className="text-text">{prompt.question}</span>
      </div>
      {choice ? (
        <span className="text-[11px] font-medium text-text-muted">
          {choice === "allowed" ? "Saved reflex" : "Dismissed"}
        </span>
      ) : (
        <div className="flex shrink-0 gap-1">
          <button
            type="button"
            onClick={() => {
              setChoice("allowed");
              onRespond(id, prompt.pattern_id, true);
            }}
            className="rounded-md bg-emerald-400 px-2 py-1 text-[11px] font-semibold text-slate-950 hover:bg-emerald-300"
          >
            Allow
          </button>
          <button
            type="button"
            onClick={() => {
              setChoice("denied");
              onRespond(id, prompt.pattern_id, false);
            }}
            className="rounded-md border border-border bg-surface px-2 py-1 text-[11px] text-text-muted hover:bg-surface-2"
          >
            No
          </button>
        </div>
      )}
    </div>
  );
}
