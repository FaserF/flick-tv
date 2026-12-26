// SPDX-License-Identifier: GPL-3.0-only
export type MeshPlatform = "android_phone" | "android_tv" | "windows_desktop" | "web_pwa";

export type MeshConnectAction =
  | "play"
  | "pause"
  | "toggle"
  | "stop"
  | "next"
  | "previous"
  | "seek"
  | "volume"
  | "mute"
  | "shuffle"
  | "repeat"
  | "audio_only"
  | "queue_add"
  | "queue_remove"
  | "queue_reorder"
  | "queue_jump"
  | "transfer";

export type MeshHandoffKind =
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
  | "together_join";

export interface MeshQueueTrack {
  id: string;
  title: string;
  artist?: string;
  album?: string;
  artworkUrl?: string;
  streamUrl?: string;
  provider?: string;
  durationMs?: number;
}

export interface MeshPlaybackState {
  trackId?: string;
  title: string;
  artist?: string;
  album?: string;
  artworkUrl?: string;
  streamUrl?: string;
  provider?: string;
  positionMs?: number;
  durationMs?: number;
  isPlaying: boolean;
  volume?: number;
  muted?: boolean;
  shuffle?: boolean;
  repeatMode?: "off" | "all" | "one";
  audioOnly?: boolean;
  queue?: MeshQueueTrack[];
  queueIndex?: number;
  updatedAtEpochMs?: number;
}

export interface MeshActivityState {
  appId: string;
  kind: MeshHandoffKind;
  title: string;
  subtitle?: string;
  artworkUrl?: string;
  itemId?: string;
  videoId?: string;
  route?: string;
  stateJson?: string;
  webUrl?: string;
  playback?: MeshPlaybackState;
  updatedAtEpochMs?: number;
}

export interface MeshDevice {
  deviceId: string;
  name: string;
  platform: MeshPlatform;
  online: boolean;
  isLocal?: boolean;
  transport?: string;
  room?: string;
  capabilities?: string[];
  activeActivity?: MeshActivityState;
}

export interface MeshClipboardItem {
  id: string;
  text: string;
  mimeType: string;
  sourceDeviceId: string;
  sourceDeviceName?: string;
  updatedAtEpochMs: number;
}

export interface MeshTogetherRoom {
  roomId: string;
  hostDeviceId: string;
  kind: string;
  itemId: string;
  title?: string;
  positionMs: number;
  isPlaying: boolean;
  participants: string[];
  serverTimestampMs: number;
}

export interface MeshFleetState {
  devices: MeshDevice[];
  clipboard: MeshClipboardItem[];
  togetherRooms: MeshTogetherRoom[];
}

export interface MeshHandoffAck {
  handoffId: string;
  targetDeviceId: string;
  ok: boolean;
  message?: string;
  transport?: string;
}
