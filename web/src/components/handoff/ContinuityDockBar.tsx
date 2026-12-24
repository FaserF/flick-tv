import { useState } from "react";
import {
  Activity,
  ArrowDownToLine,
  Bot,
  Check,
  Clipboard,
  Copy,
  Disc3,
  Download,
  PhoneCall,
  Send,
  ShieldAlert,
  Timer,
  Train,
  Trash2,
  Users,
} from "lucide-react";
import { useI18n } from "../../i18n";
import type {
  ClipboardEntry,
  LiveActivityKind,
  LiveActivityRecord,
  UniversalHandoffPayload,
} from "../../lib/handoffTypes";

function activityIcon(kind: LiveActivityKind) {
  switch (kind) {
    case "timer":
      return <Timer className="h-3.5 w-3.5 text-amber-300" aria-hidden="true" />;
    case "dbf":
      return <Train className="h-3.5 w-3.5 text-emerald-300" aria-hidden="true" />;
    case "download":
      return <Download className="h-3.5 w-3.5 text-sky-300" aria-hidden="true" />;
    case "media":
      return <Disc3 className="h-3.5 w-3.5 text-violet-300" aria-hidden="true" />;
    case "hermes":
      return <Bot className="h-3.5 w-3.5 text-cyan-300" aria-hidden="true" />;
    case "call":
      return <PhoneCall className="h-3.5 w-3.5 text-rose-300" aria-hidden="true" />;
    default:
      return <Activity className="h-3.5 w-3.5 text-zinc-300" aria-hidden="true" />;
  }
}

