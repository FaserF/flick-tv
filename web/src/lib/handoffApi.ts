import { apiJson, apiUrl, isPreviewMode } from "./api";
import {
  normalizeClipboardEntry,
  normalizeHandoffTarget,
  normalizeLiveActivity,
} from "./handoffNormalize";
import type {
  ClipboardEntry,
  HandoffContentKind,
  HandoffDeviceGroup,
  HandoffDispatchRequest,
  HandoffDispatchResponse,
  HandoffTargetInfo,
  LiveActivityRecord,
  ProximitySuggestion,
  ReceiverSessionPayload,
  RoomAutoHandoffRule,
  TogetherRoomState,
  UniversalHandoffPayload,
} from "./handoffTypes";

export interface HandoffTargetsResponse {
  targets: HandoffTargetInfo[];
  groups: HandoffDeviceGroup[];
}

export interface FileUploadResponse {
  ok: boolean;
  token?: string;
  url?: string;
  download_url?: string;
  file_name?: string;
  mime_type?: string;
  size_bytes?: number;
}

export interface ProximityStateResponse {
  current_room?: string | null;
  suggestion?: ProximitySuggestion | null;
  rules: RoomAutoHandoffRule[];
}

function asArray<T>(val: unknown): T[] {
  return Array.isArray(val) ? (val as T[]) : [];
}

export async function fetchHandoffTargets(kind?: HandoffContentKind): Promise<HandoffTargetsResponse> {
  const qs = kind ? `?kind=${encodeURIComponent(kind)}` : "";
  try {
    const res = await apiJson<{
      targets?: unknown[];
      groups?: HandoffDeviceGroup[];
    }>(`/api/v1/handoff/targets${qs}`);
    const targets = asArray<unknown>(res.targets)
      .map(normalizeHandoffTarget)
      .filter((x): x is HandoffTargetInfo => x !== null);
    return {
      targets,
      groups: asArray<HandoffDeviceGroup>(res.groups),
    };
  } catch {
    return { targets: [], groups: [] };
  }
}

export async function dispatchHandoff(req: HandoffDispatchRequest): Promise<HandoffDispatchResponse> {
  try {
    return await apiJson<HandoffDispatchResponse>("/api/v1/handoff", {
      method: "POST",
      body: JSON.stringify({
        target_ids: req.target_ids,
        target_id: req.target_ids[0],
        forced_protocol: req.forced_protocol ?? undefined,
        source_device: req.source_device_id,
        source_device_id: req.source_device_id,
        ...req.payload,
        payload: req.payload,
      }),
    });
  } catch (err) {
    return {
      ok: false,
      status: "failed",
      message: err instanceof Error ? err.message : "Offline",
    };
  }
}

export async function approveHandoff(handoffId: string): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>(`/api/v1/handoff/${encodeURIComponent(handoffId)}/approve`, {
      method: "POST",
    });
  } catch {
    return { ok: false };
  }
}

export async function rejectHandoff(handoffId: string): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>(`/api/v1/handoff/${encodeURIComponent(handoffId)}/reject`, {
      method: "POST",
    });
  } catch {
    return { ok: false };
  }
}

export async function pullHandoffFromDevice(
  sourceDeviceId: string,
  requesterDeviceId: string,
  payload?: Partial<UniversalHandoffPayload>,
): Promise<HandoffDispatchResponse> {
  try {
    return await apiJson<HandoffDispatchResponse>("/api/v1/handoff/pull", {
      method: "POST",
      body: JSON.stringify({
        requester_device_id: requesterDeviceId,
        requester_device_name: "Web Hub",
        source_device_id: sourceDeviceId,
        ...payload,
      }),
    });
  } catch (err) {
    return {
      ok: false,
      status: "failed",
      message: err instanceof Error ? err.message : "Offline",
    };
  }
}

