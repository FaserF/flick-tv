// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { AlertTriangle, Globe, Laptop, Smartphone, Tv } from "lucide-react";
import { sortDevicesForSwitcher } from "../lib/remoteSettingsApi";
import type {
  RemoteDeviceDescriptor,
  RemoteDevicePlatform,
  RemoteSettingsEntry,
  RemoteSettingsMutationRequest,
  RemoteSettingsPillar,
  RemoteSettingsSchema,
} from "../lib/remoteSettingsTypes";

const PILLAR_LABELS: Record<RemoteSettingsPillar, string> = {
  os_settings: "OS Settings",
  launcher_settings: "Launcher Settings",
  in_app_settings: "In-App Settings",
  updates: "Updates",
  about: "About",
};

const PLATFORM_LABELS: Record<RemoteDevicePlatform, string> = {
  android_phone: "Android Phone",
  android_tv: "Android TV",
  windows_desktop: "Windows",
  web_pwa: "Web App",
};

function PlatformIcon({ platform }: { platform: RemoteDevicePlatform }) {
  switch (platform) {
    case "android_tv":
      return <Tv className="h-3.5 w-3.5" aria-hidden="true" />;
    case "windows_desktop":
      return <Laptop className="h-3.5 w-3.5" aria-hidden="true" />;
    case "web_pwa":
      return <Globe className="h-3.5 w-3.5" aria-hidden="true" />;
    default:
      return <Smartphone className="h-3.5 w-3.5" aria-hidden="true" />;
  }
}