export function ContinuityDockBar({
  activities,
  clipboardEntries,
  filterWarning,
  lastCopiedId,
  connected,
  onPullActivity,
  onPushActivity,
  onCoUseActivity,
  onCopyClip,
  onPushClipText,
  onDeleteClip,
  onClearClip,
  onSendClipToPicker,
}: {
  activities: LiveActivityRecord[];
  clipboardEntries: ClipboardEntry[];
  filterWarning: string | null;
  lastCopiedId: string | null;
  connected: boolean;
  onPullActivity: (activity: LiveActivityRecord) => void;
  onPushActivity: (activity: LiveActivityRecord) => void;
  onCoUseActivity: (activity: LiveActivityRecord) => void;
  onCopyClip: (entry: ClipboardEntry) => void;
  onPushClipText: (text: string) => void;
  onDeleteClip: (id: string) => void;
  onClearClip: () => void;
  onSendClipToPicker: (payload: UniversalHandoffPayload) => void;
}) {
  const { t } = useI18n();
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [clipInput, setClipInput] = useState("");

  const handleClipSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!clipInput.trim()) return;
    onPushClipText(clipInput.trim());
    setClipInput("");
  };

  return (
    <section
      aria-label={t("handoff.dock_title")}
      className="space-y-3 rounded-2xl border border-white/10 bg-zinc-950/70 p-3 backdrop-blur-md"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[11px] font-medium ${
              connected ? "bg-emerald-500/15 text-emerald-300" : "bg-zinc-800/80 text-zinc-400"
            }`}
          >
            <span className={`h-1.5 w-1.5 rounded-full ${connected ? "bg-emerald-400" : "bg-zinc-500"}`} />
            {connected ? t("handoff.dock_live") : t("handoff.dock_offline")}
          </span>

          {activities.length === 0 ? (
            <span className="text-xs text-zinc-500">{t("handoff.dock_empty")}</span>
          ) : (
            activities.map((act) => (
              <div
                key={act.id}
                className="flex items-center gap-1.5 rounded-xl border border-white/10 bg-zinc-900/70 px-2.5 py-1.5 text-xs"
              >
                {activityIcon(act.kind)}
                <span className="max-w-[140px] truncate font-medium text-zinc-100">{act.title}</span>
                {act.device_name && <span className="hidden text-[10px] text-zinc-500 sm:inline">{act.device_name}</span>}
                <button
                  type="button"
                  title={t("handoff.pull_here")}
                  aria-label={`${t("handoff.pull_here")}: ${act.title}`}
                  onClick={() => onPullActivity(act)}
                  className="rounded-lg p-1 text-zinc-400 hover:bg-white/10 hover:text-sky-300"
                >
                  <ArrowDownToLine className="h-3 w-3" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  title={t("handoff.push")}
                  aria-label={`${t("handoff.push")}: ${act.title}`}
                  onClick={() => onPushActivity(act)}
                  className="rounded-lg p-1 text-zinc-400 hover:bg-white/10 hover:text-sky-300"
                >
                  <Send className="h-3 w-3" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  title={t("handoff.co_use")}
                  aria-label={`${t("handoff.co_use")}: ${act.title}`}
                  onClick={() => onCoUseActivity(act)}
                  className="rounded-lg p-1 text-zinc-400 hover:bg-white/10 hover:text-violet-300"
                >
                  <Users className="h-3 w-3" aria-hidden="true" />
                </button>
              </div>
            ))
          )}
        </div>

        <button
          type="button"
          aria-expanded={drawerOpen}
          onClick={() => setDrawerOpen((v) => !v)}
          className="inline-flex items-center gap-1.5 rounded-xl border border-white/10 bg-zinc-900/80 px-3 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-800"
        >
          <Clipboard className="h-3.5 w-3.5 text-sky-400" aria-hidden="true" />
          <span>{t("handoff.clipboard_title")}</span>
          <span className="rounded-full bg-white/10 px-1.5 py-0.5 font-mono text-[10px] text-zinc-300">
            {clipboardEntries.length}
          </span>
        </button>
      </div>

      {drawerOpen && (
        <div className="space-y-2.5 border-t border-white/10 pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <form onSubmit={handleClipSubmit} className="flex flex-1 gap-2">
              <input
                value={clipInput}
                onChange={(e) => setClipInput(e.target.value)}
                placeholder={t("handoff.clipboard_placeholder")}
                className="flex-1 rounded-xl border border-white/10 bg-zinc-900/80 px-3 py-1.5 text-xs text-white placeholder-zinc-500"
              />
              <button
                type="submit"
                className="rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-zinc-950 hover:bg-sky-400"
              >
                {t("handoff.clipboard_add")}
              </button>
            </form>
            {clipboardEntries.length > 0 && (
              <button
                type="button"
                onClick={onClearClip}
                className="rounded-xl border border-white/10 bg-zinc-900 px-2.5 py-1.5 text-[11px] text-zinc-400 hover:text-rose-300"
              >
                {t("handoff.clipboard_clear")}
              </button>
            )}
          </div>

          {filterWarning && (
            <div role="alert" className="flex items-center gap-2 rounded-xl border border-amber-400/30 bg-amber-500/10 px-3 py-2 text-xs text-amber-200">
              <ShieldAlert className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{t("handoff.privacy_blocked", { reason: filterWarning })}</span>
            </div>
          )}

          {clipboardEntries.length === 0 ? (
            <p className="text-xs text-zinc-500">{t("handoff.clipboard_empty")}</p>
          ) : (
            <ul className="grid max-h-48 grid-cols-1 gap-1.5 overflow-y-auto sm:grid-cols-2">
              {clipboardEntries.map((entry) => (
                <li
                  key={entry.id}
                  className="flex items-center justify-between gap-2 rounded-xl border border-white/5 bg-zinc-900/60 px-3 py-2 text-xs"
                >
                  <div className="min-w-0">
                    <div className="truncate text-zinc-100">{entry.text}</div>
                    <div className="text-[10px] text-zinc-500">
                      {entry.source_device_name ?? "Device"}
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-1">
                    <button
                      type="button"
                      aria-label={t("common.copy")}
                      onClick={() => onCopyClip(entry)}
                      className="rounded-lg p-1 text-zinc-400 hover:bg-white/10 hover:text-sky-300"
                    >
                      {lastCopiedId === entry.id ? (
                        <Check className="h-3.5 w-3.5 text-emerald-400" aria-hidden="true" />
                      ) : (
                        <Copy className="h-3.5 w-3.5" aria-hidden="true" />
                      )}
                    </button>
                    <button
                      type="button"
                      aria-label={t("handoff.send_to_device")}
                      onClick={() =>
                        onSendClipToPicker({
                          kind: "clipboard_text",
                          title: entry.text.slice(0, 60),
                          clipboard_text: entry.text,
                        })
                      }
                      className="rounded-lg p-1 text-zinc-400 hover:bg-white/10 hover:text-sky-300"
                    >
                      <Send className="h-3.5 w-3.5" aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label={t("handoff.delete")}
                      onClick={() => onDeleteClip(entry.id)}
                      className="rounded-lg p-1 text-zinc-500 hover:bg-white/10 hover:text-rose-300"
                    >
                      <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </section>
  );
}
