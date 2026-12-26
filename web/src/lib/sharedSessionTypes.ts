// SPDX-License-Identifier: GPL-3.0-only
export const SHARED_SESSION_SCHEMA = "shared-session-v1" as const;

export type SharedSessionAppKind =
  | "music_hub"
  | "cinema"
  | "video_youtube"
  | "live_tv"
  | "hermes_ai"
  | "nexscore"
  | "web_ambient";

export type PlaybackMode = "host_speaker" | "synced";

export type QueueMode = "round_robin" | "fifo";

export type ParticipantRole = "host" | "guest";

export type ParticipantStatus = "active" | "pending" | "kicked";

export type GuestPlaybackAction =
  | "play"
  | "pause"
  | "toggle"
  | "previous"
  | "next"
  | "seek"
  | "volume"
  | "mute";

export interface SharedSessionPermissions {
  queueView: boolean;
  queueAdd: boolean;
  queueRemoveOwn: boolean;
  queueRemoveAny: boolean;
  queueReorder: boolean;
  playbackPlayPause: boolean;
  playbackSkip: boolean;
  playbackSeek: boolean;
  volumeControl: boolean;
}

export const DEFAULT_GUEST_PERMISSIONS: SharedSessionPermissions = {
  queueView: true,
  queueAdd: true,
  queueRemoveOwn: true,
  queueRemoveAny: false,
  queueReorder: false,
  playbackPlayPause: false,
  playbackSkip: false,
  playbackSeek: false,
  volumeControl: false,
};

export const PERMISSION_META: Array<{
  key: keyof SharedSessionPermissions;
  label: string;
  shortLabel: string;
  group: "queue" | "playback";
}> = [
  { key: "queueView", label: "View queue", shortLabel: "View", group: "queue" },
  { key: "queueAdd", label: "Add tracks to queue", shortLabel: "Add", group: "queue" },
  { key: "queueRemoveOwn", label: "Remove own tracks", shortLabel: "Del own", group: "queue" },
  { key: "queueRemoveAny", label: "Remove any track", shortLabel: "Del any", group: "queue" },
  { key: "queueReorder", label: "Reorder queue", shortLabel: "Reorder", group: "queue" },
  { key: "playbackPlayPause", label: "Play / Pause", shortLabel: "Play", group: "playback" },
  { key: "playbackSkip", label: "Skip / Previous", shortLabel: "Skip", group: "playback" },
  { key: "playbackSeek", label: "Seek timeline", shortLabel: "Seek", group: "playback" },
  { key: "volumeControl", label: "Control volume", shortLabel: "Volume", group: "playback" },
];

export const SESSION_APP_OPTIONS: Array<{
  kind: SharedSessionAppKind;
  label: string;
  badge: string;
}> = [
  { kind: "music_hub", label: "Music Hub", badge: "Music Hub Jam" },
  { kind: "cinema", label: "Cinema", badge: "Watch Party" },
  { kind: "video_youtube", label: "YouTube Video", badge: "Video Party" },
  { kind: "live_tv", label: "Live TV", badge: "Live TV Party" },
  { kind: "hermes_ai", label: "Hermes AI", badge: "AI Co-Session" },
  { kind: "nexscore", label: "NexScore", badge: "Score Session" },
  { kind: "web_ambient", label: "Ambient Web", badge: "Ambient Room" },
];

export function getAppKindBadge(kind: SharedSessionAppKind): string {
  return SESSION_APP_OPTIONS.find((item) => item.kind === kind)?.badge ?? "Shared Session";
}

export interface SharedSessionConfig {
  title: string;
  appKind: SharedSessionAppKind;
  playbackMode: PlaybackMode;
  queueMode: QueueMode;
  passwordRequired: boolean;
  maxParticipants: number;
  knockToJoin: boolean;
  voteToSkipPercent: number;
  rateLimitPerMinute: number;
  defaultPermissions: SharedSessionPermissions;
  expiresAtEpochMs?: number | null;
}

export interface SharedSessionParticipant {
  id: string;
  displayName: string;
  role: ParticipantRole;
  status: ParticipantStatus;
  joinedAtEpochMs: number;
  permissions: SharedSessionPermissions;
  isSelf?: boolean;
}

export interface SharedSessionQueueItem {
  id: string;
  title: string;
  artist?: string;
  artworkUrl?: string;
  durationMs?: number;
  streamUrl?: string;
  videoId?: string;
  provider?: string;
  addedByParticipantId?: string;
  addedByName: string;
  addedAtEpochMs: number;
}

export interface SharedSessionNowPlaying {
  itemId?: string;
  title: string;
  artist?: string;
  artworkUrl?: string;
  isPlaying: boolean;
  positionMs: number;
  durationMs: number;
  volume: number;
  muted?: boolean;
  updatedAtEpochMs?: number;
}

export interface SharedSessionReaction {
  id?: string;
  emoji: string;
  participantId?: string;
  displayName?: string;
  timestampMs: number;
}

export interface SharedSessionState {
  sessionId: string;
  shareToken: string;
  shareUrl?: string;
  title: string;
  appKind: SharedSessionAppKind;
  playbackMode: PlaybackMode;
  queueMode: QueueMode;
  active: boolean;
  expired?: boolean;
  ended?: boolean;
  hostName?: string;
  participantCount: number;
  maxParticipants: number;
  voteToSkipCount: number;
  voteToSkipNeeded: number;
  hasVotedToSkip?: boolean;
  nowPlaying: SharedSessionNowPlaying | null;
  queue: SharedSessionQueueItem[];
  participants: SharedSessionParticipant[];
  permissions: SharedSessionPermissions;
  recentReactions?: SharedSessionReaction[];
  me?: SharedSessionParticipant;
  config?: SharedSessionConfig;
  expiresAtEpochMs?: number | null;
  createdAtEpochMs?: number;
}

export interface SessionJoinPreview {
  sessionId?: string;
  shareToken: string;
  title: string;
  appKind: SharedSessionAppKind;
  playbackMode: PlaybackMode;
  queueMode: QueueMode;
  hostName?: string;
  passwordRequired: boolean;
  knockToJoin: boolean;
  participantCount: number;
  maxParticipants: number;
  active: boolean;
  expired?: boolean;
  ended?: boolean;
  nowPlayingTitle?: string;
  nowPlayingArtist?: string;
  artworkUrl?: string;
}

export interface CreateSessionRequest {
  title: string;
  appKind: SharedSessionAppKind;
  playbackMode: PlaybackMode;
  queueMode: QueueMode;
  password?: string;
  maxParticipants: number;
  knockToJoin: boolean;
  voteToSkipPercent: number;
  rateLimitPerMinute: number;
  ttlMinutes?: number;
  defaultPermissions: SharedSessionPermissions;
}

export interface JoinSessionResponse {
  ok: boolean;
  status: "active" | "pending" | "denied";
  guestToken?: string;
  participant?: SharedSessionParticipant;
  state?: SharedSessionState;
  message?: string;
  error?: string;
}

export interface GuestCatalogSearchItem {
  id: string;
  title: string;
  artist?: string;
  artworkUrl?: string;
  durationMs?: number;
  streamUrl?: string;
  videoId?: string;
  provider?: string;
}
