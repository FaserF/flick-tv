export type PresetId = "minimal_standalone" | "default" | "faserf_default";

export interface HubHealth {
  status: string;
  service: string;
  features: Record<string, boolean>;
  upstreams: Record<string, { ok: boolean; status?: number; error?: string }>;
}

export interface SetupConfig {
  ok?: boolean;
  setup_completed: boolean;
  instance_name: string;
  preset?: PresetId;
  default_locale: string;
  multi_user_enabled?: boolean;
  allow_local_auth?: boolean;
  public_url?: string;
  telegram_auth?: boolean;
  local_auth?: boolean;
  integrations?: Record<string, string>;
  smarthome?: { entities?: Record<string, string> };
}

export interface ClientBootstrapPayload {
  ok: boolean;
  schema_version: number;
  preset: PresetId;
  instance_name: string;
  default_locale: string;
  capabilities: Record<string, boolean>;
  client_defaults: {
    common?: Record<string, unknown>;
    web?: { hide_unavailable_features?: boolean };
    [key: string]: unknown;
  };
  smarthome_entities: Record<string, string>;
  automation_templates: Array<Record<string, unknown>>;
  updated_at: number;
}

const HIDE_UNAVAILABLE_KEY = "shl.hideUnavailableFeatures";

export function readHideUnavailable(): boolean {
  try {
    return typeof localStorage !== "undefined" && localStorage.getItem(HIDE_UNAVAILABLE_KEY) === "true";
  } catch {
    return false;
  }
}

export function writeHideUnavailable(value: boolean): void {
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(HIDE_UNAVAILABLE_KEY, value ? "true" : "false");
    }
  } catch {
    // Ignore storage errors in restricted contexts
  }
}

function getTelegramInitData(): string {
  const tg = (window as unknown as { Telegram?: { WebApp?: { initData?: string } } }).Telegram;
  return tg?.WebApp?.initData ?? "";
}

export function apiUrl(path: string): string {
  const clean = path.startsWith("/") ? path.slice(1) : path;
  return `./${clean}`;
}

export function buildApiHeaders(init?: RequestInit): Headers {
  const headers = new Headers(init?.headers);
  const initData = getTelegramInitData();
  if (initData) headers.set("X-Telegram-Init-Data", initData);
  const isFormData = typeof FormData !== "undefined" && init?.body instanceof FormData;
  if (init?.body && !isFormData && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  return headers;
}

export async function apiFetch(pathOrUrl: string, init?: RequestInit): Promise<Response> {
  const headers = buildApiHeaders(init);
  const isAbs = /^(?:https?:\/\/|\.\/)/i.test(pathOrUrl);
  const url = isAbs ? pathOrUrl : apiUrl(pathOrUrl);
  return fetch(url, { credentials: "same-origin", ...init, headers });
}

export async function apiJson<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? "GET").toUpperCase();
  const url = apiUrl(path);
  try {
    const resp = await apiFetch(url, init);
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    return (await resp.json()) as T;
  } catch (err) {
    const isMutation = ["POST", "PUT", "PATCH", "DELETE"].includes(method);
    const isOfflineErr = err instanceof TypeError || (typeof navigator !== "undefined" && !navigator.onLine);
    if (isMutation && isOfflineErr && !path.includes("/auth/") && !path.includes("/health") && !path.includes("/logs")) {
      try {
        const { getSharedOfflineQueue } = await import("./usePwaRuntime");
        const parsed = typeof init?.body === "string" ? JSON.parse(init.body) : init?.body;
        getSharedOfflineQueue().enqueue({ url, method, data: parsed });
      } catch {
        // Ignore queue serialization errors so original error still propagates.
      }
    }
    throw err;
  }
}

let previewModePromise: Promise<boolean> | null = null;

/**
 * Returns true when running inside a static preview / `--ha-mock` bundle where
 * live hub WebSocket & handoff endpoints are intentionally absent.
 */
export function isPreviewMode(): Promise<boolean> {
  if (typeof window === "undefined") return Promise.resolve(true);
  if (!previewModePromise) {
    previewModePromise = fetch(apiUrl("/api/health"), { credentials: "same-origin" })
      .then(async (resp) => {
        if (!resp.ok) return false;
        const data = (await resp.json()) as { service?: string };
        return data?.service === "smarthome-launcher-web-preview";
      })
      .catch(() => false);
  }
  return previewModePromise;
}

export const fetchHealth = () => apiJson<HubHealth>("/api/health");
export const fetchSetupStatus = () => apiJson<SetupConfig>("/api/v1/setup");
export const saveSetupConfig = (payload: Partial<SetupConfig> & { setup_completed?: boolean }) =>
  apiJson<{ ok: boolean; config?: SetupConfig }>("/api/v1/setup", {
    method: "POST",
    body: JSON.stringify(payload),
  });
export const fetchClientBootstrap = () => apiJson<ClientBootstrapPayload>("/api/v1/client-bootstrap");
export const fetchAgents = () => apiJson<unknown>("/api/agents");
export const fetchUpdates = () => apiJson<unknown>("/api/updates/status");
export const fetchBackups = () => apiJson<unknown>("/api/backups/list");
export const fetchMediaState = () => apiJson<unknown>("/api/playback/state");
export const fetchTopology = () => apiJson<unknown>("/api/topology");
export const sendHermesChat = (message: string) =>
  apiJson<{ reply?: string; response?: string }>("/api/chat", {
    method: "POST",
    body: JSON.stringify({ message }),
  });
