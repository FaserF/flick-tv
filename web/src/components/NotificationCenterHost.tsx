import { useCallback, useEffect, useMemo, useState } from "react";
import { createPortal } from "react-dom";
import { Bell, BellRing } from "lucide-react";
import {
  Android18NotificationOverlay,
  NotificationCenterDrawer,
  WebPushManager,
  type NotificationEnvelope,
  type NotifyAction,
} from "@faserf/notifications";
import {
  ackWellbeingKind,
  dispatchMeshAction,
  enableWebPushNotifications,
  fetchMeshNotifications,
  respondToMeshReflex,
  sendMeshDraftReply,
  snoozeWellbeingKind,
  updateMeshNotificationState,
  type WebPushEnableStatus,
} from "../lib/notificationsMesh";

const OVERLAY_TIERS = new Set(["nagging", "critical_overlay"]);

export type NotificationSourceChipId =
  | "all"
  | "ha"
  | "mail"
  | "mydealz"
  | "foodsharing"
  | "kadermanager"
  | "redroid"
  | "windows"
  | "phone";

const SOURCE_FILTER_CHIPS: ReadonlyArray<{ id: NotificationSourceChipId; label: string }> = [
  { id: "all", label: "All Sources" },
  { id: "ha", label: "HA" },
  { id: "mail", label: "MAIL" },
  { id: "mydealz", label: "MYDEALZ" },
  { id: "foodsharing", label: "FOODSHARING" },
  { id: "kadermanager", label: "KADERMANAGER" },
  { id: "redroid", label: "REDROID" },
  { id: "windows", label: "WINDOWS" },
  { id: "phone", label: "PHONE" },
];

function matchesSourceChip(env: NotificationEnvelope, chip: NotificationSourceChipId): boolean {
  if (chip === "all") return true;
  const source = String(env.source ?? "").toLowerCase();
  const pluginId = String(env.source_plugin_id ?? "").toLowerCase();
  switch (chip) {
    case "ha":
      return source === "ha" || pluginId.startsWith("ha-") || pluginId === "homeassistant";
    case "mail":
      return source === "mail" || pluginId.includes("mail");
    case "mydealz":
      return pluginId.includes("mydealz");
    case "foodsharing":
      return pluginId.includes("foodsharing");
    case "kadermanager":
      return pluginId.includes("kadermanager");
    case "redroid":
      return source === "redroid" || pluginId.includes("redroid");
    case "windows":
      return source === "windows" || pluginId.includes("windows");
    case "phone":
      return source === "native" || source === "phone" || pluginId.includes("phone");
  }
}

function pickActiveOverlay(items: NotificationEnvelope[]): NotificationEnvelope | null {
  const active = items.filter((n) => (n.sync_state ?? "active") === "active");
  const critical = active.find((n) => n.escalation?.tier === "critical_overlay");
  if (critical) return critical;
  const nagging = active.find((n) => n.escalation?.tier && OVERLAY_TIERS.has(n.escalation.tier));
  if (nagging) return nagging;
  const live = active.find((n) => Boolean(n.live_card) && n.triage_tier !== "silent");
  return live ?? null;
}