export async function controlHandoff(
  targetId: string,
  action: "play" | "pause" | "seek" | "volume" | "previous" | "next" | "stop",
  extra?: { position_ms?: number; volume?: number; handoff_id?: string },
): Promise<{ ok: boolean; error?: string }> {
  try {
    return await apiJson<{ ok: boolean; error?: string }>("/api/v1/handoff/control", {
      method: "POST",
      body: JSON.stringify({ target_id: targetId, action, ...extra }),
    });
  } catch {
    return { ok: false, error: "Offline" };
  }
}

export async function uploadHandoffFile(file: File): Promise<FileUploadResponse> {
  const body = new FormData();
  body.append("file", file);
  try {
    const resp = await fetch(apiUrl("/api/v1/handoff/file"), {
      method: "POST",
      body,
      credentials: "same-origin",
    });
    if (!resp.ok) return { ok: false };
    const data = (await resp.json()) as FileUploadResponse;
    return {
      ...data,
      url: data.download_url ?? data.url,
      ok: data.ok !== false,
    };
  } catch {
    return { ok: false };
  }
}

export async function fetchReceiverSession(token: string): Promise<ReceiverSessionPayload | null> {
  try {
    const res = await apiJson<
      ReceiverSessionPayload & { session?: ReceiverSessionPayload; payload?: ReceiverSessionPayload }
    >(`/api/v1/handoff/receiver-session/${encodeURIComponent(token)}`);
    return res.payload ?? res.session ?? res;
  } catch {
    return null;
  }
}

export async function fetchProximityState(): Promise<ProximityStateResponse> {
  try {
    const res = await apiJson<Partial<ProximityStateResponse>>("/api/v1/handoff/proximity");
    return {
      current_room: res.current_room ?? null,
      suggestion: res.suggestion ?? null,
      rules: asArray<RoomAutoHandoffRule>(res.rules),
    };
  } catch {
    return { current_room: null, suggestion: null, rules: [] };
  }
}

export async function reportProximity(room: string, deviceId?: string): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>("/api/v1/handoff/proximity", {
      method: "POST",
      body: JSON.stringify({ room, device_id: deviceId }),
    });
  } catch {
    return { ok: false };
  }
}

export async function saveProximityRule(rule: RoomAutoHandoffRule): Promise<{ ok: boolean }> {
  try {
    const primaryTargetId = rule.primary_target_id ?? rule.target_id ?? "";
    return await apiJson<{ ok: boolean }>("/api/v1/handoff/proximity/rules", {
      method: "POST",
      body: JSON.stringify({
        room: rule.room,
        primary_target_id: primaryTargetId,
        auto_switch: rule.auto_switch,
      }),
    });
  } catch {
    return { ok: false };
  }
}

export async function fetchClipboardHistory(): Promise<ClipboardEntry[]> {
  if (await isPreviewMode()) return [];
  try {
    const res = await apiJson<{ entries?: unknown[]; items?: unknown[] }>(
      "/api/v1/handoff/clipboard",
    );
    return asArray<unknown>(res.entries ?? res.items)
      .map(normalizeClipboardEntry)
      .filter((x): x is ClipboardEntry => x !== null);
  } catch {
    return [];
  }
}

export async function pushClipboardEntry(entry: {
  text: string;
  kind?: "text" | "url" | "snippet";
  source_device_id?: string;
  source_device_name?: string;
  is_sensitive?: boolean;
}): Promise<{ ok: boolean; entry?: ClipboardEntry; blocked?: boolean; reason?: string }> {
  try {
    const resp = await fetch(apiUrl("/api/v1/handoff/clipboard"), {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ...entry, content: entry.text }),
    });
    if (resp.status === 422) {
      const errBody = (await resp.json().catch(() => ({}))) as { detail?: string };
      return { ok: false, blocked: true, reason: errBody.detail ?? "blocked" };
    }
    if (!resp.ok) return { ok: false, reason: `HTTP ${resp.status}` };
    const data = (await resp.json()) as { ok?: boolean; entry?: unknown };
    return {
      ok: data.ok !== false,
      entry: normalizeClipboardEntry(data.entry) ?? undefined,
    };
  } catch {
    return { ok: false, reason: "Offline" };
  }
}

