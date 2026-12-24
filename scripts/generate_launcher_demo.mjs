#!/usr/bin/env node
/**
 * Smart Home Launcher Live Demo Fixture Generator.
 * Parses real Kotlin sources, plugin manifests, and docs into synthetic,
 * privacy-safe JSON fixtures for the Multi-Device Live /demo/ Studio
 * and generates docs/reference/plugins-catalog.md.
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
      builtin: Boolean(p.builtin),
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
        content: `Loaded ${plugins.length} built-in plugins (${plugins.map((p) => p.slug).join(", ")}). This project is vibe-coded for personal use — fork freely!`,
        resolved_by: "demo-assistant",
        created_at: nowSec - 120,
      },
    ],
  };

  return {
    "GET /api/health": {
      status: "ok",
      service: "smarthome-launcher-web-demo",
      features: { media: true, hermes: true, webhooks: true, calls: false, finance: false, ocr: false, shop: false },
      upstreams: {
        home_assistant_demo: { ok: true, status: 200 },
        cinema_libmpv_demo: { ok: true, status: 200 },
        music_hub_demo: { ok: true, status: 200 },
        cast_ecdh_demo: { ok: true, status: 200 },
      },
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

function writePluginsDoc(plugins) {
  const lines = [
    "# Built-In Plugins Catalog",
    "",
    "Auto-generated from `plugins/repository.json` and `plugins/*/config.yaml`.",
    "",
    "| Plugin | Slug | Version | Engine | Built-in | Removable |",
    "| :--- | :--- | :--- | :--- | :--- | :--- |",
    ...plugins.map((p) => `| **${p.name}** | \`${p.slug}\` | \`${p.version}\` | \`${p.engine}\` | ${p.builtin ? "Yes" : "No"} | ${p.removable ? "Yes" : "No"} |`),
    "",
  ];
  for (const p of plugins) {
    lines.push(`## ${p.name} (\`${p.slug}\`)`, "", p.description, "");
  }
  const dest = path.join(ROOT, "docs/reference/plugins-catalog.md");
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFileSync(dest, `${lines.join("\n").trim()}\n`, "utf-8");
}

function main() {
  const layoutKt = readText("feature/launcher-ux/src/main/java/de/faserf/launcherux/DefaultAppLayoutPolicy.kt");
  const plugins = parsePlugins();
  const coreSix = parseCoreSix();
  const tvTabs = ["For you", "Movies & TV", "Home Assistant", "Hermes AI", "Apps"];
  const slots = parseDefaultSlots(layoutKt);
  const videoTiers = parseVideoTiers(layoutKt);

  const launcherData = {
    notice: "100% synthetic demo data — vibe-coded personal Smart Home project (GPL-3.0-only).",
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
  fs.writeFileSync(path.join(demoDir, "demo-fixture.json"), `${JSON.stringify(fixtureOut, null, 2)}\n`, "utf-8");
  fs.writeFileSync(path.join(demoDir, "demo-data.json"), `${JSON.stringify(launcherData, null, 2)}\n`, "utf-8");
  writePluginsDoc(plugins);

  console.log(`Generated launcher demo fixtures (${coreSix.length} virtual apps, ${launcherData.slots.length} slots, ${videoTiers.length} video tiers, ${plugins.length} plugins).`);
}

main();
