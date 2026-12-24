import type {
  ClipboardEntry,
  HandoffApprovalRequest,
  HandoffProtocol,
  HandoffTargetInfo,
  HandoffTargetRoute,
  LiveActivityKind,
  LiveActivityRecord,
  TrustZone,
  UniversalHandoffPayload,
} from "./handoffTypes";

function asRecord(val: unknown): Record<string, unknown> {
  return val && typeof val === "object" ? (val as Record<string, unknown>) : {};
}

function asStr(val: unknown, fallback = ""): string {
  return typeof val === "string" ? val : fallback;
}

export function normalizeHandoffTarget(raw: unknown): HandoffTargetInfo | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = asRecord(raw);

  const rawRoutes = Array.isArray(obj.routes) ? obj.routes : [];
  const routes: HandoffTargetRoute[] = rawRoutes
    .map((r): HandoffTargetRoute | null => {
      const ro = asRecord(r);
      const tid = asStr(ro.target_id);
      const proto = asStr(ro.protocol) as HandoffProtocol;
      if (!tid || !proto) return null;
      return {
        target_id: tid,
        protocol: proto,
        host: asStr(ro.host) || undefined,
        port: typeof ro.port === "number" ? ro.port : undefined,
        supports_video: typeof ro.supports_video === "boolean" ? ro.supports_video : undefined,
        supports_audio: typeof ro.supports_audio === "boolean" ? ro.supports_audio : true,
        supports_multi_room: typeof ro.supports_multi_room === "boolean" ? ro.supports_multi_room : undefined,
        requires_pairing: Boolean(ro.requires_pairing),
        pairing_kind:
          ro.pairing_kind === "airplay" || ro.pairing_kind === "matter"
            ? ro.pairing_kind
            : proto === "airplay_2" && ro.requires_pairing
              ? "airplay"
              : proto === "matter_casting" && ro.requires_pairing
                ? "matter"
                : null,
        latency_ms: typeof ro.latency_ms === "number" ? ro.latency_ms : undefined,
      };
    })
    .filter((x): x is HandoffTargetRoute => x !== null);

  const id =
    asStr(obj.preferred_target_id) ||
    asStr(obj.id) ||
    asStr(obj.target_id) ||
    asStr(obj.device_id) ||
    routes[0]?.target_id ||
    asStr(obj.device_key);
  if (!id) return null;

  const protocol = (asStr(obj.preferred_protocol) ||
    asStr(obj.protocol) ||
    routes[0]?.protocol ||
    "faserf_peer") as HandoffProtocol;

  const activeStateVal = obj.active_state;
  const activeStateObj =
    activeStateVal && typeof activeStateVal === "object" ? (activeStateVal as Record<string, unknown>) : null;
  const activeTitle =
    asStr(obj.active_title) ||
    (activeStateObj ? asStr(activeStateObj.title) : "") ||
    (activeStateVal === "playing" ? asStr(obj.active_app) : "");

  return {
    id,
    name: asStr(obj.name) || asStr(obj.device_name) || id,
    protocol,
    device_type: asStr(obj.device_type) || undefined,
    room: asStr(obj.room) || undefined,
    host: asStr(obj.host) || routes[0]?.host || undefined,
    online: obj.online !== false,
    supports_video:
      typeof obj.supports_video === "boolean"
        ? obj.supports_video
        : routes.some((r) => r.supports_video !== false),
    supports_audio: obj.supports_audio !== false,
    supports_multi_room:
      typeof obj.supports_multi_room === "boolean"
        ? obj.supports_multi_room
        : routes.some((r) => r.supports_multi_room),
    supports_cast_web: Boolean(obj.supports_cast_web ?? obj.supports_virtual_app),
    requires_pairing: Boolean(obj.requires_pairing ?? routes.some((r) => r.requires_pairing)),
    pairing_kind:
      obj.pairing_kind === "airplay" || obj.pairing_kind === "matter" ? obj.pairing_kind : null,
    active_app: asStr(obj.active_app) || null,
    active_title: activeTitle || null,
    active_state: activeStateObj,
    routes: routes.length > 0 ? routes : undefined,
  };
}

