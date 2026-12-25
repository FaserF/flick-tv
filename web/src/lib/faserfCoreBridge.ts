// SPDX-License-Identifier: GPL-3.0-only
/**
 * Lightweight bridge mirroring canonical v11.1+ DTOs/helpers from:
 * - `@faserf/ui-core` (`settings-pillars.ts`)
 * - `@faserf/update-client` (`github-links.ts`)
 * - `@faserf/ai-core` (`recommendations.ts`)
 * Kept in-repo while the workspace consumes published `@faserf/*@11.0.0`.
 */

export type SettingsTopPillarId =
  | "os_settings"
  | "launcher_settings"
  | "in_app_settings"
  | "updates"
  | "about";

export type SettingsPlatform = "android_tv" | "android_phone" | "windows_desktop" | "web_pwa";

export type InAppSettingsModuleId =
  | "media_cinema"
  | "music_player"
  | "video_hub"
  | "streaming_hub"
  | "hermes_agents"
  | "remote_cast_handoff"
  | "automations_messaging"
  | "plugins_extensions";

export interface SettingsTopPillarSpec {
  id: SettingsTopPillarId;
  label: string;
  iconKey: string;
  order: number;
  defaultHiddenInLauncher?: boolean;
  modules?: readonly InAppSettingsModuleId[];
}

export interface FocusedAboutInfo {
  appName: string;
  versionName: string;
  releaseDate?: string | null;
  buildChannel?: string;
  repoUrl?: string;
  docsUrl?: string;
}

export const IN_APP_SETTINGS_MODULES: readonly InAppSettingsModuleId[] = [
  "media_cinema",
  "music_player",
  "video_hub",
  "streaming_hub",
  "hermes_agents",
  "remote_cast_handoff",
  "automations_messaging",
  "plugins_extensions",
] as const;

export function getSettingsPillarsForPlatform(
  platform: SettingsPlatform = "web_pwa",
): SettingsTopPillarSpec[] {
  const pillars: SettingsTopPillarSpec[] = [];
  if (platform === "android_tv" || platform === "android_phone") {
    pillars.push({ id: "os_settings", label: "Android Settings", iconKey: "android_settings", order: 0 });
  } else if (platform === "windows_desktop") {
    pillars.push({ id: "os_settings", label: "Windows Settings", iconKey: "android_settings", order: 0 });
  }
  pillars.push(
    { id: "launcher_settings", label: "Launcher Settings", iconKey: "launcher", order: 1 },
    {
      id: "in_app_settings",
      label: "In-App Settings",
      iconKey: "apps",
      order: 2,
      modules: IN_APP_SETTINGS_MODULES,
    },
    { id: "updates", label: "Updates", iconKey: "updates", order: 3, defaultHiddenInLauncher: true },
    { id: "about", label: "About", iconKey: "about", order: 4 },
  );
  return pillars;
}

export const WEB_PWA_SETTINGS_PILLARS: readonly SettingsTopPillarSpec[] =
  getSettingsPillarsForPlatform("web_pwa");

const DEFAULT_GITHUB_WEB_BASE_URL = "https://github.com";
const OWNER_REPO_RE = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;

export function normalizeOwnerRepo(ownerRepo: string): string {
  const clean = ownerRepo.trim().replace(/^\/+|\/+$/g, "");
  if (!OWNER_REPO_RE.test(clean)) {
    throw new Error(`Invalid GitHub owner/repo: '${ownerRepo}'`);
  }
  return clean;
}

export const FaserfGithubLinks = {
  repoUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${webBaseUrl.replace(/\/+$/, "")}/${normalizeOwnerRepo(ownerRepo)}`;
  },
  docsUrl(
    ownerRepo: string,
    path = "",
    defaultBranch = "main",
    webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL,
  ): string {
    const repo = FaserfGithubLinks.repoUrl(ownerRepo, webBaseUrl);
    const cleanPath = path.trim().replace(/^\/+/, "");
    return cleanPath ? `${repo}/blob/${defaultBranch.replace(/^\/+|\/+$/g, "")}/${cleanPath}` : `${repo}#readme`;
  },
  releasesUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.repoUrl(ownerRepo, webBaseUrl)}/releases`;
  },
  releaseTagUrl(ownerRepo: string, tag: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.releasesUrl(ownerRepo, webBaseUrl)}/tag/${tag.trim()}`;
  },
};

export type RecommendationMediaType = "movie" | "series";

export interface EveningPreset {
  id: string;
  label: string;
  mediaTypes: RecommendationMediaType[];
  animeOnly: boolean;
  maxEpisodeRuntimeMin: number | null;
  minEpisodeCount: number | null;
  minBayesianRating: number | null;
}

export const EVENING_QUICK_PICKER_PRESETS: readonly EveningPreset[] = [
  { id: "all", label: "Alle", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
  { id: "catch_up_new", label: "Neue Folgen (30d)", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
  { id: "quick_anime", label: "20m Anime", mediaTypes: ["series"], animeOnly: true, maxEpisodeRuntimeMin: 30, minEpisodeCount: null, minBayesianRating: null },
  { id: "binge_series", label: "Binge-Serie", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: 8, minBayesianRating: null },
  { id: "movie_night", label: "Filmabend", mediaTypes: ["movie"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.0 },
  { id: "hidden_gems", label: "Hidden Gems", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.2 },
];

export interface EveningRecommendationItem {
  id: string;
  title: string;
  mediaType: RecommendationMediaType;
  score: number;
  bayesianRating?: number;
  year?: number | null;
  genres: string[];
  isAnime: boolean;
  isLocalLibrary?: boolean;
  episodeCount?: number | null;
  episodeRuntimeMin?: number | null;
  posterUrl?: string | null;
  reason?: string;
  tmdbId?: number | null;
}

export interface CatchUpEpisodeItem {
  seriesId: string;
  seriesTitle: string;
  seasonNumber: number;
  episodeNumber: number;
  episodeTitle?: string | null;
  newEpisodeCount: number;
  windowDays: 30 | 60;
  isAnime: boolean;
  isFavorite?: boolean;
  addedAt?: string | null;
  posterUrl?: string | null;
}

export interface EveningFeedResponse {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  generatedAt?: string;
  presetId: string;
  availablePresets?: EveningPreset[];
  items: EveningRecommendationItem[];
  catchUpEpisodes: CatchUpEpisodeItem[];
  totalCandidates?: number;
  fromCache?: boolean;
  stale?: boolean;
}

export interface WeeklyDigestResponse {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  weekStart?: string;
  weekEnd?: string;
  generatedAt?: string;
  headline: string;
  summary: string;
  topPicks: EveningRecommendationItem[];
  catchUpHighlights: CatchUpEpisodeItem[];
  activityTier?: "active" | "moderate" | "low" | "dormant";
}

export interface CinemaNewsletterPrefs {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  includeWatchedOrInProgress: boolean;
  [key: string]: unknown;
}
