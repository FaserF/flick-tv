import { useCallback, useEffect, useMemo, useState } from "react";
import { Fingerprint, HardDrive, RefreshCw, ShieldCheck, Trash2, Zap } from "lucide-react";
import {
  PermissionsManager,
  clearAllCaches,
  forceSwUpdate,
  getStorageEstimate,
  inspectCaches,
  inspectServiceWorkers,
  isPasskeySupported,
  isPlatformAuthenticatorAvailable,
  type CacheBucketInfo,
  type CapabilityId,
  type CapabilityStatus,
  type StorageQuotaInfo,
  type SwRegistrationInfo,
} from "@faserf/pwa-core";
import { getSharedOfflineQueue } from "../../lib/usePwaRuntime";

const CAPABILITY_LABELS: Record<CapabilityId, string> = {
  notifications: "Notifications & Web Push",
  microphone: "Microphone (Voice Control)",
  camera: "Camera (QR / Visual)",
  "clipboard-read": "Clipboard Read",
  "clipboard-write": "Clipboard Write",
  geolocation: "Geolocation (Presence)",
  "persistent-storage": "Persistent Offline Storage",
  "screen-wake-lock": "Screen Wake Lock",
  "background-sync": "Background Sync",
  "periodic-background-sync": "Periodic Background Sync",
  badging: "OS App Icon Badging",
  webauthn: "WebAuthn / Passkeys",
};

const STATE_BADGE: Record<string, string> = {
  granted: "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30",
  supported: "bg-sky-500/20 text-sky-300 ring-1 ring-sky-400/30",
  prompt: "bg-amber-500/20 text-amber-300 ring-1 ring-amber-400/30",
  denied: "bg-rose-500/20 text-rose-300 ring-1 ring-rose-400/30",
  unsupported: "bg-surface-2 text-text-muted",
};

function formatMb(bytes: number): string {
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function PermissionsCapabilitiesPanel() {
  const manager = useMemo(() => new PermissionsManager(), []);
  const [caps, setCaps] = useState<CapabilityStatus[]>([]);
  const [swList, setSwList] = useState<SwRegistrationInfo[]>([]);
  const [cachesInfo, setCachesInfo] = useState<CacheBucketInfo[]>([]);
  const [quota, setQuota] = useState<StorageQuotaInfo>({ usageBytes: 0, quotaBytes: 0, percentUsed: 0, persisted: false });
  const [passkeyAvail, setPasskeyAvail] = useState(false);
  const [queued, setQueued] = useState(() => getSharedOfflineQueue().getAll());
  const [feedback, setFeedback] = useState("");

  const refresh = useCallback(async () => {
    const [snap, sws, cbs, est, pk] = await Promise.all([
      manager.inspectAll(),
      inspectServiceWorkers(),
      inspectCaches(),
      getStorageEstimate(),
      isPlatformAuthenticatorAvailable(),
    ]);
    setCaps(Object.values(snap.capabilities));
    setSwList(sws);
    setCachesInfo(cbs);
    setQuota(est);
    setPasskeyAvail(pk);
    setQueued(getSharedOfflineQueue().getAll());
  }, [manager]);

  useEffect(() => {
    void refresh();
    return manager.subscribe((snap) => setCaps(Object.values(snap.capabilities)));
  }, [manager, refresh]);

  const handleRequest = async (id: CapabilityId) => {
    const next = await manager.requestCapability(id);
    setFeedback(`${CAPABILITY_LABELS[id]}: ${next.state}`);
    await refresh();
  };

  const handleClearCaches = async () => {
    const count = await clearAllCaches();
    setFeedback(`Cleared ${count} cache bucket(s).`);
    await refresh();
  };

  const handleForceUpdate = async () => {
    const ok = await forceSwUpdate();
    setFeedback(ok ? "Service Worker update triggered." : "No active Service Worker found.");
    await refresh();
  };

  const handleClearQueue = () => {
    getSharedOfflineQueue().clear();
    setQueued([]);
    setFeedback("Cleared offline mutation queue.");
  };

  return (
    <section className="space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <ShieldCheck className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          <h2 className="text-sm font-semibold text-text">Permissions &amp; Native PWA Capabilities</h2>
        </div>
        <button
          type="button"
          onClick={() => void refresh()}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Re-check
        </button>
      </div>

      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
        {caps.map((cap) => (
          <div key={cap.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/50 px-3.5 py-2.5 text-xs">
            <span className="truncate font-medium text-text">{CAPABILITY_LABELS[cap.id]}</span>
            <div className="flex shrink-0 items-center gap-2">
              <span className={`rounded-full px-2 py-0.5 text-[10px] font-semibold uppercase ${STATE_BADGE[cap.state] ?? STATE_BADGE.unsupported}`}>
                {cap.state}
              </span>
              {cap.canRequest && (
                <button
                  type="button"
                  onClick={() => void handleRequest(cap.id)}
                  className="rounded-lg bg-[var(--faserf-accent)] px-2.5 py-1 text-[10px] font-semibold text-white hover:brightness-110"
                >
                  Enable
                </button>
              )}
            </div>
          </div>
        ))}
      </div>

      <div className="grid grid-cols-1 gap-3 pt-1 sm:grid-cols-3">
        <div className="rounded-2xl border border-border bg-bg/50 p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold text-text">
            <Zap className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            Service Workers
          </div>
          <div className="mt-1 text-text-muted">
            {swList.length === 0 ? "None registered" : `${swList.length} active (${swList[0].activeState})`}
          </div>
        </div>
        <div className="rounded-2xl border border-border bg-bg/50 p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold text-text">
            <HardDrive className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            Cache &amp; Storage
          </div>
          <div className="mt-1 text-text-muted">
            {cachesInfo.length} bucket(s) · {formatMb(quota.usageBytes)} / {formatMb(quota.quotaBytes)}
          </div>
        </div>
        <div className="rounded-2xl border border-border bg-bg/50 p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold text-text">
            <Fingerprint className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            Passkey / Biometrics
          </div>
          <div className="mt-1 text-text-muted">
            {isPasskeySupported() ? (passkeyAvail ? "Platform authenticator ready" : "External key supported") : "Unsupported in browser"}
          </div>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          onClick={() => void handleForceUpdate()}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Check SW Update
        </button>
        <button
          type="button"
          onClick={() => void handleClearCaches()}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2"
        >
          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
          Clear Cache
        </button>
        {queued.length > 0 && (
          <button
            type="button"
            onClick={handleClearQueue}
            className="inline-flex items-center gap-1.5 rounded-xl bg-amber-500/20 px-3 py-1.5 text-xs font-semibold text-amber-300 ring-1 ring-amber-400/30"
          >
            Discard {queued.length} Queued Action(s)
          </button>
        )}
      </div>

      {feedback && <p className="text-xs text-sky-300">{feedback}</p>}
    </section>
  );
}
