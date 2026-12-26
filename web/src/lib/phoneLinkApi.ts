import { apiJson } from "./api";

export interface LinkedDevice {
  device_id: string;
  name: string;
  platform?: string;
  ws_connected?: boolean;
  battery_pct?: number | null;
  charging?: boolean;
  ringer_mode?: string;
}

export interface MobileNotification {
  key?: string;
  id?: string;
  pkg?: string;
  app?: string;
  title?: string;
  text?: string;
  has_inline_reply?: boolean;
  source?: string;
  badge?: string;
  ai_draft_reply?: { text: string; confidence?: number; context_summary?: string; model_tier?: string } | null;
  ai_reflex_prompt?: { pattern_id: string; question: string; proposed_action: string } | null;
}

export interface SmsEntry {
  address?: string;
  sender?: string;
  body?: string;
  date?: number;
  type?: string;
}

export interface CallEntry {
  number?: string;
  name?: string;
  type?: string;
  duration?: number;
}

export interface PhotoEntry {
  id: string;
  name?: string;
  thumb_b64?: string;
  mime?: string;
}

export interface RemoteFileEntry {
  name: string;
  folder?: string;
  size?: number;
}

export interface MobileStatusResponse {
  ok: boolean;
  devices: LinkedDevice[];
  notifications: MobileNotification[];
  sms: SmsEntry[];
  calls: CallEntry[];
  photos: PhotoEntry[];
}

export const fetchMobileStatus = (deviceId?: string) =>
  apiJson<MobileStatusResponse>(
    deviceId ? `/api/v1/mobile/status?device_id=${encodeURIComponent(deviceId)}` : "/api/v1/mobile/status",
  );

export const sendMobileCommand = (deviceId: string, action: string, params: Record<string, unknown> = {}) =>
  apiJson<{ ok: boolean; blocked?: boolean; status?: string; result?: Record<string, unknown>; error?: string }>(
    "/api/v1/mobile/command",
    { method: "POST", body: JSON.stringify({ device_id: deviceId, action, params }) },
  );

export const sendMobileSms = (deviceId: string, to: string, body: string) =>
  apiJson<{ ok: boolean; blocked?: boolean; error?: string }>("/api/v1/mobile/sms/send", {
    method: "POST",
    body: JSON.stringify({ device_id: deviceId, to, body }),
  });

export const replyMobileNotification = (deviceId: string, key: string, text: string) =>
  apiJson<{ ok: boolean; error?: string }>("/api/v1/mobile/notifications/reply", {
    method: "POST",
    body: JSON.stringify({ device_id: deviceId, key, text }),
  });

export const dismissMobileNotification = (deviceId: string, key: string) =>
  apiJson<{ ok: boolean }>("/api/v1/mobile/notifications/dismiss", {
    method: "POST",
    body: JSON.stringify({ device_id: deviceId, key }),
  });

export const dialMobileCall = (deviceId: string, number: string) =>
  apiJson<{ ok: boolean }>("/api/v1/mobile/calls/dial", {
    method: "POST",
    body: JSON.stringify({ device_id: deviceId, number }),
  });

export const fetchMobilePhotos = (deviceId: string) =>
  apiJson<{ ok: boolean; result?: { photos?: PhotoEntry[] }; photos?: PhotoEntry[] }>(
    `/api/v1/mobile/photos?device_id=${encodeURIComponent(deviceId)}&limit=24`,
  );

export const fetchMobileFiles = (deviceId: string, folder = "download") =>
  apiJson<{ ok: boolean; result?: { files?: RemoteFileEntry[] }; files?: RemoteFileEntry[] }>(
    `/api/v1/mobile/files?device_id=${encodeURIComponent(deviceId)}&folder=${encodeURIComponent(folder)}`,
  );

export const startWebRtcSession = (targetDeviceId: string) =>
  apiJson<{ ok: boolean; blocked?: boolean; status?: string; session?: { session_id: string }; session_id?: string }>(
    "/api/v1/remote/webrtc/session",
    { method: "POST", body: JSON.stringify({ target_device_id: targetDeviceId }) },
  );

export const stopWebRtcSession = (sessionId: string) =>
  apiJson<{ ok: boolean }>("/api/v1/remote/webrtc/signal", {
    method: "POST",
    body: JSON.stringify({ session_id: sessionId, signal_type: "stop" }),
  });

export const fetchWebRtcFrame = (sessionId: string) =>
  apiJson<{ ok: boolean; has_frame: boolean; frame_b64?: string; mime?: string; protected?: boolean }>(
    `/api/v1/remote/webrtc/frame/${encodeURIComponent(sessionId)}`,
  );

export const sendRemoteInput = (targetDeviceId: string, action: string, params: Record<string, unknown> = {}) =>
  apiJson<{ ok: boolean; blocked?: boolean }>("/api/v1/remote/input", {
    method: "POST",
    body: JSON.stringify({ target_device_id: targetDeviceId, action, params }),
  });
