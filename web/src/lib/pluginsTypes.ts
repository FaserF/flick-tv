export type PluginCategory = "builtin" | "github" | "ai" | "audio";
export type PluginKind =
  | "virtual_app"
  | "interface"
  | "system_feature"
  | "media_provider"
  | "audio_provider"
  | "autonomous_assistant"
  | "notification_source"
  | "official"
  | "community";

export const PLUGIN_KIND_LABELS: Record<PluginKind, string> = {
  virtual_app: "Virtual App",
  interface: "Interface",
  system_feature: "System Feature",
  media_provider: "Media Provider",
  audio_provider: "Audio Provider",
  autonomous_assistant: "Autonomous Assistant",
  notification_source: "Notification Source",
  official: "Official",
  community: "Community",
};

export function formatPluginKindLabel(kind?: string): string | undefined {
  if (!kind) return undefined;
  const key = kind.trim().toLowerCase() as PluginKind;
  return PLUGIN_KIND_LABELS[key] ?? kind;
}

export type PluginPlatformId = "android_tv" | "android_phone" | "windows" | "web";
export type PluginAvailability = "default_on" | "opt_in";
export type PluginPlatformCapability = "native" | "remote_relay" | "unsupported";
export type PluginStoreFilter =
  | "all"
  | "virtual_apps"
  | "interfaces"
  | "system"
  | "media_audio"
  | "community_ai";

export const ALL_PLATFORMS: PluginPlatformId[] = ["android_tv", "android_phone", "windows", "web"];

export interface PluginSchemaField {
  key: string;
  label: string;
  type: string;
  default?: unknown;
  placeholder?: string;
}

export interface PluginChangelogEntry {
  date: string;
  sha: string;
  short_sha: string;
  subject: string;
  type: string;
  commit_url?: string;
}

export interface PluginCatalogMeta {
  updated_at?: string;
  created_at?: string;
  commit_count?: number;
  changelog?: PluginChangelogEntry[];
  docs_markdown?: string;
  store_url?: string;
  docs_url?: string;
  source_url?: string;
  issues_url?: string;
  my_url?: string;
  app_link?: string;
}

export const PUBLIC_STORE_BASE = "https://faserf.github.io/smarthome-launcher";
export const PUBLIC_REPO_BASE = "https://github.com/FaserF/smarthome-launcher";

export function buildPluginStoreUrl(slug: string): string {
  return `${PUBLIC_STORE_BASE}/store/${encodeURIComponent(slug)}/`;
}
export function buildPluginDocsUrl(slug: string): string {
  return `${PUBLIC_STORE_BASE}/docs/plugins/${encodeURIComponent(slug)}/`;
}
export function buildPluginSourceUrl(slug: string): string {
  return `${PUBLIC_REPO_BASE}/tree/main/plugins/${encodeURIComponent(slug)}`;
}
export function buildPluginMyLink(slug: string): string {
  return `${PUBLIC_STORE_BASE}/my/?redirect=plugin&slug=${encodeURIComponent(slug)}`;
}
export function buildPluginAppLink(slug: string): string {
  return `faserf-app://store/plugin/${encodeURIComponent(slug)}`;
}
export function buildPwaConnectUrl(origin?: string): string {
  const base = origin ?? (typeof window !== "undefined" ? window.location.origin : "");
  return `${PUBLIC_STORE_BASE}/my/?set_instance=${encodeURIComponent(base)}`;
}
