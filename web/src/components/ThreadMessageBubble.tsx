import React, { useState } from "react";
import { Check, ChevronDown, ChevronRight, Copy, ShieldAlert } from "lucide-react";
import type { ChatMessageDTO, InlineActionSpec } from "../lib/chatTypes";

function splitExpandableBlocks(raw: string): { lead: string; expanded: string[] } {
  const expanded: string[] = [];
  const lead = raw.replace(/<blockquote\s+expandable>([\s\S]*?)<\/blockquote>/gi, (_m, inner: string) => {
    const cleaned = inner.replace(/<[^>]+>/g, "").trim();
    if (cleaned) expanded.push(cleaned);
    return "";
  });
  return { lead: lead.replace(/<[^>]+>/g, "").trim(), expanded };
}

export function ThreadMessageBubble({
  msg,
  pendingConfirm,
  onAction,
  onConfirm,
  onCancelConfirm,
}: {
  msg: ChatMessageDTO;
  pendingConfirm: { actionId: string; token: string } | null;
  onAction: (msg: ChatMessageDTO, action: InlineActionSpec) => void;
  onConfirm: (msg: ChatMessageDTO, actionId: string, token: string) => void;
  onCancelConfirm: () => void;
}) {
  const [openDetails, setOpenDetails] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const isUser = msg.role === "user";
  const parsed = splitExpandableBlocks(msg.content || "");
  const extraBlocks = [...parsed.expanded];
  if (msg.expandable_details?.trim()) extraBlocks.push(msg.expandable_details.trim());

  const copyText = (id: string, value: string) => {
    navigator.clipboard?.writeText(value).catch(() => {});
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 1500);
  };

  return (
    <div className={`flex ${isUser ? "justify-end" : "justify-start"}`}>
      <div
        className={`max-w-[85%] rounded-2xl border px-4 py-3 text-sm ${
          isUser
            ? "border-sky-400/30 bg-sky-500/20 text-sky-50"
            : "border-white/10 bg-zinc-900/80 text-zinc-100"
        }`}
      >
        <div className="mb-1 flex items-center gap-2 text-[11px] text-zinc-400">
          <span>{isUser ? "Du" : "Hermes"}</span>
          {(msg.occurrence_count ?? 1) > 1 && (
            <span className="rounded-full bg-amber-500/20 px-2 py-0.5 font-medium text-amber-300">
              ×{msg.occurrence_count}
            </span>
          )}
          {msg.resolved_by && (
            <span className="ml-auto inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-emerald-300">
              <Check className="h-3 w-3" />
              {msg.resolved_by}
            </span>
          )}
        </div>

        <p className="whitespace-pre-wrap leading-relaxed">{parsed.lead || msg.content}</p>

        {extraBlocks.length > 0 && (
          <div className="mt-2 rounded-xl border border-white/10 bg-black/25">
            <button
              type="button"
              onClick={() => setOpenDetails((v) => !v)}
              aria-expanded={openDetails}
              aria-label={openDetails ? `Hide ${extraBlocks.length} details` : `Show ${extraBlocks.length} details`}
              title={openDetails ? "Hide details" : "Show details"}
              className="flex w-full items-center gap-1.5 px-3 py-1.5 text-left text-xs text-zinc-300 hover:text-white"
            >
              {openDetails ? <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" /> : <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />}
              <span>Details ({extraBlocks.length})</span>
            </button>
            {openDetails && (
              <div className="space-y-1.5 border-t border-white/10 px-3 py-2 font-mono text-xs text-zinc-300 whitespace-pre-wrap">
                {extraBlocks.map((b, i) => (
                  <div key={i}>{b}</div>
                ))}
              </div>
            )}
          </div>
        )}

        {pendingConfirm && (
          <div className="mt-2 flex items-center gap-2 rounded-xl border border-amber-400/30 bg-amber-500/10 px-3 py-2 text-xs text-amber-100">
            <ShieldAlert className="h-4 w-4 text-amber-300" />
            <span>Aktion bestätigen?</span>
            <button
              type="button"
              onClick={() => onConfirm(msg, pendingConfirm.actionId, pendingConfirm.token)}
              aria-label="Confirm action"
              title="Confirm action"
              className="ml-auto rounded-lg bg-emerald-500 px-2.5 py-1 font-medium text-zinc-950 hover:bg-emerald-400"
            >
              ✅ Ja
            </button>
            <button
              type="button"
              onClick={onCancelConfirm}
              aria-label="Cancel action"
              title="Cancel action"
              className="rounded-lg border border-white/15 bg-zinc-800 px-2.5 py-1 text-zinc-200 hover:bg-zinc-700"
            >
              ❌ Nein
            </button>
          </div>
        )}

        {(msg.actions?.length ?? 0) > 0 && !msg.resolved_by && (
          <div className="mt-2.5 flex flex-wrap gap-1.5">
            {msg.actions!.map((act) =>
              act.copy_text ? (
                <button
                  key={act.id}
                  type="button"
                  onClick={() => copyText(act.id, act.copy_text!)}
                  aria-label={`Copy ${act.label}`}
                  title={`Copy ${act.label}`}
                  className="inline-flex items-center gap-1 rounded-full border border-white/15 bg-zinc-800/80 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700"
                >
                  {copiedId === act.id ? <Check className="h-3 w-3 text-emerald-300" aria-hidden="true" /> : <Copy className="h-3 w-3" aria-hidden="true" />}
                  {act.label}
                </button>
              ) : (
                <button
                  key={act.id}
                  type="button"
                  onClick={() => onAction(msg, act)}
                  aria-label={act.label}
                  title={act.label}
                  className="rounded-full border border-sky-400/25 bg-sky-500/10 px-2.5 py-1 text-xs font-medium text-sky-200 hover:bg-sky-500/25"
                >
                  {act.label}
                </button>
              ),
            )}
          </div>
        )}
      </div>
    </div>
  );
}
