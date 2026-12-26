import { useEffect, useId, useState } from "react";
import { createPortal } from "react-dom";
import { X, Sliders, Shield, Sparkles, Filter, RefreshCw, KeyRound, LogOut, CheckCircle2, AlertCircle } from "lucide-react";
import {
  ALL_SPONSOR_CATEGORIES,
  SPONSOR_CATEGORY_META,
  type SponsorAction,
  type SponsorCategory,
  type VideoAuthStatus,
  type VideoCodecPref,
  type VideoQualityCap,
  type VideoRuntimeConfigInfo,
  type VideoSettingsConfig,
} from "../../media/videoTypes";

export interface VideoSettingsModalProps {
  open: boolean;
  settings: VideoSettingsConfig;
  runtimeConfig: VideoRuntimeConfigInfo | null;
  sidecarOk: boolean | null;
  authStatus: VideoAuthStatus | null;
  onClose: () => void;
  onChange: (next: VideoSettingsConfig) => void;
  onSave: (next: VideoSettingsConfig) => Promise<void> | void;
  onRefreshRules: () => Promise<void> | void;
  onSyncAuth: (payload: { token_json?: string; device_code?: string; sync_across_devices: boolean }) => Promise<void> | void;
  onSignOutAuth: () => Promise<void> | void;
}

const QUALITY_OPTIONS: VideoQualityCap[] = ["auto", "480p", "720p", "1080p", "1440p", "2160p"];
const CODEC_OPTIONS: VideoCodecPref[] = ["auto", "av1", "vp9", "h264"];
const SPEED_OPTIONS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3];
const SPONSOR_ACTION_OPTIONS: Array<{ value: SponsorAction; label: string }> = [
  { value: "auto_skip", label: "Auto-Skip" },
  { value: "toast", label: "Skip Toast" },
  { value: "marker", label: "Timeline Marker" },
  { value: "off", label: "Off" },
];

function ToggleRow({ label, hint, checked, onToggle }: { label: string; hint?: string; checked: boolean; onToggle: (v: boolean) => void }) {
  return (
    <label className="flex cursor-pointer items-center justify-between gap-3 rounded-xl border border-border bg-surface-2/70 px-3 py-2 hover:bg-surface-2">
      <div className="min-w-0">
        <div className="font-medium text-text">{label}</div>
        {hint && <div className="text-[10px] text-text-muted">{hint}</div>}
      </div>
      <input
        type="checkbox"
        checked={checked}
        onChange={(e) => onToggle(e.target.checked)}
        className="h-4 w-4 accent-emerald-500"
      />
    </label>
  );
}

