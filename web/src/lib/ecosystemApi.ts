import { apiJson, apiUrl } from "./api";
import { APP_IDENTITY } from "../config/appIdentity";

export interface NotificationItem {
  id: string;
  title?: string;
  body?: string;
  message?: string;
  category?: string;
  priority?: number;
  state?: string;
  created_at?: number;
  source?: string;
  badge?: string;
  ai_draft_reply?: { text: string; confidence?: number; context_summary?: string; model_tier?: string } | null;
  ai_reflex_prompt?: { pattern_id: string; question: string; proposed_action: string } | null;
}

export interface PendingCall {
  id: string;
  caller?: string;
  reason?: string;
  created_at?: number;
}

export interface EcosystemSnapshot {
  ok: boolean;
  entities: Record<string, string>;
  states: Record<string, string>;
  custom_integrations?: string[];
}

export interface BackupEntry {
  backup_id: string;
  device_id?: string;
  created_at?: number;
  size_bytes?: number;
  app_version?: string;
  note?: string;
}

export interface UpdateStatus {
  ok?: boolean;
  platform?: string;
  channel?: string;
  current_version?: string;
  latest_version?: string;
  has_update?: boolean;
  release_url?: string;
  download_url?: string;
  asset_name?: string;
}

export interface PlaybackState {
  is_playing?: boolean;
  title?: string;
  artist?: string;
  album?: string;
  position_ms?: number;
  duration_ms?: number;
  volume?: number;
  active_cast_target?: string | null;
}

export interface CastDevice {
  id: string;
  name: string;
  model?: string;
  kind?: "chromecast" | "home_assistant" | string;
}

export interface TogetherRoom {
  room_id: string;
  name: string;
  host_user_id?: string;
  queue_mode?: string;
  playing?: boolean;
  participant_count?: number;
  participants?: string[];
  invite_code?: string;
}

export async function fetchNotifications(limit = 20): Promise<NotificationItem[]> {
  const res = await apiJson<{ notifications?: NotificationItem[] }>(`/api/v1/notifications?limit=${limit}`);
  return res.notifications ?? [];
}

export async function updateNotificationState(
  id: string,
  state: "read" | "unread" | "dismissed" | "snoozed",
  snoozeSeconds = 0,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(`/api/v1/notifications/${encodeURIComponent(id)}/state`, {
    method: "POST",
    body: JSON.stringify({ state, snooze_seconds: snoozeSeconds }),
  });
}

export async function fetchPendingCalls(): Promise<PendingCall[]> {
  const res = await apiJson<{ calls?: PendingCall[]; pending?: PendingCall[] }>("/api/calls/pending");
  return res.calls ?? res.pending ?? [];
}

export async function fetchEcosystemSnapshot(): Promise<EcosystemSnapshot> {
  return apiJson<EcosystemSnapshot>("/api/smarthome/ecosystem");
}

export async function toggleSmartHomeEntity(entityId: string): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/smarthome/toggle", {
    method: "POST",
    body: JSON.stringify({ entity_id: entityId }),
  });
}

export async function callSmartHomeService(
  entityId: string,
  service: string,
  data: Record<string, unknown>,
): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/smarthome/service", {
    method: "POST",
    body: JSON.stringify({ entity_id: entityId, service, data }),
  });
}

export async function sendTvRemoteCommand(command: string, entityId = "remote.living_room_tv"): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>("/api/smarthome/remote/command", {
    method: "POST",
    body: JSON.stringify({ command, entity_id: entityId }),
  });
}

export async function listLauncherBackups(deviceId = "default"): Promise<BackupEntry[]> {
  try {
    const res = await apiJson<{ backups?: BackupEntry[] }>(
      `/api/v1/launcher/backups?device_id=${encodeURIComponent(deviceId)}`,
    );
    return res.backups ?? [];
  } catch {
    const res = await apiJson<{ backups?: BackupEntry[] }>("/api/backups/list");
    return res.backups ?? [];
  }
}

