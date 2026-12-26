// SPDX-License-Identifier: GPL-3.0-only
export type AppRouteId =
  | "home"
  | "media"
  | "apps"
  | "antigravity"
  | "plugins"
  | "smarthome"
  | "routines"
  | "notifications"
  | "hermes"
  | "comms"
  | "switchcraft"
  | "nexscore"
  | "settings"
  | "about";
export type MediaSuiteTab =
  | "discover"
  | "cinema"
  | "video"
  | "streaming"
  | "live_offline"
  | "samples"
  | "podcasts"
  | "search"
  | "library"
  | "radio"
  | "vault";
export type ShellMode = "music" | "hub";

import {
  mapSubAppMediaTab,
  resolveSubAppContext,
  type ResolvedSubAppContext,
} from "./subAppBridge";

export interface InitialShellContext {
  initialRoute: AppRouteId;
  initialMediaTab: MediaSuiteTab;
  mode: ShellMode;
  subAppContext?: ResolvedSubAppContext;
  initialPluginSlug?: string | null;
  initialStoreTab?: string | null;
}

export interface LocationLike {
  hostname?: string;
  pathname?: string;
  search?: string;
  hash?: string;
}

const MEDIA_TABS: ReadonlySet<string> = new Set([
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

/**
 * Resolves the initial shell route and mode from Sub-App context (`window.__FASERF_SUBAPP__`,
 * `?subapp=`, configured wildcard/explicit domains) plus generic hostname/path/query heuristics.
 * Preserves Home Assistant Ingress prefixes (`/api/hassio_ingress/...`) without mutating them.
 */
export function resolveInitialShellContext(loc?: LocationLike): InitialShellContext {
  const source: LocationLike = loc ?? (typeof window !== "undefined" ? window.location : {});
  const hostname = (source.hostname ?? "").toLowerCase();
  const pathname = (source.pathname ?? "").toLowerCase();
  const hash = (source.hash ?? "").toLowerCase();
  const params = new URLSearchParams(source.search ?? "");

  const modeParam = params.get("mode")?.toLowerCase();
  const viewParam = params.get("view")?.toLowerCase();
  const tabParam = params.get("tab")?.toLowerCase() ?? "";
  const explicitMediaTab = MEDIA_TABS.has(tabParam) ? (tabParam as MediaSuiteTab) : null;

  const subAppContext = resolveSubAppContext({
    hostname: source.hostname,
    pathname: source.pathname,
    search: source.search,
  });

  if (subAppContext.isSubApp && subAppContext.subApp) {
    const spec = subAppContext.subApp;
    const isMedia = spec.webRoute === "media";
    return {
      initialRoute: spec.webRoute,
      initialMediaTab: explicitMediaTab ?? mapSubAppMediaTab(spec) ?? "discover",
      mode: isMedia ? "music" : "hub",
      subAppContext,
    };
  }

  const initialMediaTab: MediaSuiteTab = explicitMediaTab ?? "discover";

const DIRECT_ROUTES: ReadonlySet<AppRouteId> = new Set([
  "home", "media", "apps", "antigravity", "plugins", "smarthome",
  "routines", "notifications", "hermes", "comms", "switchcraft", "nexscore", "settings", "about",
]);

function parseProtocolOrHashDeepLink(rawHash: string, params: URLSearchParams): {
  route?: AppRouteId;
  pluginSlug?: string | null;
  storeTab?: string | null;
} | null {
  const h = rawHash.replace(/^#/, "");
  const pluginQuery = params.get("plugin") || params.get("slug");
  if (h.startsWith("link=")) {
    const decoded = decodeURIComponent(h.slice(5)).trim();
    const cleaned = decoded.replace(/^(?:web\+smarthome|faserf-app|smarthome-launcher):\/\//i, "");
    const [pathPart, qsPart = ""] = cleaned.split("?");
    const segs = pathPart.split("/").filter(Boolean).map((s) => s.toLowerCase());
    const innerParams = new URLSearchParams(qsPart);
    const host = segs[0] ?? "";
    if (host === "store" || host === "plugins" || host === "plugin_store") {
      const slug = innerParams.get("plugin") || innerParams.get("slug")
        || ((segs[1] === "plugin" || segs[1] === "plugins") ? segs[2] : null);
      const tab = innerParams.get("tab") || (segs[1] === "audio" ? "audio" : null);
      return { route: "plugins", pluginSlug: slug ?? null, storeTab: tab };
    }
    if (DIRECT_ROUTES.has(host as AppRouteId)) {
      return { route: host as AppRouteId };
    }
  }
  const [hashPath, hashQs = ""] = h.split("?");
  const hashParams = new URLSearchParams(hashQs);
  const normPath = hashPath.replace(/^\/+/, "").toLowerCase();
  if (normPath === "plugins" || normPath === "store" || normPath.startsWith("store/plugin/") || normPath.startsWith("plugins/")) {
    const segs = normPath.split("/").filter(Boolean);
    const slug = hashParams.get("plugin") || hashParams.get("slug") || pluginQuery
      || ((segs[1] === "plugin" || segs[1] === "plugins") ? segs[2] : (segs[0] === "plugins" && segs[1] ? segs[1] : null));
    const tab = hashParams.get("tab") || params.get("tab");
    return { route: "plugins", pluginSlug: slug ?? null, storeTab: tab };
  }
  if (DIRECT_ROUTES.has(normPath as AppRouteId)) {
    return { route: normPath as AppRouteId, pluginSlug: pluginQuery ?? null };
  }
  if (pluginQuery) {
    return { route: "plugins", pluginSlug: pluginQuery };
  }
  return null;
}

  const deepLink = parseProtocolOrHashDeepLink(source.hash ?? "", params);
  if (deepLink?.route) {
    return {
      initialRoute: deepLink.route,
      initialMediaTab,
      mode: deepLink.route === "media" ? "music" : "hub",
      initialPluginSlug: deepLink.pluginSlug ?? null,
      initialStoreTab: deepLink.storeTab ?? null,
    };
  }

  const isAboutPath = /^\/about(\/|$)/.test(pathname) || pathname.endsWith("/about");
  const isAboutHash = hash === "#about" || hash.startsWith("#about?") || hash.startsWith("#/about");
  if (isAboutPath || isAboutHash || viewParam === "about") {
    return { initialRoute: "about", initialMediaTab, mode: "hub" };
  }

  const isMusicHost = hostname.startsWith("music.") || hostname.startsWith("media.");
  const isMediaPath = /^\/media(\/|$)/.test(pathname) || pathname.endsWith("/media");
  const isMusicQuery = modeParam === "music" || viewParam === "media";

  if (isMusicHost || isMediaPath || isMusicQuery) {
    return { initialRoute: "media", initialMediaTab, mode: "music" };
  }

  return { initialRoute: "home", initialMediaTab, mode: "hub" };
}
