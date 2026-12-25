export interface HubHealth {
  status: string;
  service: string;
  features: Record<string, boolean>;
  upstreams: Record<string, { ok: boolean; status?: number; error?: string }>;
}

function getTelegramInitData(): string {
  const tg = (window as unknown as { Telegram?: { WebApp?: { initData?: string } } }).Telegram;
  return tg?.WebApp?.initData ?? "";
}

export function apiUrl(path: string): string {
  const clean = path.startsWith("/") ? path.slice(1) : path;
  return `./${clean}`;
}

export async function apiJson<T>(path: string, init?: RequestInit): Promise<T> {
  const headers = new Headers(init?.headers);
  const initData = getTelegramInitData();
  if (initData) headers.set("X-Telegram-Init-Data", initData);
  if (init?.body && !headers.has("Content-Type")) headers.set("Content-Type", "application/json");
  const resp = await fetch(apiUrl(path), { ...init, headers, credentials: "same-origin" });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  return (await resp.json()) as T;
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
