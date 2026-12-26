// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Lock, Radio, Shield, Sparkles, X } from "lucide-react";
import {
  approveSessionGuest,
  buildShareUrl,
  createSharedSession,
  endSharedSession,
  kickSessionGuest,
  rotateSharedSessionLink,
  updateSessionGuestPermissions,
} from "../../lib/sharedSessionApi";
import {
  DEFAULT_GUEST_PERMISSIONS,
  PERMISSION_META,
  SESSION_APP_OPTIONS,
  getAppKindBadge,
  type PlaybackMode,
  type QueueMode,
  type SharedSessionAppKind,
  type SharedSessionPermissions,
  type SharedSessionState,
} from "../../lib/sharedSessionTypes";
import { SessionHostActivePanel } from "./SessionHostActivePanel";

export function CreateSharedSessionModal({
  open,
  onClose,
  initialSession,
  initialAppKind = "music_hub",
  initialTitle = "Music Hub Jam",
  onCreated,
  onEnded,
}: {
  open: boolean;
  onClose: () => void;
  initialSession?: SharedSessionState | null;
  initialAppKind?: SharedSessionAppKind;
  initialTitle?: string;
  onCreated?: (session: SharedSessionState) => void;
  onEnded?: (sessionId: string) => void;
}) {
  const [title, setTitle] = useState(initialTitle);
  const [appKind, setAppKind] = useState<SharedSessionAppKind>(initialAppKind);
  const [playbackMode, setPlaybackMode] = useState<PlaybackMode>("host_speaker");
  const [queueMode, setQueueMode] = useState<QueueMode>("round_robin");
  const [password, setPassword] = useState("");
  const [maxParticipants, setMaxParticipants] = useState(12);
  const [knockToJoin, setKnockToJoin] = useState(false);
  const [voteToSkipPercent, setVoteToSkipPercent] = useState(50);
  const [rateLimitPerMinute, setRateLimitPerMinute] = useState(10);
  const [permissions, setPermissions] = useState<SharedSessionPermissions>({ ...DEFAULT_GUEST_PERMISSIONS });
  const [session, setSession] = useState<SharedSessionState | null>(initialSession ?? null);
  const [busy, setBusy] = useState(false);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  if (!open) return null;

  const shareUrl = session ? (session.shareUrl || buildShareUrl(session.shareToken)) : "";

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const created = await createSharedSession({
        title: title.trim() || "Shared Session",
        appKind,
        playbackMode,
        queueMode,
        ...(password.trim() ? { password: password.trim() } : {}),
        maxParticipants: Math.min(50, Math.max(2, Number(maxParticipants) || 2)),
        knockToJoin,
        voteToSkipPercent: Math.min(100, Math.max(10, Number(voteToSkipPercent) || 50)),
        rateLimitPerMinute: Math.min(120, Math.max(1, Number(rateLimitPerMinute) || 10)),
        defaultPermissions: permissions,
      });
      setSession(created);
      onCreated?.(created);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create session");
    } finally {
      setBusy(false);
    }
  };

  const handleCopy = async () => {
    if (!shareUrl) return;
    try {
      await navigator.clipboard?.writeText(shareUrl);
    } catch {
      // Clipboard API may be unavailable in non-secure or test contexts
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1800);
  };

  const runSessionAction = async (fn: () => Promise<SharedSessionState>) => {
    setBusy(true);
    setError(null);
    try {
      setSession(await fn());
    } catch (err) {
      setError(err instanceof Error ? err.message : "Action failed");
    } finally {
      setBusy(false);
    }
  };

  const handleEnd = async () => {
    if (!session) return;
    setBusy(true);
    setError(null);
    try {
      await endSharedSession(session.sessionId);
      const endedId = session.sessionId;
      setSession(null);
      onEnded?.(endedId);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to end session");
    } finally {
      setBusy(false);
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-label={session ? "Manage Shared Session" : "Start Shared Session"}
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-4 backdrop-blur-sm"
    >
      <div className="flex max-h-[90vh] w-full max-w-2xl flex-col overflow-hidden rounded-3xl border border-border bg-bg shadow-2xl">
        <div className="flex items-center justify-between border-b border-border bg-surface/80 px-5 py-4">
          <div className="flex items-center gap-2.5">
            <span className="grid h-9 w-9 place-items-center rounded-2xl bg-[var(--faserf-accent-soft)] text-accent-text">
              <Radio className="h-4 w-4" aria-hidden="true" />
            </span>
            <div>
              <h2 className="text-sm font-semibold text-text">
                {session ? session.title : "Start Shared Session"}
              </h2>
              <p className="text-[11px] text-text-muted">
                {session
                  ? `${getAppKindBadge(session.appKind)} · ${session.participantCount}/${session.maxParticipants} joined`
                  : "Share a strictly scoped live link — no Hub login required"}
              </p>
            </div>
          </div>
          <button
            type="button"
            aria-label="Close session modal"
            onClick={onClose}
            className="grid h-9 w-9 place-items-center rounded-full border border-border bg-surface text-text-muted hover:bg-surface-2 hover:text-text"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-5">
          {error && (
            <div role="alert" className="mb-4 rounded-2xl border border-red-500/30 bg-red-500/10 px-3 py-2 text-xs text-err">
              {error}
            </div>
          )}

          {!session ? (
            <form id="create-shared-session-form" onSubmit={(e) => void handleCreate(e)} className="space-y-4">
              <div className="grid gap-3 sm:grid-cols-2">
                <label className="space-y-1 text-xs">
                  <span className="font-medium text-text-muted">Session Title</span>
                  <input value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Friday Night Jam" className="w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-text" />
                </label>
                <label className="space-y-1 text-xs">
                  <span className="font-medium text-text-muted">App / Type</span>
                  <select aria-label="App type" value={appKind} onChange={(e) => setAppKind(e.target.value as SharedSessionAppKind)} className="w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-text">
                    {SESSION_APP_OPTIONS.map((opt) => (
                      <option key={opt.kind} value={opt.kind}>{opt.label}</option>
                    ))}
                  </select>
                </label>
              </div>

              <div className="space-y-1.5">
                <span className="text-xs font-medium text-text-muted">Playback Mode</span>
                <div className="grid gap-2 sm:grid-cols-2">
                  {[
                    { id: "host_speaker" as const, title: "Host-Speaker Jam", desc: "Guests queue & control your speaker" },
                    { id: "synced" as const, title: "Synced Watch/Listen", desc: "Everyone streams in lockstep" },
                  ].map((mode) => (
                    <button
                      key={mode.id}
                      type="button"
                      onClick={() => setPlaybackMode(mode.id)}
                      className={`rounded-2xl border p-3 text-left transition ${
                        playbackMode === mode.id
                          ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent-soft)] text-text"
                          : "border-border bg-surface text-text-muted hover:bg-surface-2"
                      }`}
                    >
                      <div className="text-xs font-semibold text-text">{mode.title}</div>
                      <div className="text-[11px] text-text-muted">{mode.desc}</div>
                    </button>
                  ))}
                </div>
              </div>

              <div className="space-y-3 rounded-2xl border border-border bg-surface/60 p-3.5">
                <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
                  <Shield className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                  <span>Security & Smart Party Controls</span>
                </div>
                <div className="grid gap-3 sm:grid-cols-2">
                  <label className="space-y-1 text-xs">
                    <span className="flex items-center gap-1 text-text-muted"><Lock className="h-3 w-3" aria-hidden="true" /> Password / PIN (optional)</span>
                    <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Leave empty for open link" className="w-full rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
                  </label>
                  <label className="space-y-1 text-xs">
                    <span className="text-text-muted">Max Participants (2–50)</span>
                    <input type="number" min={2} max={50} value={maxParticipants} onChange={(e) => setMaxParticipants(Number(e.target.value))} className="w-full rounded-xl border border-border bg-bg px-3 py-1.5 text-xs tabular-nums text-text" />
                  </label>
                  <label className="space-y-1 text-xs">
                    <span className="text-text-muted">Vote-to-Skip Threshold (%)</span>
                    <input type="number" min={10} max={100} value={voteToSkipPercent} onChange={(e) => setVoteToSkipPercent(Number(e.target.value))} className="w-full rounded-xl border border-border bg-bg px-3 py-1.5 text-xs tabular-nums text-text" />
                  </label>
                  <label className="space-y-1 text-xs">
                    <span className="text-text-muted">Guest Rate Limit (actions/min)</span>
                    <input type="number" min={1} max={120} value={rateLimitPerMinute} onChange={(e) => setRateLimitPerMinute(Number(e.target.value))} className="w-full rounded-xl border border-border bg-bg px-3 py-1.5 text-xs tabular-nums text-text" />
                  </label>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                  <label className="flex cursor-pointer items-center gap-2 text-xs text-text">
                    <input type="checkbox" checked={knockToJoin} onChange={(e) => setKnockToJoin(e.target.checked)} className="h-4 w-4 rounded accent-[var(--faserf-accent)]" />
                    <span>Knock-to-Join (require host approval)</span>
                  </label>
                  <div className="flex items-center gap-1 rounded-xl border border-border bg-bg p-0.5 text-[11px]">
                    {(["round_robin", "fifo"] as const).map((m) => (
                      <button
                        key={m}
                        type="button"
                        onClick={() => setQueueMode(m)}
                        className={`rounded-lg px-2.5 py-1 font-medium transition ${queueMode === m ? "bg-[var(--faserf-accent-soft)] text-text" : "text-text-muted"}`}
                      >
                        {m === "round_robin" ? "Fair Round-Robin" : "FIFO Queue"}
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              <div className="space-y-2.5 rounded-2xl border border-border bg-surface/60 p-3.5">
                <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
                  <Sparkles className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                  <span>Guest Permissions</span>
                </div>
                <div className="grid gap-2 sm:grid-cols-3">
                  {PERMISSION_META.map((perm) => (
                    <label key={perm.key} className="flex cursor-pointer items-center gap-2 rounded-xl border border-border bg-bg/70 px-2.5 py-2 text-xs text-text">
                      <input type="checkbox" checked={permissions[perm.key]} onChange={() => setPermissions((p) => ({ ...p, [perm.key]: !p[perm.key] }))} className="h-3.5 w-3.5 rounded accent-[var(--faserf-accent)]" />
                      <span className="truncate">{perm.label}</span>
                    </label>
                  ))}
                </div>
              </div>
            </form>
          ) : (
            <SessionHostActivePanel
              session={session}
              shareUrl={shareUrl}
              busy={busy}
              copied={copied}
              onCopy={() => void handleCopy()}
              onRotate={() => void runSessionAction(() => rotateSharedSessionLink(session.sessionId))}
              onEnd={() => void handleEnd()}
              onApprove={(pid, approve) => void runSessionAction(() => approveSessionGuest(session.sessionId, pid, approve))}
              onKick={(pid) => void runSessionAction(() => kickSessionGuest(session.sessionId, pid))}
              onToggleGuestPerm={(pid, key, next) => void runSessionAction(() => updateSessionGuestPermissions(session.sessionId, pid, { [key]: next }))}
            />
          )}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-border bg-surface/80 px-5 py-3.5">
          <button type="button" onClick={onClose} className="rounded-xl border border-border bg-bg px-4 py-2 text-xs font-medium text-text hover:bg-surface-2">
            {session ? "Done" : "Cancel"}
          </button>
          {!session && (
            <button type="submit" form="create-shared-session-form" disabled={busy} className="rounded-xl bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-on-accent hover:opacity-90 disabled:opacity-50">
              {busy ? "Creating..." : "Create Session"}
            </button>
          )}
        </div>
      </div>
    </div>,
    document.body,
  );
}