export async function deleteClipboardEntry(id?: string): Promise<{ ok: boolean }> {
  const pathId = encodeURIComponent(id && id.trim() ? id.trim() : "all");
  try {
    return await apiJson<{ ok: boolean }>(`/api/v1/handoff/clipboard/${pathId}`, {
      method: "DELETE",
    });
  } catch {
    return { ok: false };
  }
}

export async function fetchLiveActivities(): Promise<LiveActivityRecord[]> {
  try {
    const res = await apiJson<{ activities?: unknown[] }>("/api/v1/handoff/live-activities");
    return asArray<unknown>(res.activities)
      .map(normalizeLiveActivity)
      .filter((x): x is LiveActivityRecord => x !== null);
  } catch {
    return [];
  }
}

export async function upsertLiveActivity(activity: LiveActivityRecord): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>("/api/v1/handoff/live-activities", {
      method: "POST",
      body: JSON.stringify({
        activity_id: activity.id,
        kind: activity.kind,
        title: activity.title,
        subtitle: activity.subtitle ?? "",
        source_device_id: activity.device_id ?? "",
        progress: activity.progress ?? null,
        action_route: activity.route ?? "",
        metadata: activity.state ?? {},
      }),
    });
  } catch {
    return { ok: false };
  }
}

export async function deleteLiveActivity(id: string): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>(
      `/api/v1/handoff/live-activities/${encodeURIComponent(id)}`,
      { method: "DELETE" },
    );
  } catch {
    return { ok: false };
  }
}

export async function pairAirPlay(
  targetId: string,
  pin?: string,
): Promise<{ ok: boolean; status?: string; message?: string }> {
  try {
    return await apiJson("/api/v1/handoff/pair/airplay", {
      method: "POST",
      body: JSON.stringify({ device_id: targetId, pin: pin ?? "" }),
    });
  } catch {
    return { ok: false, message: "Offline" };
  }
}

export async function pairMatter(
  targetId: string,
  setupCode?: string,
): Promise<{ ok: boolean; status?: string; message?: string }> {
  try {
    return await apiJson("/api/v1/handoff/pair/matter", {
      method: "POST",
      body: JSON.stringify({ device_id: targetId, setup_code: setupCode ?? "" }),
    });
  } catch {
    return { ok: false, message: "Offline" };
  }
}

export async function syncTogetherHandoff(req: {
  room_id?: string;
  name?: string;
  action: "create" | "join" | "sync" | "leave" | "react";
  media_kind?: "music" | "cinema" | "youtube" | "live_tv";
  item_id?: string;
  position_ms?: number;
  is_playing?: boolean;
  client_ts_ms?: number;
  reaction?: string;
}): Promise<{ ok: boolean; room?: TogetherRoomState }> {
  try {
    if (req.action === "join" && req.room_id) {
      return await apiJson(`/api/v1/handoff/together/${encodeURIComponent(req.room_id)}/join`, {
        method: "POST",
      });
    }
    if (req.action === "sync" && req.room_id) {
      return await apiJson("/api/v1/handoff/together/sync", {
        method: "POST",
        body: JSON.stringify({
          room_id: req.room_id,
          track_id: req.item_id ?? "",
          position_sec: Math.max(0, (req.position_ms ?? 0) / 1000),
          playing: Boolean(req.is_playing),
          media_kind: req.media_kind,
          client_ts_ms: req.client_ts_ms ?? Date.now(),
        }),
      });
    }
    if (req.action === "react" && req.room_id) {
      return await apiJson("/api/v1/handoff/together/react", {
        method: "POST",
        body: JSON.stringify({ room_id: req.room_id, emoji: req.reaction ?? "❤️" }),
      });
    }
    return await apiJson("/api/v1/handoff/together", {
      method: "POST",
      body: JSON.stringify({
        name: req.name ?? "Listening Room",
        media_kind: req.media_kind ?? "music",
        item_id: req.item_id ?? "",
      }),
    });
  } catch {
    return { ok: false };
  }
}
