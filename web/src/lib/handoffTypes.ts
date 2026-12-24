export type HandoffContentKind =
  | "music_audio"
  | "video_youtube"
  | "cinema_video"
  | "live_tv"
  | "camera_stream"
  | "virtual_app"
  | "web_url"
  | "clipboard_text"
  | "shared_file"
  | "screen_mirror"
  | "voice_call"
  | "continuity_camera";

export type HandoffProtocol =
  | "faserf_peer"
  | "server_relay"
  | "google_cast"
  | "matter_casting"
  | "airplay_2"
  | "dlna_upnp"
  | "home_assistant";

export type TrustZone = "home_lan" | "remote_wan";

export type LiveActivityKind =
  | "timer"
  | "dbf"
  | "download"
  | "media"
  | "hermes"
  | "call"
  | "app";

export const PROTOCOL_PRIORITY: readonly HandoffProtocol[] = [
  "faserf_peer",
  "server_relay",
  "google_cast",
  "matter_casting",
  "airplay_2",
  "dlna_upnp",
  "home_assistant",
];

const VIDEO_REQUIRED_KINDS: ReadonlySet<HandoffContentKind> = new Set([
  "video_youtube",
  "cinema_video",
  "live_tv",
  "camera_stream",
  "screen_mirror",
]);

const CAST_WEB_FALLBACK_KINDS: ReadonlySet<HandoffContentKind> = new Set([
  "virtual_app",
  "web_url",
  "camera_stream",
  "music_audio",
  "video_youtube",
  "cinema_video",
  "live_tv",
]);

export function requiresVideo(kind: HandoffContentKind): boolean {
  return VIDEO_REQUIRED_KINDS.has(kind);
}

export function supportsCastWebFallback(kind: HandoffContentKind): boolean {
  return CAST_WEB_FALLBACK_KINDS.has(kind);
}

export function protocolRank(protocol: HandoffProtocol): number {
  const idx = PROTOCOL_PRIORITY.indexOf(protocol);
  return idx === -1 ? PROTOCOL_PRIORITY.length : idx;
}

export function formatProtocolLabel(protocol: HandoffProtocol): string {
  switch (protocol) {
    case "faserf_peer":
      return "FaserF Peer";
    case "server_relay":
      return "Server Relay";
    case "google_cast":
      return "Google Cast";
    case "matter_casting":
      return "Matter Cast";
    case "airplay_2":
      return "AirPlay 2";
    case "dlna_upnp":
      return "DLNA / UPnP";
    case "home_assistant":
      return "Home Assistant";
    default:
      return protocol;
  }
}

export interface UniversalHandoffPayload {
  kind: HandoffContentKind;
  title: string;
  subtitle?: string;
  item_id?: string;
  video_id?: string;
  stream_url?: string;
  artwork_url?: string;
  position_ms?: number;
  duration_ms?: number;
  is_playing?: boolean;
  volume?: number;
  audio_stream_index?: number | null;
  subtitle_stream_index?: number | null;
  virtual_app_id?: string | null;
  virtual_app_route?: string | null;
  virtual_app_state_json?: string | null;
  web_url?: string | null;
  clipboard_text?: string | null;
  file_name?: string | null;
  file_mime_type?: string | null;
  file_transfer_url?: string | null;
  multi_room_target_ids?: string[];
  pull_from_device_id?: string | null;
  pause_source_on_success?: boolean;
  together_room_id?: string | null;
  lyrics?: string | null;
  metadata?: Record<string, unknown>;
}

export interface HandoffTargetRoute {
  target_id: string;
  protocol: HandoffProtocol;
  host?: string;
  port?: number;
  supports_video?: boolean;
  supports_audio?: boolean;
  supports_multi_room?: boolean;
  requires_pairing?: boolean;
  pairing_kind?: "airplay" | "matter" | null;
  latency_ms?: number;
}