export function VideoSettingsModal({
  open,
  settings,
  runtimeConfig,
  sidecarOk,
  authStatus,
  onClose,
  onChange,
  onSave,
  onRefreshRules,
  onSyncAuth,
  onSignOutAuth,
}: VideoSettingsModalProps) {
  const [kwInput, setKwInput] = useState("");
  const [chInput, setChInput] = useState("");
  const [tokenInput, setTokenInput] = useState("");
  const [deviceCodeInput, setDeviceCodeInput] = useState("");
  const titleId = useId();
  const [refreshing, setRefreshing] = useState(false);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  const update = (patch: Partial<VideoSettingsConfig>) => onChange({ ...settings, ...patch });
  const updateSponsorAction = (category: SponsorCategory, action: SponsorAction) =>
    update({ sponsorActions: { ...settings.sponsorActions, [category]: action } });

  const addBlockItem = (key: "blockedKeywords" | "blockedChannels", raw: string, reset: (v: string) => void) => {
    const val = raw.trim();
    if (!val || settings[key].includes(val)) return;
    update({ [key]: [...settings[key], val] });
    reset("");
  };

  const removeBlockItem = (key: "blockedKeywords" | "blockedChannels", val: string) => {
    update({ [key]: settings[key].filter((x) => x !== val) });
  };

  const handleRefresh = async () => {
    setRefreshing(true);
    try {
      await onRefreshRules();
    } finally {
      setRefreshing(false);
    }
  };

  const glassClass = settings.liquidGlassEnabled
    ? "border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] backdrop-blur-xl shadow-2xl"
    : "border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] shadow-2xl";

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className={`flex max-h-[90vh] w-full max-w-3xl flex-col overflow-hidden rounded-2xl border text-xs text-[var(--faserf-text)] ${glassClass}`}
      >
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--faserf-border)] px-5 py-3.5">
          <div className="flex items-center gap-2">
            <Sliders className="h-4 w-4 text-emerald-400" />
            <h3 id={titleId} className="text-sm font-semibold">Video Hub Settings</h3>
            {runtimeConfig?.version && (
              <span className="rounded-full border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 font-mono text-[10px] text-ok">
                Rules v{runtimeConfig.version}
              </span>
            )}
            <span
              className={`flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-medium ${
                sidecarOk === true
                  ? "bg-emerald-500/15 text-ok"
                  : sidecarOk === false
                    ? "bg-amber-500/15 text-warn"
                    : "bg-surface-2 text-text-muted"
              }`}
            >
              {sidecarOk === true ? <CheckCircle2 className="h-3 w-3" /> : <AlertCircle className="h-3 w-3" />}
              {sidecarOk === true ? "Sidecar OK" : sidecarOk === false ? "Sidecar Offline" : "Sidecar ?"}
            </span>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void handleRefresh()}
              disabled={refreshing}
              className="flex items-center gap-1 rounded-lg border border-border-strong bg-surface-2/70 px-2.5 py-1 hover:bg-surface-3/80 disabled:opacity-50"
            >
              <RefreshCw className={`h-3 w-3 ${refreshing ? "faserf-nonlinear-spin" : ""}`} /> Refresh Rules
            </button>
            <button type="button" onClick={onClose} aria-label="Close video settings" className="rounded-lg p-1 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        <div className="flex-1 space-y-5 overflow-y-auto p-5">
          {/* Playback & Quality */}
          <section className="space-y-2.5">
            <h4 className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              <Sliders className="h-3.5 w-3.5 text-emerald-400" /> Playback &amp; Quality
            </h4>
            <div className="grid gap-2.5 sm:grid-cols-3">
              <label className="space-y-1">
                <span className="text-[11px] text-text-muted">Quality Cap</span>
                <select
                  aria-label="Quality Cap"
                  value={settings.qualityCap}
                  onChange={(e) => update({ qualityCap: e.target.value as VideoQualityCap })}
                  className="w-full rounded-lg border border-border-strong bg-overlay/70 px-2.5 py-1.5 text-xs"
                >
                  {QUALITY_OPTIONS.map((q) => <option key={q} value={q}>{q === "auto" ? "Auto" : q}</option>)}
                </select>
              </label>
              <label className="space-y-1">
                <span className="text-[11px] text-text-muted">Preferred Codec</span>
                <select
                  aria-label="Preferred Codec"
                  value={settings.codecPreference}
                  onChange={(e) => update({ codecPreference: e.target.value as VideoCodecPref })}
                  className="w-full rounded-lg border border-border-strong bg-overlay/70 px-2.5 py-1.5 text-xs"
                >
                  {CODEC_OPTIONS.map((c) => <option key={c} value={c}>{c.toUpperCase()}</option>)}
                </select>
              </label>
              <label className="space-y-1">
                <span className="text-[11px] text-text-muted">Default Speed</span>
                <select
                  aria-label="Default Speed"
                  value={String(settings.defaultSpeed)}
                  onChange={(e) => update({ defaultSpeed: Number(e.target.value) })}
                  className="w-full rounded-lg border border-border-strong bg-overlay/70 px-2.5 py-1.5 text-xs"
                >
                  {SPEED_OPTIONS.map((s) => <option key={s} value={String(s)}>{s}x</option>)}
                </select>
              </label>
            </div>
            <div className="grid gap-2 sm:grid-cols-2">
              <ToggleRow label="Force 4K" hint="Prefer 2160p streams when available" checked={settings.force4k} onToggle={(v) => update({ force4k: v })} />
              <ToggleRow label="Force HDR" hint="Prefer HDR10/HLG formats" checked={settings.forceHdr} onToggle={(v) => update({ forceHdr: v })} />
              <ToggleRow label="Force Original Audio" hint="Avoid auto-dubbed audio tracks" checked={settings.forceOriginalAudio} onToggle={(v) => update({ forceOriginalAudio: v })} />
              <ToggleRow label="Pitch Lock" hint="Preserve vocal pitch on speed changes" checked={settings.pitchLock} onToggle={(v) => update({ pitchLock: v })} />
            </div>
          </section>

          {/* SponsorBlock 9 categories */}
          <section className="space-y-2.5">
            <h4 className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              <Shield className="h-3.5 w-3.5 text-emerald-400" /> SponsorBlock (9 Categories)
            </h4>
            <ToggleRow
              label="Enable SponsorBlock"
              hint="Skip, prompt, or mark community-submitted segments"
              checked={settings.sponsorBlockEnabled}
              onToggle={(v) => update({ sponsorBlockEnabled: v })}
            />
            <div className={`grid gap-2 sm:grid-cols-3 ${settings.sponsorBlockEnabled ? "" : "opacity-50"}`}>
              {ALL_SPONSOR_CATEGORIES.map((cat) => {
                const meta = SPONSOR_CATEGORY_META[cat];
                return (
                  <div key={cat} className="space-y-1 rounded-xl border border-border bg-overlay/50 p-2.5">
                    <div className="flex items-center gap-1.5 text-[11px] font-medium">
                      <span className="h-2 w-2 rounded-full" style={{ backgroundColor: meta.color }} />
                      <span className="truncate">{meta.label}</span>
                    </div>
                    <select
                      aria-label={`SponsorBlock ${cat}`}
                      value={settings.sponsorActions[cat]}
                      disabled={!settings.sponsorBlockEnabled}
                      onChange={(e) => updateSponsorAction(cat, e.target.value as SponsorAction)}
                      className="w-full rounded-lg border border-border-strong bg-bg px-2 py-1 text-[11px]"
                    >
                      {SPONSOR_ACTION_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
                    </select>
                  </div>
                );
              })}
            </div>
          </section>

          {/* DeArrow & RYD */}
          <section className="space-y-2.5">
            <h4 className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              <Sparkles className="h-3.5 w-3.5 text-emerald-400" /> DeArrow &amp; Return YouTube Dislike
            </h4>
            <div className="grid gap-2 sm:grid-cols-2">
              <ToggleRow label="Enable DeArrow" hint="Community anti-clickbait overrides" checked={settings.deArrowEnabled} onToggle={(v) => update({ deArrowEnabled: v })} />
              <ToggleRow label="Return YouTube Dislike (RYD)" hint="Show like/dislike ratio bar" checked={settings.rydEnabled} onToggle={(v) => update({ rydEnabled: v })} />
              <ToggleRow label="DeArrow Titles" checked={settings.deArrowTitles} onToggle={(v) => update({ deArrowTitles: v })} />
              <ToggleRow label="DeArrow Thumbnails" checked={settings.deArrowThumbnails} onToggle={(v) => update({ deArrowThumbnails: v })} />
            </div>
          </section>

          {/* Content Filters */}
          <section className="space-y-2.5">
            <h4 className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              <Filter className="h-3.5 w-3.5 text-emerald-400" /> Content Filters &amp; Feed
            </h4>
            <div className="grid gap-2 sm:grid-cols-3">
              <ToggleRow label="Hide Shorts" checked={settings.hideShorts} onToggle={(v) => update({ hideShorts: v })} />
              <ToggleRow label="Hide Live" checked={settings.hideLive} onToggle={(v) => update({ hideLive: v })} />
              <ToggleRow label="Disable Auto Feed Refresh" checked={settings.disableAutoFeedRefresh} onToggle={(v) => update({ disableAutoFeedRefresh: v })} />
            </div>
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="space-y-1.5 rounded-xl border border-border bg-overlay/50 p-3">
                <div className="text-[11px] font-medium text-text-muted">Blocked Keywords</div>
                <div className="flex gap-1.5">
                  <input
                    type="text"
                    value={kwInput}
                    onChange={(e) => setKwInput(e.target.value)}
                    placeholder="Add keyword..."
                    className="min-w-0 flex-1 rounded-lg border border-border bg-overlay/60 px-2 py-1 text-[11px]"
                  />
                  <button type="button" onClick={() => addBlockItem("blockedKeywords", kwInput, setKwInput)} className="rounded-lg bg-surface-3/80 px-2.5 py-1 hover:bg-surface-3">Add</button>
                </div>
                <div className="flex flex-wrap gap-1">
                  {settings.blockedKeywords.map((kw) => (
                    <button key={kw} type="button" onClick={() => removeBlockItem("blockedKeywords", kw)} className="rounded-full bg-rose-500/15 px-2 py-0.5 text-[10px] text-err hover:bg-rose-500/25">
                      {kw} ×
                    </button>
                  ))}
                </div>
              </div>
              <div className="space-y-1.5 rounded-xl border border-border bg-overlay/50 p-3">
                <div className="text-[11px] font-medium text-text-muted">Blocked Channels</div>
                <div className="flex gap-1.5">
                  <input
                    type="text"
                    value={chInput}
                    onChange={(e) => setChInput(e.target.value)}
                    placeholder="Add channel..."
                    className="min-w-0 flex-1 rounded-lg border border-border bg-overlay/60 px-2 py-1 text-[11px]"
                  />
                  <button type="button" onClick={() => addBlockItem("blockedChannels", chInput, setChInput)} className="rounded-lg bg-surface-3/80 px-2.5 py-1 hover:bg-surface-3">Add</button>
                </div>
                <div className="flex flex-wrap gap-1">
                  {settings.blockedChannels.map((ch) => (
                    <button key={ch} type="button" onClick={() => removeBlockItem("blockedChannels", ch)} className="rounded-full bg-rose-500/15 px-2 py-0.5 text-[10px] text-err hover:bg-rose-500/25">
                      {ch} ×
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </section>

          {/* Experience & Cross-Device Sync */}
          <section className="space-y-2.5">
            <h4 className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              <KeyRound className="h-3.5 w-3.5 text-emerald-400" /> Experience &amp; YouTube OAuth Sync
            </h4>
            <div className="grid gap-2 sm:grid-cols-2">
              <ToggleRow label="Liquid Glass Surfaces" checked={settings.liquidGlassEnabled} onToggle={(v) => update({ liquidGlassEnabled: v })} />
              <ToggleRow label="Auto-Enter PiP" hint="Enter Picture-in-Picture when tab hides" checked={settings.pipAutoEnter} onToggle={(v) => update({ pipAutoEnter: v })} />
              <ToggleRow label="Incognito Mode" hint="Do not record local/synced history" checked={settings.incognitoMode} onToggle={(v) => update({ incognitoMode: v })} />
              <ToggleRow label="Cross-Device Auth Sync" hint="Share YouTube OAuth session across fleet" checked={settings.syncAuthAcrossDevices} onToggle={(v) => update({ syncAuthAcrossDevices: v })} />
            </div>

            <div className="space-y-2 rounded-xl border border-border bg-overlay/50 p-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="font-medium text-text">
                  {authStatus?.authenticated
                    ? `Synced: ${authStatus.account_name || authStatus.account_email || "YouTube Account"}`
                    : "Not signed in to YouTube across devices"}
                </span>
                {authStatus?.authenticated && (
                  <button
                    type="button"
                    onClick={() => void onSignOutAuth()}
                    className="flex items-center gap-1 rounded-lg bg-rose-500/15 px-2.5 py-1 text-err hover:bg-rose-500/25"
                  >
                    <LogOut className="h-3 w-3" /> Sign Out Everywhere
                  </button>
                )}
              </div>
              <div className="grid gap-2 sm:grid-cols-2">
                <input
                  type="text"
                  value={deviceCodeInput}
                  onChange={(e) => setDeviceCodeInput(e.target.value)}
                  placeholder="Device code (e.g. ABCD-EFGH)"
                  className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 font-mono text-[11px]"
                />
                <input
                  type="password"
                  value={tokenInput}
                  onChange={(e) => setTokenInput(e.target.value)}
                  placeholder="Or paste OAuth Token JSON..."
                  className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 font-mono text-[11px]"
                />
              </div>
              <button
                type="button"
                onClick={() => {
                  if (!tokenInput.trim() && !deviceCodeInput.trim()) return;
                  void onSyncAuth({
                    token_json: tokenInput.trim() || undefined,
                    device_code: deviceCodeInput.trim() || undefined,
                    sync_across_devices: settings.syncAuthAcrossDevices,
                  });
                  setTokenInput("");
                  setDeviceCodeInput("");
                }}
                className="rounded-lg bg-emerald-500 px-3 py-1.5 font-semibold text-on-accent hover:bg-emerald-400"
              >
                Sync YouTube Account
              </button>
            </div>
          </section>
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-border px-5 py-3">
          <button type="button" onClick={onClose} className="rounded-xl border border-border-strong px-3.5 py-1.5 hover:bg-surface-2">Close</button>
          <button
            type="button"
            onClick={() => void onSave(settings)}
            className="rounded-xl bg-emerald-500 px-4 py-1.5 font-semibold text-on-accent hover:bg-emerald-400"
          >
            Save Settings
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