export function FleetDeviceSwitcherBar({
  devices,
  selectedDeviceId,
  syncStatusLabel,
  onSelectDevice,
}: {
  devices: RemoteDeviceDescriptor[];
  selectedDeviceId: string;
  syncStatusLabel?: string;
  onSelectDevice: (deviceId: string) => void;
}) {
  const ordered = sortDevicesForSwitcher(devices);
  return (
    <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]/40 p-3">
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold uppercase tracking-wide text-slate-300">Fleet Devices</span>
        {syncStatusLabel && (
          <span className="rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-[11px] font-medium text-emerald-300">
            {syncStatusLabel}
          </span>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        {ordered.map((dev) => {
          const selected = dev.deviceId === selectedDeviceId;
          const online = dev.online || dev.isLocal;
          return (
            <button
              key={dev.deviceId}
              type="button"
              onClick={() => onSelectDevice(dev.deviceId)}
              data-testid={`device-chip-${dev.deviceId}`}
              className={`inline-flex items-center gap-2 rounded-full border px-3 py-1.5 text-xs font-medium transition ${
                selected
                  ? "border-sky-400 bg-sky-500/20 text-white"
                  : "border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]/50 text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-surface-2)]"
              } ${online ? "" : "opacity-45"}`}
            >
              <span
                className={`h-2 w-2 rounded-full ${online ? "bg-emerald-400" : "bg-slate-400"}`}
                aria-hidden="true"
              />
              <PlatformIcon platform={dev.platform} />
              <span>{dev.isLocal ? `${dev.name} (This Web App)` : dev.name}</span>
              {!online && <span className="text-[10px] text-slate-400">Offline</span>}
            </button>
          );
        })}
      </div>
    </div>
  );
}

export function RemoteDeviceSettingsPanel({
  schema,
  loading,
  error,
  onMutate,
}: {
  schema: RemoteSettingsSchema | null;
  loading: boolean;
  error: string | null;
  onMutate: (req: RemoteSettingsMutationRequest) => void;
}) {
  const [activePillar, setActivePillar] = useState<RemoteSettingsPillar>("os_settings");
  const [confirmEntry, setConfirmEntry] = useState<RemoteSettingsEntry | null>(null);

  if (loading) {
    return <div className="rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]/40 p-6 text-sm text-[var(--faserf-text-muted)]">Loading remote device settings…</div>;
  }
  if (error && !schema) {
    return <div className="rounded-2xl border border-rose-500/30 bg-rose-500/10 p-4 text-sm text-rose-200">{error}</div>;
  }
  if (!schema) return null;

  const pillars = Array.from(new Set(schema.sections.map((s) => s.pillar)));
  const currentPillar = pillars.includes(activePillar) ? activePillar : (pillars[0] ?? "os_settings");
  const sections = schema.sections.filter((s) => s.pillar === currentPillar);

  const emitMutation = (entry: RemoteSettingsEntry, patch: Partial<RemoteSettingsMutationRequest> = {}) => {
    const requiresGate = Boolean(entry.destructive || entry.requiresConfirmation);
    if (requiresGate && !patch.confirmed) {
      setConfirmEntry(entry);
      return;
    }
    onMutate({
      requestId: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      targetDeviceId: schema.deviceId,
      entryId: entry.id,
      kind: entry.kind,
      ...patch,
    });
  };

  return (
    <div className="space-y-4" data-testid="remote-settings-panel">
      {error && (
        <div className="rounded-xl border border-amber-400/30 bg-amber-500/10 px-3 py-2 text-xs text-amber-200">
          {error}
        </div>
      )}
      <div className="flex flex-wrap gap-2">
        {pillars.map((pillar) => {
          const label =
            pillar === "os_settings"
              ? `${PLATFORM_LABELS[schema.platform]} Settings`
              : PILLAR_LABELS[pillar];
          const selected = pillar === currentPillar;
          return (
            <button
              key={pillar}
              type="button"
              onClick={() => setActivePillar(pillar)}
              className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                selected ? "bg-sky-500 text-white" : "bg-white/[0.06] text-slate-300 hover:bg-white/[0.1]"
              }`}
            >
              {label}
            </button>
          );
        })}
      </div>

      {sections.map((sec) => (
        <section key={sec.id} className="space-y-3 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]/40 p-4">
          <div>
            <h3 className="text-sm font-semibold text-white">{sec.title}</h3>
            {sec.subtitle && <p className="text-xs text-slate-400">{sec.subtitle}</p>}
          </div>
          {sec.groups.map((grp) => (
            <div key={grp.id} className="space-y-2 border-t border-[var(--faserf-border)]/60 pt-2">
              {grp.title && <h4 className="text-[11px] font-semibold uppercase tracking-wide text-sky-300">{grp.title}</h4>}
              {grp.entries.map((entry) => (
                <RemoteEntryRow
                  key={entry.id}
                  deviceName={schema.deviceName}
                  entry={entry}
                  onTrigger={emitMutation}
                />
              ))}
            </div>
          ))}
        </section>
      ))}

      {confirmEntry && typeof document !== "undefined" && createPortal(
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4"
          role="dialog"
          aria-modal="true"
        >
          <div className="w-full max-w-sm space-y-4 rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 shadow-2xl">
            <div className="flex items-center gap-2 text-rose-300">
              <AlertTriangle className="h-5 w-5" aria-hidden="true" />
              <h4 className="text-sm font-semibold">Confirm {confirmEntry.title}</h4>
            </div>
            <p className="text-xs text-slate-300">
              Run <strong>{confirmEntry.title}</strong> on <strong>{schema.deviceName}</strong>?
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmEntry(null)}
                className="rounded-lg border border-white/15 px-3 py-1.5 text-xs text-slate-200"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  const target = confirmEntry;
                  setConfirmEntry(null);
                  emitMutation(target, { confirmed: true });
                }}
                className="rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white"
              >
                Confirm
              </button>
            </div>
          </div>
        </div>,
        document.body,
      )}
    </div>
  );
}

function RemoteEntryRow({
  deviceName,
  entry,
  onTrigger,
}: {
  deviceName: string;
  entry: RemoteSettingsEntry;
  onTrigger: (entry: RemoteSettingsEntry, patch?: Partial<RemoteSettingsMutationRequest>) => void;
}) {
  const disabled = entry.available === false;
  const subParts = [entry.summary, entry.opensOnTargetDevice ? `Opens on ${deviceName}` : null, entry.unavailableReason].filter(Boolean);
  return (
    <div className={`flex flex-col gap-1 rounded-xl bg-white/[0.02] p-2.5 ${disabled ? "opacity-50" : ""}`}>
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0">
          <div className="text-xs font-medium text-white">{entry.title}</div>
          {subParts.length > 0 && <div className="text-[11px] text-slate-400">{subParts.join(" · ")}</div>}
        </div>
        {entry.kind === "toggle" && (
          <input
            type="checkbox"
            aria-label={entry.title}
            checked={Boolean(entry.checked)}
            disabled={disabled}
            onChange={(e) => onTrigger(entry, { boolValue: e.target.checked })}
            className="h-4 w-4 accent-sky-500"
          />
        )}
        {entry.kind === "slider" && (
          <div className="flex items-center gap-2">
            <input
              type="range"
              aria-label={entry.title}
              min={entry.min ?? 0}
              max={entry.max ?? 100}
              value={entry.value ?? 0}
              disabled={disabled}
              onChange={(e) => onTrigger(entry, { floatValue: Number(e.target.value) })}
              className="w-28 accent-sky-500"
            />
            <span className="w-10 text-right text-[11px] text-slate-300">
              {Math.round(entry.value ?? 0)}{entry.unit ?? ""}
            </span>
          </div>
        )}
        {entry.kind === "single_choice" && (
          <select
            aria-label={entry.title}
            value={entry.selectedId ?? ""}
            disabled={disabled}
            onChange={(e) => onTrigger(entry, { stringValue: e.target.value })}
            className="rounded-lg border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] px-2 py-1 text-xs text-[var(--faserf-text)]"
          >
            {(entry.options ?? []).map((opt) => (
              <option key={opt.id} value={opt.id}>{opt.label}</option>
            ))}
          </select>
        )}
        {(entry.kind === "action" || entry.kind === "os_action") && (
          <button
            type="button"
            disabled={disabled}
            onClick={() => onTrigger(entry)}
            className={`rounded-lg px-3 py-1 text-xs font-semibold ${
              entry.destructive ? "bg-rose-600 text-white" : "bg-sky-500/80 text-white"
            }`}
          >
            {entry.opensOnTargetDevice ? `Open on ${deviceName}` : "Run"}
          </button>
        )}
        {entry.kind === "status_pill" && (
          <span className="rounded-full bg-white/10 px-2.5 py-0.5 text-[11px] text-slate-200">
            {entry.statusLabel ?? "OK"}
          </span>
        )}
      </div>
      {entry.kind === "text_input" && (
        <div className="mt-1 flex gap-2">
          <input
            type="text"
            aria-label={entry.title}
            defaultValue={entry.textValue ?? ""}
            disabled={disabled}
            onBlur={(e) => onTrigger(entry, { stringValue: e.target.value })}
            className="flex-1 rounded-lg border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] px-2 py-1 text-xs text-[var(--faserf-text)]"
          />
        </div>
      )}
      {entry.kind === "sub_page" && entry.groups && (
        <div className="mt-2 space-y-2 border-l border-[var(--faserf-border)] pl-3">
          {entry.groups.flatMap((g) => g.entries).map((child) => (
            <RemoteEntryRow key={child.id} deviceName={deviceName} entry={child} onTrigger={onTrigger} />
          ))}
        </div>
      )}
    </div>
  );
}
