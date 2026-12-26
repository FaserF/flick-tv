import { apiFetch, isPreviewMode } from "./api";

let cachedAuth: boolean | null = null;
let inflight: Promise<boolean> | null = null;

/**
 * Checks whether the current browser session is authenticated via `GET /api/v1/auth/me`
 * (which always returns HTTP 200 `{ authenticated: boolean }`) so background pollers and
 * WebSockets never trigger unauthenticated 401/403 console errors on anonymous loads.
 */
export async function hasSessionAuth(): Promise<boolean> {
  if (cachedAuth !== null) return cachedAuth;
  if (await isPreviewMode()) {
    cachedAuth = false;
    return false;
  }
  if (inflight) return inflight;
  inflight = apiFetch("/api/v1/auth/me")
    .then(async (resp) => {
      if (!resp.ok) return false;
      const data = (await resp.json()) as { authenticated?: boolean };
      return data.authenticated === true;
    })
    .catch(() => false)
    .then((ok) => {
      cachedAuth = ok;
      inflight = null;
      return ok;
    });
  return inflight;
}

export function resetSessionAuthCache(authenticated: boolean | null = null): void {
  cachedAuth = authenticated;
  inflight = null;
}
