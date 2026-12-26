// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import type {
  MeshClipboardItem,
  MeshConnectAction,
  MeshFleetState,
  MeshHandoffAck,
  MeshHandoffKind,
  MeshTogetherRoom,
} from "./deviceMeshTypes";

export async function fetchMeshFleetState(): Promise<MeshFleetState> {
  try {
    const res = await apiJson<Partial<MeshFleetState>>("/api/v1/mesh/devices");
    return {
      devices: res.devices ?? [],
      clipboard: res.clipboard ?? [],
      togetherRooms: res.togetherRooms ?? [],
    };
  } catch {
    return { devices: [], clipboard: [], togetherRooms: [] };
  }
}

export async function sendMeshConnectCommand(
  targetDeviceId: string,
  action: MeshConnectAction,
  options?: { boolValue?: boolean; numberValue?: number; stringValue?: string; fromIndex?: number; toIndex?: number },
): Promise<MeshHandoffAck> {
  return apiJson<MeshHandoffAck>("/api/v1/mesh/connect", {
    method: "POST",
    body: JSON.stringify({
      target_device_id: targetDeviceId,
      action,
      bool_value: options?.boolValue,
      number_value: options?.numberValue,
      string_value: options?.stringValue,
      from_index: options?.fromIndex,
      to_index: options?.toIndex,
    }),
  });
}

export async function dispatchMeshHandoff(params: {
  targetDeviceId: string;
  kind: MeshHandoffKind;
  title: string;
  itemId?: string;
  videoId?: string;
  streamUrl?: string;
  positionMs?: number;
  virtualAppId?: string;
  virtualAppRoute?: string;
  virtualAppStateJson?: string;
  webUrl?: string;
  clipboardText?: string;
  togetherRoomId?: string;
}): Promise<MeshHandoffAck> {
  return apiJson<MeshHandoffAck>("/api/v1/mesh/handoff", {
    method: "POST",
    body: JSON.stringify({
      target_device_id: params.targetDeviceId,
      kind: params.kind,
      title: params.title,
      item_id: params.itemId,
      video_id: params.videoId,
      stream_url: params.streamUrl,
      position_ms: params.positionMs ?? 0,
      virtual_app_id: params.virtualAppId,
      virtual_app_route: params.virtualAppRoute,
      virtual_app_state_json: params.virtualAppStateJson,
      web_url: params.webUrl,
      clipboard_text: params.clipboardText,
      together_room_id: params.togetherRoomId,
      auto_execute: true,
      pause_source_on_ack: true,
    }),
  });
}

export async function pullMeshHandoff(sourceDeviceId: string): Promise<{ ok: boolean; envelope?: Record<string, unknown> }> {
  return apiJson<{ ok: boolean; envelope?: Record<string, unknown> }>(
    `/api/v1/mesh/pull/${encodeURIComponent(sourceDeviceId)}`,
    { method: "POST" },
  );
}

export async function pushMeshClipboard(text: string): Promise<{ ok: boolean; item?: MeshClipboardItem }> {
  return apiJson<{ ok: boolean; item?: MeshClipboardItem }>("/api/v1/mesh/clipboard", {
    method: "POST",
    body: JSON.stringify({ text, mime_type: "text/plain" }),
  });
}

export async function sendMeshTogetherAction(
  action: "create" | "join" | "sync" | "leave",
  room: { roomId?: string; kind?: string; itemId?: string; title?: string; positionMs?: number; isPlaying?: boolean },
): Promise<{ ok: boolean; room?: MeshTogetherRoom | null }> {
  return apiJson<{ ok: boolean; room?: MeshTogetherRoom | null }>("/api/v1/mesh/together", {
    method: "POST",
    body: JSON.stringify({
      action,
      room_id: room.roomId ?? "",
      kind: room.kind ?? "music_audio",
      item_id: room.itemId ?? "",
      title: room.title ?? "",
      position_ms: room.positionMs ?? 0,
      is_playing: room.isPlaying ?? true,
    }),
  });
}
