// SPDX-License-Identifier: GPL-3.0-only
/**
 * TypeScript mirror of `contracts/remote-settings-v1.schema.json`.
 */

export type RemoteDevicePlatform =
  | "android_phone"
  | "android_tv"
  | "windows_desktop"
  | "web_pwa";

export type RemoteSettingsPillar =
  | "os_settings"
  | "launcher_settings"
  | "in_app_settings"
  | "updates"
  | "about";

export type RemoteSettingsEntryKind =
  | "toggle"
  | "single_choice"
  | "slider"
  | "action"
  | "os_action"
  | "status_pill"
  | "text_input"
  | "sub_page";

export interface RemoteDeviceDescriptor {
  deviceId: string;
  name: string;
  platform: RemoteDevicePlatform;
  online: boolean;
  isLocal?: boolean;
  lastSeenIso?: string;
  companionUrl?: string;
  transport?: string;
  launcherVersion?: string;
  capabilities?: string[];
}

export interface RemoteSettingsChoiceOption {
  id: string;
  label: string;
  subtitle?: string;
}

export interface RemoteSettingsEntry {
  id: string;
  kind: RemoteSettingsEntryKind;
  title: string;
  summary?: string;
  iconKey?: string;
  iconTint?: string;
  available?: boolean;
  unavailableReason?: string;
  destructive?: boolean;
  requiresConfirmation?: boolean;
  opensOnTargetDevice?: boolean;
  checked?: boolean;
  selectedId?: string;
  options?: RemoteSettingsChoiceOption[];
  value?: number;
  min?: number;
  max?: number;
  steps?: number;
  unit?: string;
  statusLabel?: string;
  tone?: string;
  textValue?: string;
  groups?: RemoteSettingsGroup[];
}

export interface RemoteSettingsGroup {
  id: string;
  title?: string;
  entries: RemoteSettingsEntry[];
}

export interface RemoteSettingsSection {
  id: string;
  title: string;
  subtitle?: string;
  pillar: RemoteSettingsPillar;
  iconKey?: string;
  iconTint?: string;
  order?: number;
  available?: boolean;
  unavailableReason?: string;
  groups: RemoteSettingsGroup[];
}

export interface RemoteSettingsSchema {
  schemaVersion: 1;
  deviceId: string;
  deviceName: string;
  platform: RemoteDevicePlatform;
  revision: number;
  updatedAtEpochMs: number;
  transport?: string;
  sections: RemoteSettingsSection[];
}

export interface RemoteSettingsMutationRequest {
  requestId: string;
  targetDeviceId: string;
  entryId: string;
  kind: RemoteSettingsEntryKind;
  boolValue?: boolean;
  stringValue?: string;
  floatValue?: number;
  confirmed?: boolean;
  callerDeviceId?: string;
}

export interface RemoteSettingsMutationResponse {
  ok: boolean;
  requestId: string;
  targetDeviceId: string;
  entryId: string;
  revision: number;
  updatedEntry?: RemoteSettingsEntry;
  updatedSchema?: RemoteSettingsSchema;
  requiresConfirmation?: boolean;
  confirmationPrompt?: string;
  error?: string;
}

export interface RemoteSettingsPushEvent {
  event: "settings_schema_updated";
  deviceId: string;
  revision: number;
  updatedAtEpochMs: number;
  schema?: RemoteSettingsSchema;
  changedEntries?: RemoteSettingsEntry[];
}
