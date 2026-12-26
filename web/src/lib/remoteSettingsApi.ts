// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import type {
  RemoteDeviceDescriptor,
  RemoteSettingsEntry,
  RemoteSettingsGroup,
  RemoteSettingsMutationRequest,
  RemoteSettingsMutationResponse,
  RemoteSettingsSchema,
} from "./remoteSettingsTypes";

/** Sorts local device first, then online devices alphabetically, then offline dimmed at bottom. */
export function sortDevicesForSwitcher(devices: RemoteDeviceDescriptor[]): RemoteDeviceDescriptor[] {
  return [...devices].sort((a, b) => {
    const localDiff = Number(Boolean(b.isLocal)) - Number(Boolean(a.isLocal));
    if (localDiff !== 0) return localDiff;
    const onlineDiff = Number(Boolean(b.online)) - Number(Boolean(a.online));
    if (onlineDiff !== 0) return onlineDiff;
    return a.name.toLowerCase().localeCompare(b.name.toLowerCase());
  });
}

export function applyOptimisticEntryMutation(
  schema: RemoteSettingsSchema,
  req: RemoteSettingsMutationRequest,
): RemoteSettingsSchema {
  const mapGroups = (groups: RemoteSettingsGroup[]): RemoteSettingsGroup[] =>
    groups.map((g) => ({
      ...g,
      entries: g.entries.map((entry): RemoteSettingsEntry => {
        let next = entry;
        if (entry.id === req.entryId) {
          if (req.kind === "toggle" && typeof req.boolValue === "boolean") {
            next = { ...entry, checked: req.boolValue };
          } else if (req.kind === "single_choice" && typeof req.stringValue === "string") {
            next = { ...entry, selectedId: req.stringValue };
          } else if (req.kind === "slider" && typeof req.floatValue === "number") {
            next = { ...entry, value: req.floatValue };
          } else if (req.kind === "text_input" && typeof req.stringValue === "string") {
            next = { ...entry, textValue: req.stringValue };
          }
        }
        return next.groups ? { ...next, groups: mapGroups(next.groups) } : next;
      }),
    }));
  return {
    ...schema,
    sections: schema.sections.map((sec) => ({ ...sec, groups: mapGroups(sec.groups) })),
  };
}

export async function fetchFleetDevices(): Promise<RemoteDeviceDescriptor[]> {
  try {
    const res = await apiJson<{ devices?: RemoteDeviceDescriptor[] }>("/api/v1/remote-settings/devices");
    return res.devices ?? [];
  } catch {
    return [];
  }
}

export async function fetchRemoteSettingsSchema(deviceId: string): Promise<RemoteSettingsSchema> {
  const res = await apiJson<{ ok?: boolean; schema?: RemoteSettingsSchema; error?: string }>(
    `/api/v1/remote-settings/${encodeURIComponent(deviceId)}/schema`,
  );
  if (!res.schema) {
    throw new Error(res.error ?? "Remote settings schema unavailable");
  }
  return res.schema;
}

export async function mutateRemoteSetting(
  req: RemoteSettingsMutationRequest,
): Promise<RemoteSettingsMutationResponse> {
  return apiJson<RemoteSettingsMutationResponse>(
    `/api/v1/remote-settings/${encodeURIComponent(req.targetDeviceId)}/mutate`,
    {
      method: "POST",
      body: JSON.stringify(req),
    },
  );
}

export function findRemoteEntry(
  schema: RemoteSettingsSchema,
  entryId: string,
): RemoteSettingsEntry | undefined {
  const walkGroups = (groups: RemoteSettingsGroup[]): RemoteSettingsEntry | undefined => {
    for (const g of groups) {
      for (const e of g.entries) {
        if (e.id === entryId) return e;
        if (e.groups) {
          const nested = walkGroups(e.groups);
          if (nested) return nested;
        }
      }
    }
    return undefined;
  };
  for (const sec of schema.sections) {
    const hit = walkGroups(sec.groups);
    if (hit) return hit;
  }
  return undefined;
}
