export interface AppIdentity {
  displayName: string;
  shortName: string;
  subtitle: string;
  description: string;
  slug: string;
  serviceId: string;
  imageRepo: string;
  repoSlug: string;
  packageId: string;
}

declare global {
  // Injected from repo-root app-identity.json by Vite define config
  var __APP_IDENTITY__: AppIdentity | undefined;
}

const DEFAULT_IDENTITY: AppIdentity = {
  displayName: "Smart Home Launcher Hub",
  shortName: "Launcher Hub",
  subtitle: "Unified Smart Home, Media & AI Hub",
  description: "Unified Super-App Hub for Media, Live Radio, Smart Home, TV Remote, and AI.",
  slug: "smarthome-hub",
  serviceId: "smarthome-launcher-hub",
  imageRepo: "ghcr.io/faserf/smarthome-launcher-hub",
  repoSlug: "FaserF/smarthome-launcher",
  packageId: "de.fabiseitz.launcher",
};

export const APP_IDENTITY: AppIdentity =
  typeof globalThis.__APP_IDENTITY__ !== "undefined" ? globalThis.__APP_IDENTITY__ : DEFAULT_IDENTITY;