export function NotificationCenterHost() {
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<NotificationEnvelope[]>([]);
  const [sourceChip, setSourceChip] = useState<NotificationSourceChipId>("all");
  const [dismissedOverlayIds, setDismissedOverlayIds] = useState<Record<string, boolean>>({});
  const [pushStatus, setPushStatus] = useState<WebPushEnableStatus | "idle">(() => {
    if (typeof window === "undefined" || !WebPushManager.isSupported()) return "unsupported";
    return typeof Notification !== "undefined" && Notification.permission === "granted"
      ? "enabled"
      : "idle";
  });
  const [pushBusy, setPushBusy] = useState(false);

  const loadMesh = useCallback(async () => {
    try {
      const next = await fetchMeshNotifications({ includeDismissed: true, limit: 60 });
      setItems(next);
    } catch {
      // Offline or mesh endpoint not yet enabled on hub
    }
  }, []);

  useEffect(() => {
    void loadMesh();
    const stopListen = WebPushManager.listenServiceWorkerMessages((payload) => {
      if (payload.type !== "hermes.notification_click") return;
      const nid = payload.notificationId;
      if (!nid) {
        setOpen(true);
        return;
      }
      if (payload.replyText) {
        void sendMeshDraftReply(nid, payload.replyText).catch(() => undefined);
      } else if (payload.action) {
        void dispatchMeshAction(nid, payload.action).catch(() => undefined);
      } else {
        setOpen(true);
      }
      void loadMesh();
    });
    return () => stopListen();
  }, [loadMesh]);

  const activeCount = useMemo(
    () => items.filter((n) => (n.sync_state ?? "active") === "active").length,
    [items],
  );

  const drawerItems = useMemo(
    () => items.filter((n) => matchesSourceChip(n, sourceChip)),
    [items, sourceChip],
  );

  const overlayEnvelope = useMemo(() => {
    const candidate = pickActiveOverlay(items);
    if (!candidate || dismissedOverlayIds[candidate.id]) return null;
    return candidate;
  }, [dismissedOverlayIds, items]);

  const handleAction = useCallback((env: NotificationEnvelope, action: NotifyAction) => {
    if (action.id.startsWith("wb:ack:")) {
      const kind = action.id.slice("wb:ack:".length) as Parameters<typeof ackWellbeingKind>[0];
      void ackWellbeingKind(kind).catch(() => undefined);
      setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
      setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "dismissed_user" } : n)));
      return;
    }
    if (action.id.startsWith("wb:snooze:")) {
      const kind = action.id.slice("wb:snooze:".length) as Parameters<typeof snoozeWellbeingKind>[0];
      void snoozeWellbeingKind(kind, 5).catch(() => undefined);
      setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
      setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "snoozed" } : n)));
      return;
    }
    void dispatchMeshAction(env.id, action.id, { source: env.source }).catch(() => undefined);
  }, []);

  const handleDismiss = useCallback((env: NotificationEnvelope) => {
    setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "dismissed_user" } : n)));
    void updateMeshNotificationState(env.id, "dismissed_user").catch(() => undefined);
  }, []);

  const handleRestore = useCallback((env: NotificationEnvelope) => {
    setDismissedOverlayIds((p) => {
      const copy = { ...p };
      delete copy[env.id];
      return copy;
    });
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "active" } : n)));
    void updateMeshNotificationState(env.id, "active").catch(() => undefined);
  }, []);

  const handleSendDraft = useCallback((env: NotificationEnvelope, text: string) => {
    void sendMeshDraftReply(env.id, text, env.source).catch(() => undefined);
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, ai_draft_reply: null } : n)));
  }, []);

  const handleApproveReflex = useCallback((env: NotificationEnvelope, approved: boolean) => {
    const patternId = env.ai_reflex_prompt?.pattern_id ?? env.id;
    void respondToMeshReflex(env.id, patternId, approved).catch(() => undefined);
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, ai_reflex_prompt: null } : n)));
  }, []);

  const handleReply = useCallback((env: NotificationEnvelope, text: string) => {
    void sendMeshDraftReply(env.id, text, env.source).catch(() => undefined);
    setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
  }, []);

  const handleEnablePush = useCallback(async () => {
    setPushBusy(true);
    const status = await enableWebPushNotifications();
    setPushStatus(status);
    setPushBusy(false);
  }, []);

  const pushLabel =
    pushStatus === "enabled"
      ? "Push Enabled"
      : pushStatus === "denied"
        ? "Push Blocked"
        : pushStatus === "unsupported"
          ? "Push Unavailable"
          : pushStatus === "error"
            ? "Retry Push"
            : "Enable Push";

  const portalContent = (
    <>
      {open && (
        <div
          className="fixed bottom-4 right-4 z-[9995] flex max-w-[min(428px,calc(100vw-2rem))] flex-col items-end gap-2"
        >
          <div
            role="group"
            aria-label="Filter notifications by source"
            className="flex flex-wrap justify-end gap-1 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)]/95 p-1.5 shadow-lg backdrop-blur-xl"
          >
            {SOURCE_FILTER_CHIPS.map((chip) => {
              const selected = sourceChip === chip.id;
              return (
                <button
                  key={chip.id}
                  type="button"
                  aria-pressed={selected}
                  onClick={() => setSourceChip(chip.id)}
                  className={`rounded-full border px-2 py-0.5 text-[10px] font-semibold tracking-wide transition ${
                    selected
                      ? "border-accent bg-accent-soft text-accent-text"
                      : "border-white/15 text-text-muted hover:border-white/30"
                  }`}
                >
                  {chip.label}
                </button>
              );
            })}
          </div>
          <div className="flex items-center gap-2 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1.5 text-xs text-[var(--faserf-text)] shadow-lg backdrop-blur-xl">
            <BellRing className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            <button
              type="button"
              disabled={pushBusy || pushStatus === "enabled" || pushStatus === "unsupported"}
              onClick={() => void handleEnablePush()}
              className="font-semibold text-accent-text hover:underline disabled:opacity-60"
            >
              {pushBusy ? "Enabling..." : pushLabel}
            </button>
          </div>
        </div>
      )}
      <NotificationCenterDrawer
        open={open}
        items={drawerItems}
        onClose={() => setOpen(false)}
        onAction={handleAction}
        onDismiss={handleDismiss}
        onRestore={handleRestore}
        onSendDraft={handleSendDraft}
        onApproveReflex={handleApproveReflex}
      />
      <Android18NotificationOverlay
        envelope={overlayEnvelope}
        onAction={handleAction}
        onDismiss={handleDismiss}
        onReply={handleReply}
      />
    </>
  );

  return (
    <>
      <button
        type="button"
        onClick={() => {
          setOpen(true);
          void loadMesh();
        }}
        aria-label={activeCount > 0 ? `Notification Center (${activeCount} active)` : "Notification Center"}
        title="Notification Center"
        className="relative grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl transition hover:border-[var(--faserf-accent)]/50"
      >
        <Bell className="h-4 w-4" aria-hidden="true" />
        {activeCount > 0 && (
          <span
            data-testid="notification-bell-badge"
            className="absolute -right-0.5 -top-0.5 grid min-h-[18px] min-w-[18px] place-items-center rounded-full bg-accent px-1 text-[10px] font-bold text-on-accent"
          >
            {activeCount > 99 ? "99+" : activeCount}
          </span>
        )}
      </button>
      {typeof document !== "undefined" ? createPortal(portalContent, document.body) : null}
    </>
  );
}
