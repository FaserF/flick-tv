// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import type {
  CreateSessionRequest,
  GuestCatalogSearchItem,
  GuestPlaybackAction,
  JoinSessionResponse,
  SessionJoinPreview,
  SharedSessionConfig,
  SharedSessionPermissions,
  SharedSessionState,
} from "./sharedSessionTypes";

const SESSIONS_BASE = "/api/v1/sessions/live";

export function extractSharedSessionToken(pathname: string): string | null {
  const match = pathname.match(/(?:^|\/)(?:s|session)\/([A-Za-z0-9_-]+)\/?$/);
  return match ? match[1] : null;
}

function guestApiUrl(path: string): string {
  const clean = path.startsWith("/") ? path : `/${path}`;
  if (typeof window === "undefined") return clean;
  const pathname = window.location.pathname || "/";
  const match = pathname.match(/^(.*?)\/(?:s|session)\/[A-Za-z0-9_-]+\/?$/);
  const prefix = match ? match[1] : "";
  return `${prefix}${clean}`;
}

export function buildShareUrl(shareToken: string): string {
  if (typeof window === "undefined") return `/s/${encodeURIComponent(shareToken)}`;
  const origin = window.location.origin;
  const pathname = window.location.pathname || "/";
  const ingressMatch = pathname.match(/^(\/api\/hassio_ingress\/[^/]+)/);
  const prefix = ingressMatch ? ingressMatch[1] : "";
  return `${origin}${prefix}/s/${encodeURIComponent(shareToken)}`;
}

async function guestFetchJson<T>(
  path: string,
  init?: RequestInit & { guestToken?: string },
): Promise<T> {
  const headers = new Headers(init?.headers);
  if (init?.guestToken) headers.set("X-Session-Guest-Token", init.guestToken);
  if (init?.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  const { guestToken: _ignored, ...rest } = init ?? {};
  const resp = await fetch(guestApiUrl(path), { ...rest, headers });
  if (!resp.ok) {
    let detail = `HTTP ${resp.status}`;
    try {
      const body = (await resp.json()) as { detail?: string; message?: string; error?: string };
      detail = body.detail || body.message || body.error || detail;
    } catch {
      // keep HTTP status text
    }
    const err = new Error(detail) as Error & { status?: number };
    err.status = resp.status;
    throw err;
  }
  return (await resp.json()) as T;
}

// ---------- Host API (uses authenticated Hub apiJson) ----------

export function createSharedSession(payload: CreateSessionRequest): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(SESSIONS_BASE, {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function listSharedSessions(): Promise<SharedSessionState[]> {
  const res = await apiJson<{ sessions?: SharedSessionState[] } | SharedSessionState[]>(
    SESSIONS_BASE,
  );
  return Array.isArray(res) ? res : (res.sessions ?? []);
}

export function updateSharedSessionConfig(
  sessionId: string,
  patch: Partial<SharedSessionConfig> & { password?: string },
): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(`${SESSIONS_BASE}/${encodeURIComponent(sessionId)}`, {
    method: "PATCH",
    body: JSON.stringify(patch),
  });
}

export function rotateSharedSessionLink(sessionId: string): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(sessionId)}/rotate`,
    { method: "POST" },
  );
}

export function approveSessionGuest(
  sessionId: string,
  participantId: string,
  approve = true,
): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/approve`,
    {
      method: "POST",
      body: JSON.stringify({ approve }),
    },
  );
}

export function kickSessionGuest(
  sessionId: string,
  participantId: string,
): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/kick`,
    { method: "POST" },
  );
}

export function updateSessionGuestPermissions(
  sessionId: string,
  participantId: string,
  permissions: Partial<SharedSessionPermissions>,
): Promise<SharedSessionState> {
  return apiJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/permissions`,
    {
      method: "PATCH",
      body: JSON.stringify({ permissions }),
    },
  );
}

export function endSharedSession(sessionId: string): Promise<{ ok: boolean }> {
  return apiJson<{ ok: boolean }>(`${SESSIONS_BASE}/${encodeURIComponent(sessionId)}`, {
    method: "DELETE",
  });
}

// ---------- Guest API (raw fetch + X-Session-Guest-Token, no Hub login) ----------

export function fetchSessionJoinPreview(shareToken: string): Promise<SessionJoinPreview> {
  return guestFetchJson<SessionJoinPreview>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/preview`,
  );
}

export function joinSharedSession(
  shareToken: string,
  payload: { displayName: string; password?: string },
): Promise<JoinSessionResponse> {
  return guestFetchJson<JoinSessionResponse>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/join`,
    {
      method: "POST",
      body: JSON.stringify(payload),
    },
  );
}

export function fetchLiveGuestSession(
  shareToken: string,
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}`,
    { guestToken },
  );
}

export async function searchGuestSessionCatalog(
  shareToken: string,
  query: string,
  guestToken: string,
): Promise<GuestCatalogSearchItem[]> {
  const res = await guestFetchJson<{ items?: GuestCatalogSearchItem[]; results?: GuestCatalogSearchItem[] } | GuestCatalogSearchItem[]>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/search?q=${encodeURIComponent(query)}`,
    { guestToken },
  );
  if (Array.isArray(res)) return res;
  return res.items ?? res.results ?? [];
}

export function guestAddToQueue(
  shareToken: string,
  item: {
    id?: string;
    title: string;
    artist?: string;
    artworkUrl?: string;
    durationMs?: number;
    streamUrl?: string;
    videoId?: string;
    provider?: string;
  },
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify(item),
    },
  );
}

export function guestRemoveFromQueue(
  shareToken: string,
  itemId: string,
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue/${encodeURIComponent(itemId)}`,
    {
      method: "DELETE",
      guestToken,
    },
  );
}

export function guestReorderQueue(
  shareToken: string,
  itemId: string,
  direction: "up" | "down",
  guestToken: string,
  toIndex?: number,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue/reorder`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({ itemId, direction, ...(toIndex !== undefined ? { toIndex } : {}) }),
    },
  );
}

export function guestPlaybackAction(
  shareToken: string,
  action: GuestPlaybackAction,
  guestToken: string,
  options?: { positionMs?: number; volume?: number; muted?: boolean },
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/playback`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({ action, ...options }),
    },
  );
}

export function guestVoteToSkip(
  shareToken: string,
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/vote-skip`,
    {
      method: "POST",
      guestToken,
    },
  );
}

export function guestReact(
  shareToken: string,
  emoji: string,
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${SESSIONS_BASE}/${encodeURIComponent(shareToken)}/react`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({ emoji }),
    },
  );
}
