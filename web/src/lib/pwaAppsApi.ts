export interface PwaAppEntry {
  id: string;
  name: string;
  url: string;
  template_id?: string;
  icon?: string;
  deleted?: boolean;
  updated_at_ms: number;
}

export interface PwaStarterTemplate {
  id: string;
  name: string;
  description: string;
  placeholderUrl: string;
  icon: string;
}

export const PWA_STARTER_TEMPLATES: PwaStarterTemplate[] = [
  {
    id: "home-assistant",
    name: "Home Assistant",
    description: "Smart home dashboard",
    placeholderUrl: "https://ha.your-domain.example",
    icon: "🏠",
  },
  {
    id: "nextcloud",
    name: "Nextcloud",
    description: "Files, calendar & contacts",
    placeholderUrl: "https://cloud.your-domain.example",
    icon: "☁️",
  },
  {
    id: "jellyfin-web",
    name: "Jellyfin Web",
    description: "Media library web client",
    placeholderUrl: "https://jellyfin.your-domain.example",
    icon: "🎬",
  },
  {
    id: "vaultwarden",
    name: "Vaultwarden",
    description: "Self-hosted password vault",
    placeholderUrl: "https://vault.your-domain.example",
    icon: "🔐",
  },
];

const PWA_APPS_KEY = "smarthome_pwa_apps";

export function isValidPwaUrl(raw: string): boolean {
  const trimmed = raw.trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === "http:" || parsed.protocol === "https:";
  } catch {
    return false;
  }
}

export function normalizePwaApp(raw: Record<string, unknown>): PwaAppEntry | null {
  const id = String(raw.id ?? "").trim();
  const url = String(raw.url ?? "").trim();
  if (!id || (!url && !raw.deleted)) return null;
  return {
    id,
    name: String(raw.name ?? id).trim() || id,
    url,
    template_id: typeof raw.template_id === "string" ? raw.template_id : undefined,
    icon: typeof raw.icon === "string" ? raw.icon : undefined,
    deleted: raw.deleted === true ? true : undefined,
    updated_at_ms: Number(raw.updated_at_ms ?? 0) || 0,
  };
}

export function mergePwaApps(localApps: PwaAppEntry[], remoteApps: PwaAppEntry[]): PwaAppEntry[] {
  const byId = new Map<string, PwaAppEntry>();
  for (const list of [localApps, remoteApps]) {
    for (const app of list) {
      if (!app?.id) continue;
      const existing = byId.get(app.id);
      if (!existing || (app.updated_at_ms ?? 0) >= (existing.updated_at_ms ?? 0)) {
        byId.set(app.id, app);
      }
    }
  }
  return Array.from(byId.values()).sort((a, b) => a.id.localeCompare(b.id));
}

export function loadPwaApps(): PwaAppEntry[] {
  try {
    const raw = localStorage.getItem(PWA_APPS_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    if (!Array.isArray(parsed)) return [];
    return parsed
      .map((item) => (item && typeof item === "object" ? normalizePwaApp(item as Record<string, unknown>) : null))
      .filter((x): x is PwaAppEntry => x !== null);
  } catch {
    return [];
  }
}

export function savePwaApps(apps: PwaAppEntry[]): void {
  try {
    localStorage.setItem(PWA_APPS_KEY, JSON.stringify(apps));
  } catch {
    // Storage unavailable
  }
}

export function visiblePwaApps(apps: PwaAppEntry[]): PwaAppEntry[] {
  return apps.filter((a) => !a.deleted);
}

export function upsertPwaApp(
  name: string,
  url: string,
  opts?: { id?: string; templateId?: string; icon?: string },
): PwaAppEntry[] {
  const cleanUrl = url.trim();
  if (!isValidPwaUrl(cleanUrl)) {
    throw new Error("PWA URL must start with http:// or https://");
  }
  const slugBase = (opts?.id || name || new URL(cleanUrl).hostname)
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-|-$/g, "");
  const id = slugBase || `pwa-${Date.now()}`;
  const entry: PwaAppEntry = {
    id,
    name: name.trim() || new URL(cleanUrl).hostname,
    url: cleanUrl,
    template_id: opts?.templateId,
    icon: opts?.icon,
    updated_at_ms: Date.now(),
  };
  const next = mergePwaApps(loadPwaApps(), [entry]);
  savePwaApps(next);
  return next;
}

export function removePwaApp(id: string): PwaAppEntry[] {
  const current = loadPwaApps();
  const existing = current.find((a) => a.id === id);
  const tombstone: PwaAppEntry = {
    id,
    name: existing?.name ?? id,
    url: existing?.url ?? "",
    template_id: existing?.template_id,
    icon: existing?.icon,
    deleted: true,
    updated_at_ms: Date.now(),
  };
  const next = mergePwaApps(current, [tombstone]);
  savePwaApps(next);
  return next;
}
