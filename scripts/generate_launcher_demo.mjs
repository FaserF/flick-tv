#!/usr/bin/env node
/**
 * Smart Home Launcher Live Demo Fixture Generator.
 * Parses real Kotlin sources and plugins/repository.json into synthetic,
 * privacy-safe JSON fixtures for the Multi-Device Live /demo/ Studio.
 * NOTE: docs/reference/plugins-catalog.md is maintained separately and never overwritten here.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");

const readText = (rel) => {
  const full = path.join(ROOT, rel);
  return fs.existsSync(full) ? fs.readFileSync(full, "utf-8") : "";
};

function parsePlugins() {
  const raw = readText("plugins/repository.json");
  if (!raw) return [];
  const repo = JSON.parse(raw);
  return (repo.plugins || []).map((p) => {
    const cfg = readText(`plugins/${p.slug}/config.yaml`);
    const verMatch = cfg.match(/^version:\s*["']?([^\n"']+)/m);
    const docs = readText(`plugins/${p.slug}/DOCS.md`);
    return {
      slug: p.slug,
      name: p.name,
      version: verMatch ? verMatch[1].trim() : p.version,
      description: p.description,
      engine: p.engine,
      kind: p.kind || "virtual_app",
      category: p.category || "system",
      virtualAppId: p.virtual_app_id || "",
      platforms: p.platforms || [],
      platformCapabilities: p.platform_capabilities || {},
      companionRequirements: p.companion_requirements || [],
      facets: p.facets || [],
      builtin: Boolean(p.builtin),
      defaultEnabled: p.default_enabled !== false,
      availability: p.core_protected ? "core_os" : (p.availability || "default_on"),
      presetDefaults: p.preset_defaults || {
        minimal_standalone: p.availability !== "opt_in",
        default: p.availability !== "opt_in",
        faserf_default: true,
      },
      coreProtected: Boolean(p.core_protected),
      removable: Boolean(p.removable),
      channel: p.channel || "stable",
      hasDocs: docs.trim().length > 0,
    };
  });
}

function parseDefaultSlots(layoutKt) {
  const block = layoutKt.match(/val defaultSlots[^=]*=\s*listOf\(([\s\S]*?)\n\s*\)/);
  if (!block) return [];
  const labelMap = {
    "VirtualApps.LAUNCHER_PKG": "Settings",
    "VirtualApps.CINEMA_PKG": "Cinema (libmpv)",
    "VirtualApps.MUSIC_PKG": "Music Hub",
    "VirtualApps.VIDEO_PKG": "Video Bridge",
    "VirtualApps.PLAY_STORE_PKG": "Store & Plugins",
    "VirtualApps.HERMES_PKG": "Hermes AI",
    "com.disney.disneyplus": "Disney+",
    "com.amazon.amazonvideo.livingroom": "Prime Video",
    "com.zdf.android.mediathek": "ZDF",
    "de.swr.avp.ard.tv": "ARD",
    "tv.twitch.android.app": "Twitch",
    "com.soundcloud.android": "SoundCloud",
  };
  return block[1]
    .split("\n")
    .map((l) => l.trim())
    .filter((l) => l.startsWith("listOf("))
    .map((line, idx) => {
      const inner = line.replace(/^listOf\(|\),?$/g, "");
      const items = inner.split(",").map((s) => s.trim().replace(/^["']|["']$/g, ""));
      const primary = items[0] || "";
      return {
        slot: idx + 1,
        name: labelMap[primary] || primary,
        primary,
        fallbacks: items.slice(1),
        virtual: primary.startsWith("VirtualApps."),
      };
    });
}

function parseVideoTiers(layoutKt) {
  const tiers = [];
  const re = /\/\/\s*(Tier\s+\d+:\s*[^\n]+)\n([\s\S]*?)(?=\/\/\s*Tier|\n\s*\))/g;
  let m;
  while ((m = re.exec(layoutKt)) !== null) {
    const pkgs = [...m[2].matchAll(/"([^"]+)"/g)].map((x) => x[1]);
    tiers.push({ tier: m[1].trim(), packages: pkgs });
  }
  return tiers;
}

function parseCoreSix() {
  return [
    { id: "settings", name: "Settings", deepLink: "faserf-app://settings", summary: "OS, Launcher, ~49 Cinema options, Cast pairs, Store & Plugins." },
    { id: "tv_remote", name: "Remote Control", deepLink: "faserf-app://tv_remote", summary: "Dual-transport companion (:8765 WebSocket + Wireless ADB)." },
    { id: "cinema", name: "Cinema", deepLink: "faserf-app://cinema", summary: "Isolated :player libmpv engine, Jellyfin/Emby vault, Live TV EPG." },
    { id: "music", name: "Music Hub", deepLink: "faserf-app://music", summary: "Spotify, YT Music, Jellyfin/Emby, SoundCloud & Radio dual-deck." },
    { id: "video", name: "Video Bridge", deepLink: "faserf-app://video", summary: "4-tier SmartTube -> Morphe -> ReVanced -> YouTube priority." },
    { id: "hermes", name: "Hermes AI", deepLink: "faserf-app://hermes", summary: "Command Center & 13 adaptive smart home virtual apps." },
  ];
}

function buildWebHubFixtures(plugins) {
  const nowSec = Math.floor(Date.now() / 1000);
  const threads = [
    {
      thread_id: "thr-smarthome",
      title: "Smart Home & Media",
      topic_slug: "smarthome",
      specialist_slug: "media",
      badge: "Home & Media",
      unread_count: 1,
      pinned_card: {
        badge: "Synthetic Demo",
        title: "Living Room Media Deck",
        lead: "Zero private data — simulated Jellyfin, Spotify & HA status.",
        metrics: [
          { label: "Active Mode", value: "TV 10-ft" },
          { label: "Cast Security", value: "AES-256-GCM" },
        ],
      },
      updated_at: nowSec,
    },
    {
      thread_id: "thr-code",
      title: "Launcher Dev Notes",
      topic_slug: "code",
      specialist_slug: "launcher",
      badge: "GPL-3.0",
      unread_count: 0,
      updated_at: nowSec - 120,
    },
  ];
  const messages = {
    "thr-smarthome": [
      {
        msg_id: "m-1",
        thread_id: "thr-smarthome",
        role: "user",
        content: "Show living room media and lights summary.",
        created_at: nowSec - 180,
      },
      {
        msg_id: "m-2",
        thread_id: "thr-smarthome",
        role: "assistant",
        content: "Demo Living Room TV is idle on the Google TV-style home dock. Floor Lamp is at 40% warm white and Cinema Bias Light is ready for libmpv HDR playback.",
        resolved_by: "demo-assistant",
        actions: [{ id: "act-scene", label: "Activate Cinema Scene", callback_data: "scene:cinema" }],
        created_at: nowSec - 170,
      },
    ],
    "thr-code": [
      {
        msg_id: "m-3",
        thread_id: "thr-code",
        role: "assistant",
        content: `Loaded ${plugins.length} modular plugins (${plugins.filter((p) => p.availability === "opt_in").length} opt-in: SwitchCraft, NexScore, Morphe, OmniDesk). Standalone-ready with 3 presets (GPL-3.0-only).`,
        resolved_by: "demo-assistant",
        created_at: nowSec - 120,
      },
    ],
  };

  const syncPlugins = plugins.map((p) => ({
    id: p.slug,
    slug: p.slug,
    name: p.name,
    version: p.version,
    description: p.description,
    engine: p.engine,
    kind: p.kind,
    category: p.category,
    virtual_app_id: p.virtualAppId,
    platforms: p.platforms,
    platform_capabilities: p.platformCapabilities,
    companion_requirements: p.companionRequirements,
    facets: p.facets,
    builtin: p.builtin,
    enabled: p.defaultEnabled,
    default_enabled: p.defaultEnabled,
    availability: p.availability,
    preset_defaults: p.presetDefaults,
    core_protected: p.coreProtected,
    removable: p.removable,
    channel: p.channel,
  }));

  const setupPayload = {
    ok: true,
    setup_completed: true,
    instance_name: "Smart Home Launcher Demo",
    preset: "default",
    default_locale: "en",
    multi_user_enabled: false,
    allow_local_auth: true,
    telegram_auth: false,
    local_auth: true,
    integrations: {
      home_assistant: "",
      jellyfin: "",
      seerr: "",
      omniroute: "",
    },
    smarthome: { entities: {} },
  };

  return {
    "GET /api/health": {
      status: "ok",
      service: "smarthome-launcher-web-preview",
      features: {
        media: true,
        hermes: true,
        webhooks: true,
        calls: false,
        finance: false,
        ocr: false,
        shop: false,
        switchcraft: false,
        morphe: false,
        nexscore: false,
      },
      upstreams: {
        home_assistant_demo: { ok: true, status: 200 },
        cinema_libmpv_demo: { ok: true, status: 200 },
        music_hub_demo: { ok: true, status: 200 },
        cast_ecdh_demo: { ok: true, status: 200 },
      },
    },
    "GET /api/v1/setup": setupPayload,
    "POST /api/v1/setup": { ok: true, config: setupPayload },
    "GET /api/v1/client-bootstrap": {
      ok: true,
      schema_version: 2,
      preset: "default",
      instance_name: "Smart Home Launcher Demo",
      default_locale: "en",
      capabilities: {
        media: true,
        hermes: true,
        webhooks: true,
        calls: false,
        finance: false,
        ocr: false,
        shop: false,
        switchcraft: false,
        morphe: false,
        nexscore: false,
      },
      client_defaults: {
        common: { pwa_host_enabled: true },
        web: { hide_unavailable_features: false },
      },
      smarthome_entities: {},
      automation_templates: [],
      updated_at: nowSec,
    },
    "GET /api/v1/launcher/plugins/sync": {
      synced: true,
      last_synced_at: new Date(nowSec * 1000).toISOString(),
      updated_at_ms: nowSec * 1000,
      tombstones: {},
      plugins: syncPlugins,
      pwa_apps: [
        { id: "demo-docs", name: "Launcher Docs", url: "https://faserf.github.io/smarthome-launcher/docs/", category: "docs" },
      ],
    },
    "GET /api/v1/switchcraft/status": {
      enabled: false,
      available: false,
      companion_required: "local_windows_agent",
      windows_agent_online: false,
      mode: "remote_relay",
    },
    "GET /api/v1/switchcraft/community-switches": {
      switches: [
        { id: "7zip", name: "7-Zip", installer_type: "nsis", silent_args: "/S", source: "demo" },
        { id: "vlc", name: "VLC media player", installer_type: "nsis", silent_args: "/S", source: "demo" },
      ],
      total: 2,
    },
    "GET /api/v1/nexscore/status": {
      online: true,
      enabled: false,
      pdfReady: false,
      decksAvailable: ["truth-or-dare", "would-you-rather", "charades"],
    },
    "GET /api/v1/nexscore/decks": {
      decks: [
        { id: "truth-or-dare", title: "Truth or Dare (Demo)", count: 24 },
        { id: "would-you-rather", title: "Would You Rather (Demo)", count: 24 },
        { id: "charades", title: "Charades (Demo)", count: 24 },
      ],
    },
    "GET /api/v1/morphe/status": {
      enabled: false,
      available: false,
      storage_mode: "local",
      has_feed_token: false,
      mode: "remote_relay",
    },
    "GET /api/v1/morphe/catalog.json": {
      apps: [
        { id: "youtube-morphe", name: "Morphe Video Client (Demo)", package: "app.morphe.youtube", version: "demo", channel: "stable" },
      ],
    },
    "GET /api/agents": { agents: [{ id: "hermes-demo", status: "ready", mode: "synthetic" }] },
    "GET /api/updates/status": { channel: "stable", installed: "demo", latest: "demo", update_available: false },
    "GET /api/backups/list": { backups: [{ id: "demo-backup-01", created_at: "2026-12-20", size_kb: 42 }] },
    "GET /api/playback/state": {
      active_deck: "music-hub",
      provider: "Spotify / Jellyfin Demo Mix",
      title: "Midnight Skyline (Demo Track)",
      artist: "Synthetic Synthwave Collective",
      playing: true,
      sponsorblock_skipped: 2,
      cast_target: "Living Room TV",
    },
    "GET /api/topology": {
      nodes: [
        { id: "tv", role: "Android TV 10-ft", status: "online" },
        { id: "phone", role: "Smartphone M3", status: "online" },
        { id: "desktop", role: "Windows x64", status: "standby" },
      ],
    },
    "POST /api/chat": { reply: "Demo reply: all controls in this sandbox run locally in your browser with synthetic data." },
    "GET /api/v1/chats/threads": { threads },
    "GET /api/v1/threads": { threads },
    "GET /api/v1/chats/threads/thr-smarthome/messages": { messages: messages["thr-smarthome"] },
    "GET /api/v1/chats/threads/thr-code/messages": { messages: messages["thr-code"] },
    "POST /api/v1/chats/threads/thr-smarthome/actions": {
      ok: true,
      requires_confirmation: false,
      confirm_token: null,
      resolved_by: "demo-scene",
      message: {
        msg_id: "m-act",
        thread_id: "thr-smarthome",
        role: "assistant",
        content: "Demo Cinema Scene triggered: Floor Lamp dimmed to 15%, Bias Light enabled.",
        created_at: nowSec,
      },
    },
  };
}

function main() {
  const layoutKt = readText("feature/launcher-ux/src/main/java/de/faserf/launcherux/DefaultAppLayoutPolicy.kt");
  const plugins = parsePlugins();
  const coreSix = parseCoreSix();
  const tvTabs = ["For you", "Movies & TV", "Home Assistant", "Hermes AI", "Apps"];
  const slots = parseDefaultSlots(layoutKt);
  const videoTiers = parseVideoTiers(layoutKt);
  const optInPlugins = plugins.filter((p) => p.availability === "opt_in").map((p) => p.slug);

  const launcherData = {
    notice: "100% synthetic demo data — Standalone-ready Mini-OS with 38 modular plugins & 3 presets (GPL-3.0-only).",
    presets: [
      { id: "minimal_standalone", label: "Minimal Standalone", summary: "Local launcher, Generic PWA Host & core controls — zero external services." },
      { id: "default", label: "Default", summary: "Media Hub, Smart Home & webhooks ready for home servers (opt-in plugins off)." },
      { id: "faserf_default", label: "Full Ecosystem (faserf_default)", summary: "Enables Hermes AI, agents, templates & all 4 opt-in plugins." },
    ],
    pluginSummary: {
      total: plugins.length,
      coreOs: plugins.filter((p) => p.coreProtected).length,
      defaultOn: plugins.filter((p) => p.defaultEnabled && !p.coreProtected).length,
      optIn: optInPlugins.length,
      optInSlugs: optInPlugins,
      byKind: {
        hybrid: plugins.filter((p) => p.kind === "hybrid").length,
        virtual_app: plugins.filter((p) => p.kind === "virtual_app").length,
        interface: plugins.filter((p) => p.kind === "interface").length,
        system_feature: plugins.filter((p) => p.kind === "system_feature").length,
      },
    },
    standaloneInfo: {
      pwaHostSlug: "pwa-apps",
      hideUnavailableKey: "shl.hideUnavailableFeatures",
      bootstrapPath: "/data/import/server-config.yaml",
    },
    coreSix,
    tvTabs,
    slots: slots.length ? slots : coreSix.map((v, i) => ({ slot: i + 1, name: v.name, primary: v.id, fallbacks: [], virtual: true })),
    videoTiers,
    musicProviders: ["Spotify", "YouTube Music", "Jellyfin / Emby", "SoundCloud", "Radio"],
    cinemaHighlights: [
      { key: "shader_preset", label: "GLSL Shader", value: "Anime4K (Fast)" },
      { key: "afr_matching", label: "Auto Frame Rate", value: "Enabled" },
      { key: "hdr_tone_mapping", label: "HDR / DV Tone Map", value: "Auto (bt.2390)" },
      { key: "audio_passthrough", label: "HDMI Passthrough", value: "AC3 / EAC3 / DTS" },
      { key: "skip_intro", label: "Skip Intro / Credits", value: "Prompt" },
      { key: "offline_downloads", label: "Offline Sync", value: "Wi-Fi Only" },
    ],
    haEntities: [
      { id: "light.living_floor_lamp", name: "Floor Lamp", domain: "light", room: "Living Room", on: true, detail: "40% Warm" },
      { id: "light.cinema_bias_strip", name: "Cinema Bias Light", domain: "light", room: "Living Room", on: false, detail: "Standby" },
      { id: "climate.living_thermostat", name: "Living Room Climate", domain: "climate", room: "Living Room", on: true, detail: "21.5 C" },
      { id: "media_player.living_tv", name: "Living Room Google TV", domain: "media_player", room: "Living Room", on: true, detail: "Home Dock" },
      { id: "scene.cinema_night", name: "Cinema Night Scene", domain: "scene", room: "Living Room", on: false, detail: "Dim Lights" },
      { id: "binary_sensor.patio_door", name: "Patio Door Sensor", domain: "sensor", room: "Hallway", on: false, detail: "Closed" },
    ],
    plugins,
  };

  const fixtureOut = {
    scenarios: ["living_room", "cinema_night", "kids_mode"],
    initialState: { scenario: "living_room" },
    fixtures: buildWebHubFixtures(plugins),
    launcherData,
  };

  const demoDir = path.join(ROOT, "demo-site");
  fs.mkdirSync(demoDir, { recursive: true });
  fs.writeFileSync(path.join(demoDir, "demo-fixture.json"), `${JSON.stringify(fixtureOut)}\n`, "utf-8");
  fs.writeFileSync(path.join(demoDir, "demo-data.json"), `${JSON.stringify(launcherData)}\n`, "utf-8");

  console.log(`Generated launcher demo fixtures (${coreSix.length} virtual apps, ${launcherData.slots.length} slots, ${videoTiers.length} video tiers, ${plugins.length} plugins, ${optInPlugins.length} opt-in).`);
}

main();
