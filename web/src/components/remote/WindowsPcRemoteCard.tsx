// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import {
  BatteryCharging,
  Bell,
  Camera,
  Cpu,
  Lock,
  Monitor,
  MousePointer2,
  RefreshCw,
  Send,
  ShieldAlert,
  ShieldCheck,
  Terminal,
  VolumeX,
} from "lucide-react";

export type RemotePolicyTier = "TIER_0_READ" | "TIER_1_INTERACTIVE" | "TIER_2_PRIVILEGED";
export type RemotePolicyMode = "DISABLED" | "LOCAL_PROMPT" | "PAIRED_TOKEN" | "TELEGRAM_APPROVAL";

export interface WindowsPcStatus {
  online: boolean;
  hostname?: string;
  version?: string;
  protocol_version?: number;
  native_ha_connected?: boolean;
  capabilities?: string[];
}

export interface WindowsPcVitals {
  ram_percent?: number;
  battery_percent?: number | null;
  ac_online?: boolean;
  battery_saver?: boolean;
  active_window_title?: string;
  focus_assist_busy?: boolean;
}

export interface WindowsPcRemoteCardProps {
  hostId: string;
  hostName?: string;
  status?: WindowsPcStatus | null;
  vitals?: WindowsPcVitals | null;
  policyTier?: RemotePolicyTier;
  policyMode?: RemotePolicyMode;
  approvalRequired?: boolean;
  approvalMessage?: string;
  screenshotUrl?: string | null;
  busyAction?: string | null;
  onScreenshot?: () => void | Promise<void>;
  onLock?: () => void | Promise<void>;
  onMute?: () => void | Promise<void>;
  onSendToast?: (message: string, title?: string) => void | Promise<void>;
  onOpenPanel?: (panel: "touchpad" | "shell") => void;
  onRefresh?: () => void | Promise<void>;
}

const TIER_STYLES: Record<RemotePolicyTier, string> = {
  TIER_0_READ: "border-emerald-500/40 bg-emerald-500/10 text-ok",
  TIER_1_INTERACTIVE: "border-sky-500/40 bg-sky-500/10 text-sky-300",
  TIER_2_PRIVILEGED: "border-amber-500/40 bg-amber-500/10 text-warn",
};

const TIER_LABELS: Record<RemotePolicyTier, string> = {
  TIER_0_READ: "Tier 0 · Read",
  TIER_1_INTERACTIVE: "Tier 1 · Interactive",
  TIER_2_PRIVILEGED: "Tier 2 · Privileged",
};

