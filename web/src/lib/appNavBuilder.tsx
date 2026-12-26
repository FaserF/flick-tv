// SPDX-License-Identifier: GPL-3.0-only
import {
  Bot,
  Compass,
  Disc3,
  Gamepad2,
  Home,
  Info,
  LayoutGrid,
  Library,
  PhoneCall,
  PlaySquare,
  Puzzle,
  Radio,
  Search,
  Settings,
  Tv,
  Wrench,
} from "lucide-react";
import type { SidebarNavGroup } from "@faserf/addon-ui";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";

export interface BuildNavGroupsInput {
  t: (key: string) => string;
  route: AppRouteId;
  mediaTab: MediaSuiteTab;
  mediaEnabled: boolean;
  hermesEnabled: boolean;
  appsEnabled: boolean;
  commsEnabled: boolean;
  switchcraftEnabled?: boolean;
  nexscoreEnabled?: boolean;
  hideUnavailableFeatures: boolean;
  setRoute: (route: AppRouteId) => void;
  goMedia: (tab: MediaSuiteTab) => void;
}

export function buildSidebarNavGroups(input: BuildNavGroupsInput): SidebarNavGroup<string>[] {
  const {
    t,
    route,
    mediaTab,
    mediaEnabled,
    hermesEnabled,
    appsEnabled,
    commsEnabled,
    switchcraftEnabled = false,
    nexscoreEnabled = false,
    hideUnavailableFeatures,
    setRoute,
    goMedia,
  } = input;
  const unavailableBadge = t("nav.unavailable_badge");

  return [
    ...(mediaEnabled
      ? [
          {
            id: "media",
            label: t("nav.media"),
            items: [
              { id: "media:discover", label: "Listen Now", icon: <Compass className="h-4 w-4" />, active: route === "media" && mediaTab === "discover", onClick: () => goMedia("discover") },
              { id: "media:search", label: "Search", icon: <Search className="h-4 w-4" />, active: route === "media" && mediaTab === "search", onClick: () => goMedia("search") },
              { id: "media:library", label: "Library", icon: <Library className="h-4 w-4" />, active: route === "media" && mediaTab === "library", onClick: () => goMedia("library") },
              { id: "media:video", label: "Video", icon: <PlaySquare className="h-4 w-4" />, active: route === "media" && mediaTab === "video", onClick: () => goMedia("video") },
              { id: "media:radio", label: "Live Radio", icon: <Radio className="h-4 w-4" />, active: route === "media" && mediaTab === "radio", onClick: () => goMedia("radio") },
            ],
          },
        ]
      : !hideUnavailableFeatures
        ? [
            {
              id: "media",
              label: t("nav.media"),
              items: [
                {
                  id: "media:discover",
                  label: t("nav.media"),
                  badge: unavailableBadge,
                  icon: <Disc3 className="h-4 w-4 opacity-40" />,
                  active: route === "media",
                  onClick: () => goMedia("discover"),
                },
              ],
            },
          ]
        : []),
    {
      id: "hub",
      label: t("app.title"),
      items: [
        { id: "home", label: t("nav.home"), icon: <Home className="h-4 w-4" />, active: route === "home", onClick: () => setRoute("home") },
        { id: "smarthome", label: t("nav.smarthome"), icon: <Tv className="h-4 w-4" />, active: route === "smarthome", onClick: () => setRoute("smarthome") },
        ...(hermesEnabled || !hideUnavailableFeatures
          ? [{
              id: "hermes",
              label: t("nav.hermes"),
              badge: hermesEnabled ? undefined : unavailableBadge,
              icon: <Bot className={`h-4 w-4 ${hermesEnabled ? "" : "opacity-40"}`} />,
              active: route === "hermes",
              onClick: () => setRoute("hermes"),
            }]
          : []),
        ...(appsEnabled || !hideUnavailableFeatures
          ? [{
              id: "antigravity",
              label: "Antigravity",
              badge: appsEnabled ? undefined : unavailableBadge,
              icon: <Bot className={`h-4 w-4 ${appsEnabled ? "" : "opacity-40"}`} />,
              active: route === "antigravity",
              onClick: () => setRoute("antigravity"),
            }]
          : []),
        ...(appsEnabled || !hideUnavailableFeatures
          ? [{
              id: "apps",
              label: t("nav.apps"),
              badge: appsEnabled ? undefined : unavailableBadge,
              icon: <LayoutGrid className={`h-4 w-4 ${appsEnabled ? "" : "opacity-40"}`} />,
              active: route === "apps",
              onClick: () => setRoute("apps"),
            }]
          : []),
        ...(commsEnabled || !hideUnavailableFeatures
          ? [{
              id: "comms",
              label: t("nav.comms"),
              badge: commsEnabled ? undefined : unavailableBadge,
              icon: <PhoneCall className={`h-4 w-4 ${commsEnabled ? "" : "opacity-40"}`} />,
              active: route === "comms",
              onClick: () => setRoute("comms"),
            }]
          : []),
        { id: "plugins", label: t("nav.plugins"), icon: <Puzzle className="h-4 w-4" />, active: route === "plugins", onClick: () => setRoute("plugins") },
        ...(switchcraftEnabled || !hideUnavailableFeatures
          ? [{
              id: "switchcraft",
              label: t("nav.switchcraft"),
              badge: switchcraftEnabled ? undefined : t("plugins.opt_in_badge"),
              icon: <Wrench className={`h-4 w-4 ${switchcraftEnabled ? "" : "opacity-60"}`} />,
              active: route === "switchcraft",
              onClick: () => setRoute("switchcraft"),
            }]
          : []),
        ...(nexscoreEnabled || !hideUnavailableFeatures
          ? [{
              id: "nexscore",
              label: t("nav.nexscore"),
              badge: nexscoreEnabled ? undefined : t("plugins.opt_in_badge"),
              icon: <Gamepad2 className={`h-4 w-4 ${nexscoreEnabled ? "" : "opacity-60"}`} />,
              active: route === "nexscore",
              onClick: () => setRoute("nexscore"),
            }]
          : []),
        { id: "settings", label: t("nav.settings"), icon: <Settings className="h-4 w-4" />, active: route === "settings", onClick: () => setRoute("settings") },
        { id: "about", label: t("nav.about"), icon: <Info className="h-4 w-4" />, active: route === "about", onClick: () => setRoute("about") },
      ],
    },
  ];
}
