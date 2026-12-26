// SPDX-License-Identifier: GPL-3.0-only
/**
 * Thin consumer bridge mirroring `@faserf/pwa-core` sub-app resolution contract
 * (kept local until `@faserf/pwa-core@11.4.0` is published from FaserF/repo-template).
 */
import catalogJson from "../../../server/subapps_catalog.json";
import { apiFetch } from "./api";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";

export interface SubAppSpec {
  id: string;
  virtualPackage: string;
  title: string;
  shortTitle: string;
  subtitle: string;
  category: string;
  iconKey: string;
  accentColorHex: string;
  backgroundColorHex: string;
  pwaSubdomainSlug: string;
  webRoute: AppRouteId;
  webTab: string | null;
  hasSystemAlias: boolean;
  notificationChannel: {
    channelId: string;
    groupId: string;
    importance: string;
    supportsLiveUpdates: boolean;
    supportsBubbles: boolean;
    supportsBadge: boolean;
  };
}

export interface InjectedSubAppGlobal {
  id: string;
  launcherOrigin?: string | null;
  baseDomain?: string | null;
  domains?: Record<string, string>;
}

export interface SubAppPublicConfig {
  baseDomain: string | null;
  launcherOrigin: string | null;
  ssoEnabled: boolean;
  domains: Record<string, string>;
  links: Record<string, string>;
  activeSubAppId?: string | null;
}

export interface ResolvedSubAppContext {
  isSubApp: boolean;
  subApp: SubAppSpec | null;
  launcherOrigin: string | null;
  mode: "standalone-subapp" | "launcher-hub";
  isHaIngress: boolean;
}

const rawCatalog = catalogJson as { apps: SubAppSpec[]; pluginSubApps: SubAppSpec[] };
export const ALL_SUBAPPS: readonly SubAppSpec[] = [...rawCatalog.apps, ...rawCatalog.pluginSubApps];

const HA_INGRESS_RE = /^\/api\/hassio_ingress\/[^/]+/i;
const MEDIA_TABS = new Set<string>([
  "discover",
  "cinema",
  "video",
  "streaming",
  "live_offline",
  "search",
  "library",
  "radio",
  "vault",
]);

function normalizeHost(raw?: string | null): string {
  return (raw ?? "").trim().toLowerCase().replace(/:\d+$/, "");
}

export function findSubAppById(id?: string | null): SubAppSpec | null {
  if (!id) return null;
  const key = id.trim().toLowerCase();
  return ALL_SUBAPPS.find((a) => a.id === key) ?? null;
}

export function findSubAppBySlug(slug?: string | null): SubAppSpec | null {
  if (!slug) return null;
  const key = slug.trim().toLowerCase();
  return ALL_SUBAPPS.find((a) => a.pwaSubdomainSlug.toLowerCase() === key) ?? null;
}

export function mapSubAppMediaTab(spec: SubAppSpec): MediaSuiteTab | null {
  if (spec.webRoute !== "media") return null;
  return spec.webTab && MEDIA_TABS.has(spec.webTab) ? (spec.webTab as MediaSuiteTab) : "discover";
}

export function resolveSubAppContext(options?: {
  hostname?: string;
  pathname?: string;
  search?: string;
  injected?: InjectedSubAppGlobal | null;
  baseDomain?: string | null;
  domains?: Record<string, string>;
}): ResolvedSubAppContext {
  const loc = typeof window !== "undefined" ? window.location : undefined;
  const hostname = normalizeHost(options?.hostname ?? loc?.hostname);
  const pathname = options?.pathname ?? loc?.pathname ?? "/";
  const search = options?.search ?? loc?.search ?? "";
  const isHaIngress = HA_INGRESS_RE.test(pathname);
  const injected =
    options?.injected !== undefined
      ? options.injected
      : typeof window !== "undefined"
        ? ((window as unknown as { __FASERF_SUBAPP__?: InjectedSubAppGlobal }).__FASERF_SUBAPP__ ?? null)
        : null;
  const baseDomain = normalizeHost(options?.baseDomain ?? injected?.baseDomain ?? "");
  const domains = options?.domains ?? injected?.domains ?? {};
  const launcherOrigin = injected?.launcherOrigin ?? (baseDomain ? `https://${baseDomain}` : null);

  if (isHaIngress) {
    return { isSubApp: false, subApp: null, launcherOrigin, mode: "launcher-hub", isHaIngress: true };
  }

  if (injected?.id) {
    const found = findSubAppById(injected.id);
    if (found) {
      return { isSubApp: true, subApp: found, launcherOrigin, mode: "standalone-subapp", isHaIngress: false };
    }
  }

  if (search) {
    const param = new URLSearchParams(search).get("subapp")?.trim().toLowerCase();
    if (param) {
      const found = findSubAppById(param) ?? findSubAppBySlug(param);
      if (found) {
        return { isSubApp: true, subApp: found, launcherOrigin, mode: "standalone-subapp", isHaIngress: false };
      }
    }
  }

  if (hostname) {
    for (const [id, rawDomain] of Object.entries(domains)) {
      if (normalizeHost(rawDomain) === hostname) {
        const found = findSubAppById(id) ?? findSubAppBySlug(id);
        if (found) {
          return { isSubApp: true, subApp: found, launcherOrigin, mode: "standalone-subapp", isHaIngress: false };
        }
      }
    }
    if (baseDomain && hostname.endsWith(`.${baseDomain}`)) {
      const slug = hostname.slice(0, -(baseDomain.length + 1));
      if (slug && !slug.includes(".")) {
        const found = findSubAppBySlug(slug);
        if (found) {
          return { isSubApp: true, subApp: found, launcherOrigin, mode: "standalone-subapp", isHaIngress: false };
        }
      }
    }
    if (hostname.endsWith(".localhost")) {
      const slug = hostname.slice(0, -".localhost".length);
      if (slug && !slug.includes(".")) {
        const found = findSubAppBySlug(slug);
        if (found) {
          return { isSubApp: true, subApp: found, launcherOrigin, mode: "standalone-subapp", isHaIngress: false };
        }
      }
    }
  }

  return { isSubApp: false, subApp: null, launcherOrigin, mode: "launcher-hub", isHaIngress: false };
}

export async function fetchSubAppConfig(): Promise<SubAppPublicConfig | null> {
  try {
    const resp = await apiFetch("./api/v1/subapps/config");
    if (!resp.ok) return null;
    return (await resp.json()) as SubAppPublicConfig;
  } catch {
    return null;
  }
}

export function syncSubAppBadge(count: number): void {
  if (typeof navigator === "undefined") return;
  const nav = navigator as Navigator & {
    setAppBadge?: (c?: number) => Promise<void>;
    clearAppBadge?: () => Promise<void>;
  };
  if (count > 0 && typeof nav.setAppBadge === "function") {
    void nav.setAppBadge(count).catch(() => undefined);
  } else if (count <= 0 && typeof nav.clearAppBadge === "function") {
    void nav.clearAppBadge().catch(() => undefined);
  }
}
