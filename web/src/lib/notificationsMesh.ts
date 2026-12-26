import {
  WebPushManager,
  type AiDraftReplySpec,
  type AiReflexPromptSpec,
  type EscalationSpec,
  type LiveCardSpec,
  type NotificationEnvelope,
  type NotificationSource,
  type NotificationSourceCapabilities,
  type SyncState,
  type TriageTier,
  type WellbeingKind,
  type WellbeingState,
} from "@faserf/notifications";
import { apiJson } from "./api";

export const VALID_SOURCES: readonly NotificationSource[] = [
  "native",
  "ha",
  "redroid",
  "windows",
  "hub",
  "wellbeing",
  "system",
] as const;

export function normalizeNotificationSource(raw?: string): NotificationSource | undefined {
  if (!raw) return undefined;
  const clean = raw.trim().toLowerCase();
  if ((VALID_SOURCES as readonly string[]).includes(clean)) return clean as NotificationSource;
  if (clean.includes("redroid") || clean.includes("android")) return "redroid";
  if (clean.includes("win") || clean.includes("pc")) return "windows";
  if (clean.includes("home_assistant") || clean === "homeassistant" || clean.startsWith("ha.")) return "ha";
  if (clean.includes("wellbeing") || clean.includes("eye") || clean.includes("shorts")) return "wellbeing";
  return undefined;
}

export function normalizeMeshNotification(raw: Record<string, unknown>): NotificationEnvelope {
  const id = String(raw.id ?? raw.key ?? raw.mesh_dedup_key ?? `notif_${Date.now()}`);
  const triageRaw = String(raw.triage_tier ?? "normal").toLowerCase();
  const triage: TriageTier = (
    ["silent", "ambient", "normal", "digest", "urgent", "critical"].includes(triageRaw)
      ? triageRaw
      : "normal"
  ) as TriageTier;
  const syncRaw = String(raw.sync_state ?? raw.state ?? "active").toLowerCase();
  let syncState: SyncState = "active";
  if (syncRaw === "ai_digest" || syncRaw === "digest") syncState = "ai_digest";
  else if (syncRaw === "snoozed") syncState = "snoozed";
  else if (syncRaw === "dismissed_ai") syncState = "dismissed_ai";
  else if (syncRaw === "dismissed" || syncRaw === "dismissed_user") syncState = "dismissed_user";
  const source = normalizeNotificationSource(
    typeof raw.source === "string" ? raw.source : undefined,
  );
  return {
    id,
    replace_tag: typeof raw.replace_tag === "string" ? raw.replace_tag : undefined,
    dismiss_id: typeof raw.dismiss_id === "string" ? raw.dismiss_id : undefined,
    clear_notification: Boolean(raw.clear_notification),
    topic: String(raw.topic ?? raw.category ?? "general"),
    title: typeof raw.title === "string" ? raw.title : undefined,
    message: String(raw.message ?? raw.body ?? raw.text ?? ""),
    badge: typeof raw.badge === "string" ? raw.badge : undefined,
    triage_tier: triage,
    silent: Boolean(raw.silent),
    accent_hex: typeof raw.accent_hex === "string" ? raw.accent_hex : undefined,
    media_url: typeof raw.media_url === "string" ? raw.media_url : undefined,
    timestamp_ms: typeof raw.timestamp_ms === "number" ? raw.timestamp_ms : undefined,
    source: source ?? "hub",
    source_device_id: typeof raw.source_device_id === "string" ? raw.source_device_id : undefined,
    source_package: typeof raw.source_package === "string" ? raw.source_package : undefined,
    source_plugin_id: typeof raw.source_plugin_id === "string" ? raw.source_plugin_id : undefined,
    source_capabilities:
      raw.source_capabilities && typeof raw.source_capabilities === "object"
        ? (raw.source_capabilities as NotificationSourceCapabilities)
        : raw.source_capabilities === null
          ? null
          : undefined,
    mesh_dedup_key: typeof raw.mesh_dedup_key === "string" ? raw.mesh_dedup_key : undefined,
    sync_state: syncState,
    actions: Array.isArray(raw.actions) ? (raw.actions as NotificationEnvelope["actions"]) : undefined,
    live_card: (raw.live_card as LiveCardSpec | null | undefined) ?? undefined,
    ai_draft_reply: (raw.ai_draft_reply as AiDraftReplySpec | null | undefined) ?? undefined,
    ai_reflex_prompt: (raw.ai_reflex_prompt as AiReflexPromptSpec | null | undefined) ?? undefined,
    escalation: (raw.escalation as EscalationSpec | null | undefined) ?? undefined,
  };
}