export function normalizeClipboardEntry(raw: unknown): ClipboardEntry | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = asRecord(raw);
  const id = asStr(obj.entry_id) || asStr(obj.id);
  const text = asStr(obj.content) || asStr(obj.text);
  if (!id || !text) return null;
  const kindRaw = asStr(obj.kind, "text");
  const kind =
    kindRaw === "url" || kindRaw === "snippet" || kindRaw === "image" ? kindRaw : "text";
  return {
    id,
    text,
    kind,
    source_device_id: asStr(obj.source_device_id) || undefined,
    source_device_name: asStr(obj.source_device_name) || asStr(obj.source_device_id) || undefined,
    is_sensitive: Boolean(obj.is_sensitive),
    created_at:
      typeof obj.created_ts_ms === "number"
        ? obj.created_ts_ms
        : typeof obj.created_at === "number"
          ? obj.created_at
          : Date.now(),
  };
}

export function normalizeLiveActivity(raw: unknown): LiveActivityRecord | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = asRecord(raw);
  const id = asStr(obj.activity_id) || asStr(obj.id);
  if (!id) return null;
  const kindRaw = asStr(obj.kind, "app");
  const validKinds: ReadonlySet<string> = new Set([
    "timer",
    "dbf",
    "download",
    "media",
    "hermes",
    "call",
    "app",
  ]);
  const kind = (validKinds.has(kindRaw) ? kindRaw : "app") as LiveActivityKind;
  return {
    id,
    kind,
    title: asStr(obj.title) || id,
    subtitle: asStr(obj.subtitle) || undefined,
    device_id: asStr(obj.source_device_id) || asStr(obj.device_id) || undefined,
    device_name: asStr(obj.device_name) || asStr(obj.source_device_id) || undefined,
    room: asStr(obj.room) || undefined,
    progress: typeof obj.progress === "number" ? obj.progress : null,
    route: asStr(obj.action_route) || asStr(obj.route) || null,
    state: obj.metadata && typeof obj.metadata === "object" ? (obj.metadata as Record<string, unknown>) : undefined,
    updated_at:
      typeof obj.updated_ts_ms === "number"
        ? obj.updated_ts_ms
        : typeof obj.updated_at === "number"
          ? obj.updated_at
          : undefined,
  };
}

export function normalizeApprovalRequest(raw: unknown): HandoffApprovalRequest | null {
  if (!raw || typeof raw !== "object") return null;
  const envelope = asRecord(raw);
  const obj =
    envelope.handoff && typeof envelope.handoff === "object"
      ? asRecord(envelope.handoff)
      : envelope.approval && typeof envelope.approval === "object"
        ? asRecord(envelope.approval)
        : envelope;
  const handoffId = asStr(obj.handoff_id) || asStr(envelope.handoff_id);
  if (!handoffId) return null;

  const trackObj = obj.track && typeof obj.track === "object" ? asRecord(obj.track) : null;
  const rawPayload = obj.payload && typeof obj.payload === "object" ? asRecord(obj.payload) : null;
  const payload: UniversalHandoffPayload = rawPayload
    ? (rawPayload as unknown as UniversalHandoffPayload)
    : {
        kind: "music_audio",
        title: (trackObj ? asStr(trackObj.title) : "") || asStr(obj.title) || "Incoming Handoff",
        subtitle: trackObj ? asStr(trackObj.artist) || undefined : undefined,
        position_ms: typeof obj.position_ms === "number" ? obj.position_ms : 0,
        is_playing: typeof obj.is_playing === "boolean" ? obj.is_playing : true,
      };

  const trustZone: TrustZone = obj.trust_zone === "home_lan" ? "home_lan" : "remote_wan";
  return {
    handoff_id: handoffId,
    sender_name:
      asStr(obj.sender_name) ||
      asStr(obj.source_device_name) ||
      asStr(obj.source_device) ||
      asStr(obj.source_device_id) ||
      asStr(obj.user_id) ||
      "Remote Device",
    sender_device_id:
      asStr(obj.sender_device_id) ||
      asStr(obj.source_device_id) ||
      asStr(obj.source_device) ||
      undefined,
    sender_ip: asStr(obj.sender_ip) || asStr(obj.client_ip) || undefined,
    trust_zone: trustZone,
    payload: {
      ...payload,
      kind: payload.kind || "music_audio",
      title: payload.title || "Incoming Handoff",
    },
    created_at:
      typeof obj.ts_ms === "number"
        ? obj.ts_ms
        : typeof obj.created_at === "number"
          ? obj.created_at
          : undefined,
  };
}
