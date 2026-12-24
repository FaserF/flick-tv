import { apiJson, apiUrl } from "./api";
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
      targets?: HandoffTargetInfo[];
      groups?: HandoffDeviceGroup[];
    }>(`/api/v1/handoff/targets${qs}`);
    return {
      targets: asArray<HandoffTargetInfo>(res.targets),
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
        forced_protocol: req.forced_protocol ?? undefined,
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
  targetDeviceId: string,
  payload?: Partial<UniversalHandoffPayload>,
): Promise<HandoffDispatchResponse> {
  try {
    return await apiJson<HandoffDispatchResponse>("/api/v1/handoff/pull", {
      method: "POST",
      body: JSON.stringify({
        source_device_id: sourceDeviceId,
        target_device_id: targetDeviceId,
        pull_from_device_id: sourceDeviceId,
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
    return { ...data, ok: data.ok !== false };
  } catch {
    return { ok: false };
  }
}

export async function fetchReceiverSession(token: string): Promise<ReceiverSessionPayload | null> {
  try {
    const res = await apiJson<ReceiverSessionPayload & { session?: ReceiverSessionPayload }>(
      `/api/v1/handoff/receiver-session/${encodeURIComponent(token)}`,
    );
    return res.session ?? res;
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
    return await apiJson<{ ok: boolean }>("/api/v1/handoff/proximity/rules", {
      method: "POST",
      body: JSON.stringify(rule),
    });
  } catch {
    return { ok: false };
  }
}

export async function fetchClipboardHistory(): Promise<ClipboardEntry[]> {
  try {
    const res = await apiJson<{ entries?: ClipboardEntry[]; items?: ClipboardEntry[] }>(
      "/api/v1/handoff/clipboard",
    );
    return asArray<ClipboardEntry>(res.entries ?? res.items);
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
    return await apiJson("/api/v1/handoff/clipboard", {
      method: "POST",
      body: JSON.stringify(entry),
    });
  } catch {
    return { ok: false, reason: "Offline" };
  }
}

export async function deleteClipboardEntry(id?: string): Promise<{ ok: boolean }> {
  const qs = id ? `?id=${encodeURIComponent(id)}` : "";
  try {
    return await apiJson<{ ok: boolean }>(`/api/v1/handoff/clipboard${qs}`, {
      method: "DELETE",
    });
  } catch {
    return { ok: false };
  }
}

export async function fetchLiveActivities(): Promise<LiveActivityRecord[]> {
  try {
    const res = await apiJson<{ activities?: LiveActivityRecord[] }>("/api/v1/handoff/live-activities");
    return asArray<LiveActivityRecord>(res.activities);
  } catch {
    return [];
  }
}

export async function upsertLiveActivity(activity: LiveActivityRecord): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>("/api/v1/handoff/live-activities", {
      method: "POST",
      body: JSON.stringify(activity),
    });
  } catch {
    return { ok: false };
  }
}

export async function deleteLiveActivity(id: string): Promise<{ ok: boolean }> {
  try {
    return await apiJson<{ ok: boolean }>(
      `/api/v1/handoff/live-activities?id=${encodeURIComponent(id)}`,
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
      body: JSON.stringify({ target_id: targetId, pin }),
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
      body: JSON.stringify({ target_id: targetId, setup_code: setupCode }),
    });
  } catch {
    return { ok: false, message: "Offline" };
  }
}

export async function syncTogetherHandoff(req: {
  room_id?: string;
  action: "create" | "join" | "sync" | "leave" | "react";
  media_kind?: "music" | "cinema" | "youtube" | "live_tv";
  item_id?: string;
  position_ms?: number;
  is_playing?: boolean;
  client_ts_ms?: number;
  reaction?: string;
}): Promise<{ ok: boolean; room?: TogetherRoomState }> {
  try {
    return await apiJson("/api/v1/handoff/together", {
      method: "POST",
      body: JSON.stringify({ ...req, client_ts_ms: req.client_ts_ms ?? Date.now() }),
    });
  } catch {
    return { ok: false };
  }
}