export async function createLauncherBackupSnapshot(deviceId = "default", note = "Web Hub"): Promise<BackupEntry | null> {
  const form = new FormData();
  form.append("device_id", deviceId);
  form.append("note", note);
  form.append("app_version", "web");
  const blob = new Blob([JSON.stringify({ source: "web-hub", created_at: Date.now(), device_id: deviceId })], {
    type: "application/zip",
  });
  form.append("archive", blob, `snapshot_${Date.now()}.zip`);
  const resp = await fetch(apiUrl("/api/v1/launcher/backups"), {
    method: "POST",
    credentials: "same-origin",
    body: form,
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  const data = (await resp.json()) as { backup?: BackupEntry };
  return data.backup ?? null;
}

export function getLauncherBackupDownloadUrl(backupId: string, deviceId = "default"): string {
  return apiUrl(`/api/v1/launcher/backups/${encodeURIComponent(backupId)}?device_id=${encodeURIComponent(deviceId)}`);
}

export async function deleteLauncherBackup(backupId: string, deviceId = "default"): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(
    `/api/v1/launcher/backups/${encodeURIComponent(backupId)}?device_id=${encodeURIComponent(deviceId)}`,
    { method: "DELETE" },
  );
}

export interface FleetBackupDeviceMeta {
  backup_id: string;
  device_id: string;
  platform: string;
  created_at: number;
  last_checked_at?: number;
  size_bytes: number;
  sha256: string;
  content_sha256?: string;
  format?: string;
  app_version?: string;
  note?: string;
  auto?: boolean;
}

export async function uploadLauncherConfigBackup(
  doc: { meta: { deviceId: string; platform: string; appVersion: string; contentSha256: string } },
  opts?: { auto?: boolean; note?: string },
): Promise<{ ok: boolean; unchanged?: boolean; backup?: FleetBackupDeviceMeta }> {
  const form = new FormData();
  form.append("device_id", doc.meta.deviceId);
  form.append("platform", doc.meta.platform);
  form.append("app_version", doc.meta.appVersion || "web");
  form.append("content_sha256", doc.meta.contentSha256 || "");
  form.append("note", opts?.note ?? "Web PWA");
  form.append("auto", String(Boolean(opts?.auto)));
  const blob = new Blob([JSON.stringify(doc, null, 2)], { type: "application/json" });
  form.append("archive", blob, "latest.json");
  const resp = await fetch(apiUrl("/api/v1/launcher/backups"), {
    method: "POST",
    credentials: "same-origin",
    body: form,
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  return (await resp.json()) as { ok: boolean; unchanged?: boolean; backup?: FleetBackupDeviceMeta };
}

export async function downloadLatestLauncherBackup(deviceId: string): Promise<string> {
  const resp = await fetch(apiUrl(`/api/v1/launcher/backups/latest?device_id=${encodeURIComponent(deviceId)}`), {
    credentials: "same-origin",
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  return resp.text();
}

export async function listFleetBackupDevices(): Promise<FleetBackupDeviceMeta[]> {
  try {
    const res = await apiJson<{ devices?: FleetBackupDeviceMeta[] }>("/api/v1/launcher/backups/devices");
    return res.devices ?? [];
  } catch {
    return [];
  }
}

export async function fetchFleetUpdateStatus(): Promise<UpdateStatus> {
  try {
    return await apiJson<UpdateStatus>("/api/v1/updates/check?platform=web&channel=beta");
  } catch {
    return apiJson<UpdateStatus>("/api/updates/status");
  }
}

export interface ManagedUpdateItem {
  id: string;
  provider_id: string;
  category: string;
  category_label?: string;
  title: string;
  source_label?: string;
  installed_version: string;
  latest_version: string;
  skipped_version?: string;
  has_update: boolean;
  phase: string;
  progress_pct?: number | null;
  changelog_markdown?: string;
  release_url?: string;
  icon_url?: string;
  supports_remote_trigger?: boolean;
  supports_backup?: boolean;
  supports_skip?: boolean;
  supports_release_notes?: boolean;
}

export async function fetchManagedUpdateItems(): Promise<{ items: ManagedUpdateItem[] }> {
  return apiJson<{ items: ManagedUpdateItem[] }>("/api/v1/updates/items");
}

export async function triggerUpdateEngineCheck(): Promise<{ items: ManagedUpdateItem[] }> {
  return apiJson<{ items: ManagedUpdateItem[] }>("/api/v1/updates/check", { method: "POST", body: JSON.stringify({ force: true }) });
}

export async function installManagedUpdateItem(itemId: string, backup?: boolean): Promise<{ ok: boolean; error?: string }> {
  return apiJson<{ ok: boolean; error?: string }>(`/api/v1/updates/items/${encodeURIComponent(itemId)}/install`, {
    method: "POST",
    body: JSON.stringify(backup === undefined ? {} : { backup }),
  });
}

export async function skipManagedUpdateItem(itemId: string): Promise<{ ok: boolean }> {
  return apiJson<{ ok: boolean }>(`/api/v1/updates/items/${encodeURIComponent(itemId)}/skip`, { method: "POST" });
}

export async function clearSkipUpdateItem(itemId: string): Promise<{ ok: boolean }> {
  return apiJson<{ ok: boolean }>(`/api/v1/updates/items/${encodeURIComponent(itemId)}/clear-skip`, { method: "POST" });
}

export async function refreshManagedUpdateItem(itemId: string): Promise<{ ok: boolean }> {
  return apiJson<{ ok: boolean }>(`/api/v1/updates/items/${encodeURIComponent(itemId)}/refresh`, { method: "POST" });
}

export async function fetchUpdateItemReleaseNotes(itemId: string): Promise<{ release_notes: string }> {
  return apiJson<{ release_notes: string }>(`/api/v1/updates/items/${encodeURIComponent(itemId)}/release-notes`);
}

export interface UpdateSettings {
  channel: "stable" | "beta" | "dev";
  check_interval_hours: 0 | 4 | 6 | 12 | 24;
  auto_update_policy: "check_notify" | "background_download" | "auto_install";
  silent_install: boolean;
  notify_mode: "os_and_badge" | "in_app_only" | "silent";
  defer_during_playback: boolean;
  custom_repo: string;
  skipped_version: string;
  snoozed_until: number;
}

export interface AggregatedChangelogResponse {
  ok?: boolean;
  repo?: string;
  channel?: string;
  entries: Array<{ tag: string; version: string; published_at: string; url: string; sections: Record<string, string[]>; markdown: string }>;
  categories: Record<string, string[]>;
  markdown: string;
}

export async function fetchUpdateSettings(): Promise<{ settings: UpdateSettings }> {
  return apiJson<{ settings: UpdateSettings }>("/api/v1/updates/settings");
}

export async function saveUpdateSettings(patch: Partial<UpdateSettings>): Promise<{ ok: boolean; settings: UpdateSettings }> {
  return apiJson<{ ok: boolean; settings: UpdateSettings }>("/api/v1/updates/settings", {
    method: "PUT",
    body: JSON.stringify(patch),
  });
}

export async function fetchAggregatedChangelog(
  fromVersion: string,
  toVersion = "",
  channel = "stable",
): Promise<AggregatedChangelogResponse> {
  const qs = new URLSearchParams({ from_version: fromVersion, channel });
  if (toVersion) qs.set("to_version", toVersion);
  return apiJson<AggregatedChangelogResponse>(`/api/v1/updates/changelog?${qs.toString()}`);
}

export async function resolveFleetUpdate(
  packageName = "de.fabiseitz.launcher",
  sourceHint = "fdroid",
  slug = "",
  arch = "arm64-v8a",
): Promise<UpdateStatus> {
  return apiJson<UpdateStatus>("/api/v1/updates/resolve", {
    method: "POST",
    body: JSON.stringify({ package_name: packageName, source_hint: sourceHint, slug, arch }),
  });
}

export async function fetchPlaybackStateV1(): Promise<PlaybackState> {
  try {
    return await apiJson<PlaybackState>("/api/v1/playback/state");
  } catch {
    return apiJson<PlaybackState>("/api/playback/state");
  }
}

export async function sendPlaybackCommand(payload: {
  action: "play" | "pause" | "previous" | "next" | "seek" | "volume";
  position_ms?: number;
  volume?: number;
}): Promise<{ ok?: boolean; state?: PlaybackState }> {
  return apiJson<{ ok?: boolean; state?: PlaybackState }>("/api/v1/playback/command", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function fetchCastDevices(refresh = false): Promise<CastDevice[]> {
  const res = await apiJson<{ devices?: CastDevice[] }>(`/api/v1/cast/devices${refresh ? "?refresh=true" : ""}`);
  return res.devices ?? [];
}

export async function castToTarget(device: CastDevice, title = APP_IDENTITY.displayName): Promise<{ ok?: boolean }> {
  if (device.kind === "home_assistant") {
    return apiJson<{ ok?: boolean }>("/api/v1/cast/ha-play", {
      method: "POST",
      body: JSON.stringify({ entity_id: device.id, title }),
    });
  }
  return apiJson<{ ok?: boolean }>("/api/v1/cast/play", {
    method: "POST",
    body: JSON.stringify({ device_id: device.id, title }),
  });
}

export async function fetchTogetherRooms(): Promise<TogetherRoom[]> {
  const res = await apiJson<{ rooms?: TogetherRoom[] }>("/api/v1/together/rooms");
  return res.rooms ?? [];
}

export async function createTogetherRoom(name: string): Promise<TogetherRoom | null> {
  const res = await apiJson<{ room?: TogetherRoom }>("/api/v1/together/rooms", {
    method: "POST",
    body: JSON.stringify({ name, queue_mode: "open_guest" }),
  });
  return res.room ?? null;
}

export async function joinTogetherRoom(roomId: string): Promise<TogetherRoom | null> {
  const res = await apiJson<{ room?: TogetherRoom }>(
    `/api/v1/together/rooms/${encodeURIComponent(roomId.trim().toUpperCase())}/join`,
    { method: "POST" },
  );
  return res.room ?? null;
}

export async function reactTogetherRoom(roomId: string, emoji: string): Promise<{ ok?: boolean }> {
  return apiJson<{ ok?: boolean }>(
    `/api/v1/together/rooms/${encodeURIComponent(roomId.trim().toUpperCase())}/react`,
    { method: "POST", body: JSON.stringify({ emoji }) },
  );
}

export async function saveRuntimeFeatureFlag(featureId: string, enabled: boolean): Promise<boolean> {
  try {
    await apiJson("/api/v1/settings/features", {
      method: "POST",
      body: JSON.stringify({ feature: featureId, enabled }),
    });
    return true;
  } catch {
    return false;
  }
}