export interface HandoffTargetInfo {
  id: string;
  name: string;
  protocol: HandoffProtocol;
  device_type?: string;
  room?: string;
  host?: string;
  online?: boolean;
  supports_video?: boolean;
  supports_audio?: boolean;
  supports_multi_room?: boolean;
  supports_cast_web?: boolean;
  requires_pairing?: boolean;
  pairing_kind?: "airplay" | "matter" | null;
  active_app?: string | null;
  active_title?: string | null;
  active_state?: Record<string, unknown> | null;
  routes?: HandoffTargetRoute[];
}

export interface HandoffDeviceGroup {
  group_id: string;
  name: string;
  room?: string;
  device_type?: string;
  host?: string;
  online: boolean;
  supports_video: boolean;
  supports_audio: boolean;
  supports_multi_room: boolean;
  supports_cast_web: boolean;
  best_protocol: HandoffProtocol;
  best_target_id: string;
  routes: HandoffTargetRoute[];
  active_app?: string | null;
  active_title?: string | null;
  active_state?: Record<string, unknown> | null;
}

export interface HandoffDispatchRequest {
  target_ids: string[];
  forced_protocol?: HandoffProtocol | null;
  source_device_id?: string;
  payload: UniversalHandoffPayload;
}

export interface HandoffDispatchResponse {
  ok: boolean;
  handoff_id?: string;
  status?: "dispatched" | "pending_approval" | "paired_required" | "failed" | string;
  protocol_used?: HandoffProtocol | string;
  receiver_token?: string;
  trust_zone?: TrustZone;
  message?: string;
  results?: Array<{ target_id: string; ok: boolean; protocol?: string; error?: string }>;
}

export interface HandoffApprovalRequest {
  handoff_id: string;
  sender_name: string;
  sender_device_id?: string;
  sender_ip?: string;
  trust_zone: TrustZone;
  payload: UniversalHandoffPayload;
  created_at?: number;
}

export interface ActiveHandoffSession {
  handoff_id?: string;
  target_id: string;
  target_name: string;
  protocol: HandoffProtocol;
  payload: UniversalHandoffPayload;
  is_playing: boolean;
  position_ms: number;
  duration_ms: number;
  volume: number;
  is_virtual_app: boolean;
}

export interface LiveActivityRecord {
  id: string;
  kind: LiveActivityKind;
  title: string;
  subtitle?: string;
  device_id?: string;
  device_name?: string;
  room?: string;
  progress?: number | null;
  route?: string | null;
  state?: Record<string, unknown>;
  updated_at?: number;
}

export interface ClipboardEntry {
  id: string;
  text: string;
  kind?: "text" | "url" | "snippet" | "image";
  source_device_id?: string;
  source_device_name?: string;
  is_sensitive?: boolean;
  created_at: number;
}

export interface TogetherRoomState {
  room_id: string;
  name?: string;
  media_kind?: "music" | "cinema" | "youtube" | "live_tv" | string;
  item_id?: string;
  position_ms?: number;
  is_playing?: boolean;
  participant_count?: number;
  server_ts_ms?: number;
  client_ts_ms?: number;
  drift_ms?: number;
}

export interface ProximitySuggestion {
  id: string;
  room: string;
  previous_room?: string;
  target_id: string;
  target_name: string;
  payload?: UniversalHandoffPayload;
  auto_switch?: boolean;
  created_at?: number;
}

export interface RoomAutoHandoffRule {
  room: string;
  target_id?: string;
  primary_target_id?: string;
  auto_switch: boolean;
}

export interface ReceiverSessionPayload {
  token: string;
  kind: HandoffContentKind;
  title: string;
  subtitle?: string;
  virtual_app_id?: string | null;
  virtual_app_route?: string | null;
  virtual_app_state?: Record<string, unknown> | null;
  web_url?: string | null;
  stream_url?: string | null;
  artwork_url?: string | null;
  lyrics?: string | null;
  clipboard_text?: string | null;
  expires_at?: number;
}

