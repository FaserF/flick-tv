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