export function WindowsPcRemoteCard({
  hostId,
  hostName,
  status,
  vitals,
  policyTier = "TIER_2_PRIVILEGED",
  policyMode = "TELEGRAM_APPROVAL",
  approvalRequired = false,
  approvalMessage,
  screenshotUrl = null,
  busyAction = null,
  onScreenshot,
  onLock,
  onMute,
  onSendToast,
  onOpenPanel,
  onRefresh,
}: WindowsPcRemoteCardProps) {
  const [showToastForm, setShowToastForm] = useState(false);
  const [toastTitle, setToastTitle] = useState("Smart Home Launcher");
  const [toastBody, setToastBody] = useState("");

  const isOnline = status?.online ?? false;
  const displayName = hostName || status?.hostname || hostId;
  const actionsDisabled = !isOnline || Boolean(busyAction);
  const ramPct = typeof vitals?.ram_percent === "number" ? `${Math.round(vitals.ram_percent)}%` : "—";
  const powerLabel =
    typeof vitals?.battery_percent === "number"
      ? `${vitals.battery_percent}%${vitals.ac_online ? " · AC" : ""}`
      : vitals?.ac_online === false
        ? "Battery"
        : "AC Power";

  const handleToastSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const message = toastBody.trim();
    if (!message || !onSendToast) return;
    await onSendToast(message, toastTitle.trim() || undefined);
    setToastBody("");
    setShowToastForm(false);
  };

  return (
    <section
      aria-label={`Windows PC Remote: ${displayName}`}
      className="rounded-2xl border border-border bg-surface/50 p-5 space-y-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border border-border bg-bg/70">
            <Monitor className="h-4 w-4 text-sky-400" aria-hidden="true" />
          </div>
          <div className="min-w-0">
            <h2 className="flex items-center gap-2 truncate text-sm font-semibold text-text">
              <span className="truncate">{displayName}</span>
              <span
                data-testid="windows-pc-status-dot"
                className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-medium ${
                  isOnline ? "bg-emerald-500/15 text-ok" : "bg-rose-500/15 text-err"
                }`}
              >
                <span className={`h-1.5 w-1.5 rounded-full ${isOnline ? "bg-emerald-400" : "bg-rose-400"}`} />
                {isOnline ? "Online" : "Offline"}
              </span>
            </h2>
            <p className="truncate font-mono text-[11px] text-text-muted">
              {hostId}
              {status?.version ? ` · v${status.version}` : ""}
              {status?.native_ha_connected ? " · HA Connected" : ""}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <span
            data-testid="windows-pc-policy-badge"
            className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-[10px] font-semibold ${TIER_STYLES[policyTier]}`}
          >
            <ShieldCheck className="h-3 w-3" aria-hidden="true" />
            {TIER_LABELS[policyTier]} · {policyMode}
          </span>
          {onRefresh && (
            <button
              type="button"
              onClick={() => void onRefresh()}
              disabled={Boolean(busyAction)}
              aria-label="Refresh Windows PC status"
              className="rounded-lg border border-border bg-bg/70 p-1.5 text-text-muted hover:bg-surface-2 hover:text-text disabled:opacity-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${busyAction === "refresh" ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      {approvalRequired && (
        <div
          role="alert"
          data-testid="windows-pc-approval-banner"
          className="flex items-start gap-2.5 rounded-xl border border-amber-500/40 bg-amber-500/10 px-3.5 py-2.5 text-xs text-warn"
        >
          <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <div className="space-y-0.5">
            <p className="font-semibold">Approval Required ({policyMode})</p>
            <p className="text-[11px] text-text-muted">
              {approvalMessage ||
                "Privileged Tier 2 actions on this Windows PC require explicit Telegram or local confirmation before execution."}
            </p>
          </div>
        </div>
      )}

      <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
        <div className="rounded-xl border border-border bg-bg/60 p-3">
          <div className="flex items-center gap-1.5 text-[10px] uppercase tracking-wide text-text-muted">
            <Cpu className="h-3 w-3" aria-hidden="true" />
            RAM Usage
          </div>
          <p className="mt-1 text-sm font-semibold text-text" data-testid="windows-pc-ram">
            {ramPct}
          </p>
        </div>

        <div className="rounded-xl border border-border bg-bg/60 p-3">
          <div className="flex items-center gap-1.5 text-[10px] uppercase tracking-wide text-text-muted">
            <BatteryCharging className="h-3 w-3" aria-hidden="true" />
            Power
          </div>
          <p className="mt-1 text-sm font-semibold text-text" data-testid="windows-pc-power">
            {powerLabel}
            {vitals?.battery_saver ? " (Saver)" : ""}
          </p>
        </div>

        <div className="col-span-2 rounded-xl border border-border bg-bg/60 p-3 sm:col-span-1">
          <div className="text-[10px] uppercase tracking-wide text-text-muted">Active Window</div>
          <p className="mt-1 truncate text-xs font-medium text-text" data-testid="windows-pc-window">
            {vitals?.active_window_title || (vitals?.focus_assist_busy ? "Focus Assist Active" : "Idle")}
          </p>
        </div>
      </div>

      {screenshotUrl && (
        <div className="overflow-hidden rounded-xl border border-border bg-bg/80">
          <img
            src={screenshotUrl}
            alt={`Latest screenshot from ${displayName}`}
            className="max-h-56 w-full object-contain"
          />
        </div>
      )}

      <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => void onScreenshot?.()}
          aria-label="Capture screenshot"
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <Camera className="h-3.5 w-3.5" aria-hidden="true" />
          Screenshot
        </button>

        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => void onLock?.()}
          aria-label="Lock Windows PC"
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-amber-500/30 bg-amber-950/30 px-3 py-2 text-xs font-medium text-warn hover:bg-amber-900/40 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <Lock className="h-3.5 w-3.5" aria-hidden="true" />
          Lock
        </button>

        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => void onMute?.()}
          aria-label="Mute Windows PC"
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <VolumeX className="h-3.5 w-3.5" aria-hidden="true" />
          Mute
        </button>

        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => setShowToastForm((prev) => !prev)}
          aria-label="Send Toast"
          className={`inline-flex items-center justify-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-50 ${
            showToastForm
              ? "border-sky-500/60 bg-sky-500/20 text-sky-200"
              : "border-border bg-bg/70 text-text hover:bg-surface-2"
          }`}
        >
          <Bell className="h-3.5 w-3.5" aria-hidden="true" />
          Send Toast
        </button>

        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => onOpenPanel?.("touchpad")}
          aria-label="Open Touchpad panel"
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <MousePointer2 className="h-3.5 w-3.5" aria-hidden="true" />
          Touchpad
        </button>

        <button
          type="button"
          disabled={actionsDisabled}
          onClick={() => onOpenPanel?.("shell")}
          aria-label="Open Shell panel"
          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs font-medium text-text hover:bg-surface-2 disabled:cursor-not-allowed disabled:opacity-50"
        >
          <Terminal className="h-3.5 w-3.5" aria-hidden="true" />
          Shell
        </button>
      </div>

      {showToastForm && (
        <form className="space-y-2 rounded-xl border border-border bg-bg/60 p-3" onSubmit={(e) => void handleToastSubmit(e)}>
          <input
            value={toastTitle}
            onChange={(e) => setToastTitle(e.target.value)}
            placeholder="Toast title"
            aria-label="Toast title"
            className="w-full rounded-lg border border-border bg-bg/80 px-2.5 py-1.5 text-xs text-text outline-none focus:border-sky-400"
          />
          <div className="flex gap-2">
            <input
              value={toastBody}
              onChange={(e) => setToastBody(e.target.value)}
              placeholder="Notification message..."
              aria-label="Toast message"
              className="flex-1 rounded-lg border border-border bg-bg/80 px-2.5 py-1.5 text-xs text-text outline-none focus:border-sky-400"
            />
            <button
              type="submit"
              disabled={!toastBody.trim() || actionsDisabled}
              aria-label="Submit toast notification"
              className="inline-flex items-center gap-1 rounded-lg bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
            >
              <Send className="h-3.5 w-3.5" aria-hidden="true" />
              Send
            </button>
          </div>
        </form>
      )}
    </section>
  );
}
