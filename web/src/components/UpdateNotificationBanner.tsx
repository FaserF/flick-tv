import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Download, Sparkles, X } from "lucide-react";
import {
  fetchAggregatedChangelog,
  saveUpdateSettings,
  type AggregatedChangelogResponse,
  type ManagedUpdateItem,
} from "../lib/ecosystemApi";
import { UpdateChangelogSheet } from "./UpdateChangelogSheet";
import { hasSessionAuth } from "../lib/sessionAuth";

interface UpdateNotificationBannerProps {
  currentVersion?: string;
  isMediaPlaying?: boolean;
  onOpenUpdates: () => void;
}

const LAST_SEEN_KEY = "shl_last_seen_version";

export function UpdateNotificationBanner({
  currentVersion,
  isMediaPlaying = false,
  onOpenUpdates,
}: UpdateNotificationBannerProps) {
  const [available, setAvailable] = useState<ManagedUpdateItem | null>(null);
  const [channel, setChannel] = useState<string>("stable");
  const [dismissed, setDismissed] = useState(false);
  const [showNotes, setShowNotes] = useState(false);
  const [changelog, setChangelog] = useState<AggregatedChangelogResponse | null>(null);
  const [whatsNewVersion, setWhatsNewVersion] = useState<string | null>(null);

  useEffect(() => {
    if (!currentVersion) return;
    try {
      const prev = window.localStorage.getItem(LAST_SEEN_KEY);
      if (prev && prev !== currentVersion) {
        setWhatsNewVersion(currentVersion);
        void fetchAggregatedChangelog(prev, currentVersion, channel)
          .then(setChangelog)
          .catch(() => setChangelog(null));
      }
      window.localStorage.setItem(LAST_SEEN_KEY, currentVersion);
    } catch {
      // Ignore storage access errors in private browsing contexts.
    }
  }, [currentVersion, channel]);

  useEffect(() => {
    const win = window as {
      FaserfDemo?: unknown;
      __FASERF_DEMO_CONFIG__?: unknown;
      __FASERF_DEMO_RUNTIME_LOADED__?: boolean;
    };
    if (win.FaserfDemo || win.__FASERF_DEMO_CONFIG__ || win.__FASERF_DEMO_RUNTIME_LOADED__) return;
    let ws: WebSocket | null = null;
    let cancelled = false;
    void hasSessionAuth().then((authed) => {
      if (cancelled || !authed) return;
      const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
      ws = new WebSocket(`${proto}//${window.location.host}/api/ws/updates`);
      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(String(ev.data)) as {
            type?: string;
            item?: ManagedUpdateItem;
            items?: ManagedUpdateItem[];
            channel?: string;
          };
          if (msg.channel) setChannel(msg.channel);
          if (msg.type === "update_available" && msg.item?.has_update) {
            setAvailable(msg.item);
            setDismissed(false);
          } else if (msg.type === "snapshot" && Array.isArray(msg.items)) {
            const hit = msg.items.find((i) => i.has_update && i.provider_id === "update-source-launcher-ota");
            if (hit) setAvailable(hit);
          }
        } catch {
          // Ignore malformed WS payloads.
        }
      };
    });
    return () => {
      cancelled = true;
      ws?.close();
    };
  }, []);

  const handleSnooze = async () => {
    setDismissed(true);
    await saveUpdateSettings({ snoozed_until: Date.now() + 24 * 3_600_000 }).catch(() => undefined);
  };

  const handleSkip = async () => {
    if (!available?.latest_version) return;
    setDismissed(true);
    await saveUpdateSettings({ skipped_version: available.latest_version }).catch(() => undefined);
  };

  const handleToggleChangelog = () => {
    const next = !showNotes;
    setShowNotes(next);
    if (next && !changelog && available?.installed_version) {
      void fetchAggregatedChangelog(available.installed_version, available.latest_version, channel)
        .then(setChangelog)
        .catch(() => undefined);
    }
  };

  return (
    <>
      {available && !dismissed && !isMediaPlaying && (
        <div
          role="status"
          aria-live="polite"
          className="fixed right-4 top-4 z-50 w-[min(24rem,calc(100vw-2rem))] rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-3.5 shadow-2xl backdrop-blur-xl space-y-2 text-xs"
        >
          <div className="flex items-start justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              <Download className="h-4 w-4 text-accent shrink-0" aria-hidden="true" />
              <div className="min-w-0">
                <div className="font-semibold text-text truncate">
                  Update v{available.latest_version} available
                </div>
                <div className="text-[11px] text-text-muted">Channel: {channel}</div>
              </div>
            </div>
            <button type="button" aria-label="Dismiss update notification" onClick={() => setDismissed(true)} className="text-text-muted hover:text-text">
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            <button type="button" onClick={onOpenUpdates} className="rounded-lg bg-accent px-2.5 py-1 font-semibold text-on-accent">
              Update
            </button>
            <button type="button" onClick={handleToggleChangelog} className="rounded-lg border border-border px-2 py-1 text-text-muted hover:text-text">
              {showNotes ? "Hide Notes" : "Changelog"}
            </button>
            <button type="button" onClick={() => void handleSnooze()} className="rounded-lg px-2 py-1 text-text-muted hover:text-text">
              Snooze 24h
            </button>
            <button type="button" onClick={() => void handleSkip()} className="rounded-lg px-2 py-1 text-text-muted hover:text-text">
              Skip
            </button>
          </div>
          {showNotes && (
            <UpdateChangelogSheet markdown={available.changelog_markdown} aggregated={changelog} releaseUrl={available.release_url} />
          )}
        </div>
      )}

      {whatsNewVersion && typeof document !== "undefined" && createPortal(
        <div role="dialog" aria-modal="true" aria-label="What's New" className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md rounded-2xl border border-border bg-surface p-4 space-y-3 text-xs shadow-2xl">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2 font-semibold text-sm text-text">
                <Sparkles className="h-4 w-4 text-accent" />
                What&apos;s New in v{whatsNewVersion}
              </div>
              <button type="button" aria-label="Close What's New" onClick={() => setWhatsNewVersion(null)} className="text-text-muted hover:text-text">
                <X className="h-4 w-4" />
              </button>
            </div>
            <UpdateChangelogSheet aggregated={changelog} markdown={changelog?.markdown || `Updated to SmartHome Launcher v${whatsNewVersion}.`} />
            <div className="flex justify-end">
              <button type="button" onClick={() => setWhatsNewVersion(null)} className="rounded-lg bg-accent px-3 py-1.5 font-semibold text-on-accent">
                Done
              </button>
            </div>
          </div>
        </div>,
        document.body,
      )}
    </>
  );
}