export function deduplicateAndRankTargets(
  kind: HandoffContentKind,
  targets: HandoffTargetInfo[],
  localDeviceId?: string,
): HandoffDeviceGroup[] {
  const needsVideo = requiresVideo(kind);
  const castFallback = supportsCastWebFallback(kind);
  const grouped = new Map<string, HandoffDeviceGroup>();

  for (const raw of targets) {
    const routeIds = (raw.routes ?? []).map((r) => r.target_id);
    if (localDeviceId && (raw.id === localDeviceId || routeIds.includes(localDeviceId))) continue;
    const normHost = (raw.host ?? "").trim().toLowerCase();
    const normName = raw.name.trim().toLowerCase().replace(/\s+/g, " ");
    const key = normHost ? `host:${normHost}` : `name:${normName || raw.id}`;

    const rawRoutes: HandoffTargetRoute[] =
      raw.routes && raw.routes.length > 0
        ? raw.routes
        : [
            {
              target_id: raw.id,
              protocol: raw.protocol,
              host: raw.host,
              supports_video: raw.supports_video,
              supports_audio: raw.supports_audio ?? true,
              supports_multi_room: raw.supports_multi_room,
              requires_pairing: raw.requires_pairing,
              pairing_kind: raw.pairing_kind,
            },
          ];

    const filteredRoutes = rawRoutes.filter((r) => {
      if (needsVideo && r.supports_video === false) return false;
      if (!castFallback && r.protocol === "google_cast" && !raw.supports_cast_web) return false;
      return true;
    });
    if (filteredRoutes.length === 0) continue;

    const existing = grouped.get(key);
    if (!existing) {
      const sorted = [...filteredRoutes].sort((a, b) => protocolRank(a.protocol) - protocolRank(b.protocol));
      grouped.set(key, {
        group_id: key,
        name: raw.name,
        room: raw.room,
        device_type: raw.device_type,
        host: raw.host,
        online: raw.online !== false,
        supports_video: Boolean(raw.supports_video ?? sorted.some((r) => r.supports_video !== false)),
        supports_audio: raw.supports_audio !== false,
        supports_multi_room: Boolean(raw.supports_multi_room ?? sorted.some((r) => r.supports_multi_room)),
        supports_cast_web: Boolean(raw.supports_cast_web),
        best_protocol: sorted[0].protocol,
        best_target_id: sorted[0].target_id,
        routes: sorted,
        active_app: raw.active_app,
        active_title: raw.active_title,
        active_state: raw.active_state,
      });
    } else {
      const seen = new Set(existing.routes.map((r) => `${r.target_id}:${r.protocol}`));
      for (const r of filteredRoutes) {
        const sig = `${r.target_id}:${r.protocol}`;
        if (!seen.has(sig)) {
          existing.routes.push(r);
          seen.add(sig);
        }
      }
      existing.routes.sort((a, b) => protocolRank(a.protocol) - protocolRank(b.protocol));
      existing.best_protocol = existing.routes[0].protocol;
      existing.best_target_id = existing.routes[0].target_id;
      existing.online = existing.online || raw.online !== false;
      existing.supports_video = existing.supports_video || Boolean(raw.supports_video);
      existing.supports_multi_room = existing.supports_multi_room || Boolean(raw.supports_multi_room);
      existing.supports_cast_web = existing.supports_cast_web || Boolean(raw.supports_cast_web);
      existing.room = existing.room || raw.room;
      existing.active_app = existing.active_app || raw.active_app;
      existing.active_title = existing.active_title || raw.active_title;
      existing.active_state = existing.active_state || raw.active_state;
    }
  }

  return Array.from(grouped.values()).sort((a, b) => {
    if (a.online !== b.online) return a.online ? -1 : 1;
    const rankDiff = protocolRank(a.best_protocol) - protocolRank(b.best_protocol);
    return rankDiff !== 0 ? rankDiff : a.name.localeCompare(b.name);
  });
}

export function getOrCreateWebDeviceId(): string {
  const key = "smarthome_launcher_web_device_id";
  try {
    const existing = window.localStorage.getItem(key);
    if (existing) return existing;
    const created = `web_${Math.random().toString(36).slice(2, 10)}`;
    window.localStorage.setItem(key, created);
    return created;
  } catch {
    return "web_session";
  }
}