export async function fetchMeshNotifications(opts?: {
  source?: NotificationSource | "all";
  includeDismissed?: boolean;
  limit?: number;
}): Promise<NotificationEnvelope[]> {
  const params = new URLSearchParams();
  if (opts?.source && opts.source !== "all") params.set("source", opts.source);
  if (opts?.includeDismissed !== false) params.set("include_dismissed", "true");
  params.set("limit", String(opts?.limit ?? 50));
  const res = await apiJson<{ notifications?: Array<Record<string, unknown>>; items?: Array<Record<string, unknown>> }>(
    `/api/v1/notifications/mesh?${params.toString()}`,
  );
  const rawList = Array.isArray(res.notifications)
    ? res.notifications
    : Array.isArray(res.items)
      ? res.items
      : [];
  return rawList.map(normalizeMeshNotification);
}

export async function dispatchMeshAction(
  id: string,
  actionId: string,
  extra?: { replyText?: string; source?: NotificationSource },
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(`/api/v1/notifications/mesh/${encodeURIComponent(id)}/action`, {
    method: "POST",
    body: JSON.stringify({
      action_id: actionId,
      reply_text: extra?.replyText,
      source: extra?.source,
    }),
  });
}

export async function updateMeshNotificationState(
  id: string,
  syncState: SyncState,
  snoozeSeconds = 0,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(`/api/v1/notifications/mesh/${encodeURIComponent(id)}/state`, {
    method: "POST",
    body: JSON.stringify({ sync_state: syncState, snooze_seconds: snoozeSeconds }),
  });
}

export async function sendMeshDraftReply(
  id: string,
  text: string,
  source?: NotificationSource,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(`/api/v1/notifications/mesh/${encodeURIComponent(id)}/reply`, {
    method: "POST",
    body: JSON.stringify({ text, from_draft: true, source }),
  });
}

export async function respondToMeshReflex(
  id: string,
  patternId: string,
  approved: boolean,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(`/api/v1/notifications/mesh/${encodeURIComponent(id)}/reflex`, {
    method: "POST",
    body: JSON.stringify({ pattern_id: patternId, approved }),
  });
}

export async function fetchWellbeingStates(): Promise<WellbeingState[]> {
  const res = await apiJson<{ states?: WellbeingState[]; wellbeing?: WellbeingState[] }>(
    "/api/v1/wellbeing/state",
  );
  return Array.isArray(res.states)
    ? res.states
    : Array.isArray(res.wellbeing)
      ? res.wellbeing
      : [];
}

export async function ackWellbeingKind(kind: WellbeingKind): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/v1/wellbeing/ack", {
    method: "POST",
    body: JSON.stringify({ kind }),
  });
}

export async function snoozeWellbeingKind(
  kind: WellbeingKind,
  snoozeMinutes = 5,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/v1/wellbeing/snooze", {
    method: "POST",
    body: JSON.stringify({ kind, snooze_minutes: snoozeMinutes }),
  });
}

export async function fetchVapidPublicKey(): Promise<string> {
  const res = await apiJson<{ public_key?: string; vapid_public_key?: string }>(
    "/api/v1/notifications/vapid-public-key",
  );
  return String(res.public_key ?? res.vapid_public_key ?? "");
}

export async function subscribeWebPushOnServer(
  subscription: PushSubscriptionJSON,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/v1/notifications/push/subscribe", {
    method: "POST",
    body: JSON.stringify({ subscription }),
  });
}

export type WebPushEnableStatus = "enabled" | "denied" | "unsupported" | "error";

export async function enableWebPushNotifications(): Promise<WebPushEnableStatus> {
  if (!WebPushManager.isSupported()) return "unsupported";
  try {
    const publicKey = await fetchVapidPublicKey();
    if (!publicKey) return "error";
    const sub = await WebPushManager.subscribe({
      vapidPublicKey: publicKey,
      serviceWorkerPath: "./sw.js",
      onSubscription: async (json) => {
        await subscribeWebPushOnServer(json);
      },
    });
    if (!sub) return "denied";
    return "enabled";
  } catch {
    return "error";
  }
}
