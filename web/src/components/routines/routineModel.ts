// SPDX-License-Identifier: GPL-3.0-only
import type { RoutineStepRole } from "@faserf/addon-ui";

export interface RoutineStepJson {
  t: string;
  [key: string]: unknown;
}

export interface RoutineRule {
  v?: number;
  id: string;
  name: string;
  description: string;
  domain: "HOME_ASSISTANT" | "DEVICE" | "LAUNCHER" | "HERMES";
  enabled: boolean;
  is_preset?: boolean;
  tags: string[];
  triggers: RoutineStepJson[];
  conditions: RoutineStepJson[];
  actions: RoutineStepJson[];
  exit_actions: RoutineStepJson[];
}

export interface StepDescriptorView {
  role: RoutineStepRole;
  title: string;
  summary: string;
  categoryLabel: string;
}

export const ROUTINE_CATEGORIES = [
  { id: "all", label: "All" },
  { id: "media", label: "Media & TV" },
  { id: "household", label: "Smart Home" },
  { id: "device", label: "Device" },
  { id: "personal", label: "Personal" },
] as const;

export function describeStep(role: RoutineStepRole, step: RoutineStepJson): StepDescriptorView {
  const t = String(step.t ?? "").toLowerCase();
  if (role === "trigger") {
    switch (t) {
      case "cron":
        return { role, title: "Time Schedule", summary: `At ${String(step.expr ?? "07:30")}`, categoryLabel: "Schedule" };
      case "alarm":
        return { role, title: "Alarm Clock", summary: `Alarm ${String(step.ev ?? "RINGING").toLowerCase()}`, categoryLabel: "Schedule" };
      case "wifi":
        return {
          role,
          title: "Wi-Fi Network",
          summary: step.inv ? `Left Wi-Fi: ${String(step.ssid ?? "HOME")}` : `Connected to ${String(step.ssid ?? "HOME")}`,
          categoryLabel: "Network",
        };
      case "media_lifecycle":
        return {
          role,
          title: "Media Playback",
          summary: `${String(step.src ?? "Media")} playback ${String(step.k ?? "STARTED").toLowerCase()}`,
          categoryLabel: "Media",
        };
      case "sponsorblock":
        return { role, title: "SponsorBlock Skip", summary: `Skipped ${String(step.cat ?? "sponsor")} segment`, categoryLabel: "Media" };
      case "sleep_timer":
        return { role, title: "Sleep Timer", summary: "Sleep timer finished", categoryLabel: "Media" };
      case "cast_session":
        return {
          role,
          title: "Cast Session",
          summary: step.conn === false ? "Cast disconnected" : `Cast connected${step.dev ? `: ${String(step.dev)}` : ""}`,
          categoryLabel: "Media",
        };
      case "ha":
        return { role, title: "HA Entity State", summary: `${String(step.entity ?? "sensor")} = ${String(step.state ?? "on")}`, categoryLabel: "Smart Home" };
      case "tile":
        return { role, title: "Quick Tile", summary: `Quick tile ${String(step.slot ?? 1)} tapped`, categoryLabel: "Input" };
      default:
        return { role, title: "Trigger", summary: t.replace(/_/g, " ") || "Manual trigger", categoryLabel: "General" };
    }
  }
  if (role === "condition") {
    if (t === "time_window") {
      return { role, title: "Time Window", summary: `Between ${String(step.start ?? 19)}:00 and ${String(step.end ?? 2)}:00`, categoryLabel: "Schedule" };
    }
    if (t === "at_home") {
      return { role, title: "Home Presence", summary: step.home === false ? "Away from home" : "On home Wi-Fi", categoryLabel: "Network" };
    }
    return { role, title: "Condition", summary: t.replace(/_/g, " ") || "Condition active", categoryLabel: "Rule" };
  }
  switch (t) {
    case "play_media":
      return {
        role,
        title: "Play Media",
        summary: `${String(step.uri ?? "radio://morning")} (${String(step.mode ?? "audio")}) -> ${String(step.dev ?? "local")}`,
        categoryLabel: "Media",
      };
    case "av_mode":
      return { role, title: "Audio / Video Mode", summary: `Switch to ${String(step.mode ?? "audio")} mode`, categoryLabel: "Media" };
    case "eq":
      return { role, title: "Audio EQ Profile", summary: `Apply ${String(step.profile ?? "cinema")} EQ`, categoryLabel: "Audio" };
    case "ambilight":
      return { role, title: "Ambilight Preset", summary: `Set Ambilight to ${String(step.preset ?? "cinema")}`, categoryLabel: "Ambilight" };
    case "cast_transfer":
      return { role, title: "Transfer Cast", summary: `Cast to ${String(step.dev ?? "Living Room TV")}`, categoryLabel: "Media" };
    case "ha":
      return { role, title: "Home Assistant", summary: `${String(step.d ?? "light")}.${String(step.s ?? "turn_on")} -> ${String(step.dev ?? "entity")}`, categoryLabel: "Smart Home" };
    case "audio":
      return { role, title: "Audio & DND", summary: String(step.c ?? "ENABLE_DND").replace(/_/g, " ").toLowerCase(), categoryLabel: "Audio" };
    case "media_cmd":
      return { role, title: "Media Control", summary: String(step.cmd ?? "PAUSE").replace(/_/g, " ").toLowerCase(), categoryLabel: "Media" };
    case "wait":
      return { role, title: "Delay", summary: `Wait ${String(step.ms ?? 2000)} ms`, categoryLabel: "Flow" };
    case "sound":
      return { role, title: "Play Sound", summary: `${String(step.preset ?? "doorbell_chime")} (${String(step.vol ?? 85)}%)`, categoryLabel: "Audio" };
    case "torch":
      return { role, title: "Flashlight", summary: step.on === false ? "Flashlight off" : "Flashlight on", categoryLabel: "Device" };
    case "dev":
      return { role, title: "Device Control", summary: `${String(step.k ?? "RING_MODE")}: ${String(step.v ?? "silent")}`, categoryLabel: "Device" };
    case "notice":
      return { role, title: "Show Notice", summary: `"${String(step.m ?? "Routine active")}"`, categoryLabel: "Notifications" };
    default:
      return { role, title: "Action", summary: t.replace(/_/g, " ") || "Run step", categoryLabel: "General" };
  }
}

export function summarizeRule(rule: RoutineRule): string {
  const trig = rule.triggers[0] ? describeStep("trigger", rule.triggers[0]).summary : "";
  const act = rule.actions[0] ? describeStep("action", rule.actions[0]).summary : "";
  if (trig && act) return `${trig} -> ${act}`;
  return act || trig || rule.description;
}

export function filterRoutines(rules: RoutineRule[], category: string): RoutineRule[] {
  if (category === "media") {
    return rules.filter(
      (r) =>
        r.tags.some((tag) => ["media", "cinema", "music", "cast", "ambilight", "eq", "sponsorblock", "sleep"].includes(tag)) ||
        r.triggers.some((tr) => ["media_lifecycle", "sponsorblock", "sleep_timer", "cast_session"].includes(tr.t)),
    );
  }
  if (category === "household") {
    return rules.filter((r) => r.domain === "HOME_ASSISTANT" || r.tags.includes("household"));
  }
  if (category === "device") {
    return rules.filter((r) => r.domain === "DEVICE" || r.domain === "LAUNCHER");
  }
  if (category === "personal") {
    return rules.filter((r) => r.domain === "HERMES" || r.tags.includes("personal") || r.tags.includes("ai-generated"));
  }
  return rules;
}

export function generateOfflineRule(prompt: string): RoutineRule {
  const clean = prompt.trim();
  const low = clean.toLowerCase();
  const timeMatch = clean.match(/\b(\d{1,2}:\d{2})\b/);
  const triggers: RoutineStepJson[] =
    low.includes("sleep") || low.includes("schlaf")
      ? [{ t: "sleep_timer" }]
      : low.includes("cast")
        ? [{ t: "cast_session", conn: true }]
        : low.includes("movie") || low.includes("cinema") || low.includes("kino")
          ? [{ t: "media_lifecycle", k: "STARTED", src: "video" }]
          : low.includes("alarm") || low.includes("wecker")
            ? [{ t: "alarm", ev: "RINGING" }]
            : timeMatch
              ? [{ t: "cron", expr: timeMatch[1] }]
              : [{ t: "tile", slot: 1 }];

  const actions: RoutineStepJson[] = [];
  if (low.includes("cinema") || low.includes("kino") || low.includes("ambilight")) {
    actions.push({ t: "ambilight", preset: low.includes("off") || low.includes("aus") ? "off" : "cinema" });
  }
  if (low.includes("eq") || low.includes("cinema") || low.includes("kino")) {
    actions.push({ t: "eq", profile: "cinema" });
  }
  if (low.includes("music") || low.includes("radio") || low.includes("musik")) {
    actions.push({ t: "play_media", uri: "radio://morning", mode: "audio", dev: "local" });
  }
  if (low.includes("cast")) {
    actions.push({ t: "cast_transfer", dev: "Living Room TV" });
  }
  if (low.includes("light") || low.includes("licht")) {
    actions.push({ t: "ha", d: "light", s: low.includes("off") || low.includes("aus") ? "turn_off" : "turn_on", dev: "area.living_room" });
  }
  if (low.includes("dnd") || low.includes("nicht stören")) {
    actions.push({ t: "audio", c: "ENABLE_DND" });
  }
  if (actions.length === 0) {
    actions.push({ t: "notice", m: clean.slice(0, 120) || "Routine triggered" });
  }

  const domain: RoutineRule["domain"] =
    low.includes("light") || low.includes("licht")
      ? "HOME_ASSISTANT"
      : low.includes("cinema") || low.includes("music") || low.includes("cast")
        ? "LAUNCHER"
        : "DEVICE";

  return {
    v: 2,
    id: `ai_${Date.now()}`,
    name: clean.slice(0, 42) || "AI Routine",
    description: clean,
    domain,
    enabled: true,
    is_preset: false,
    tags: ["ai-generated"],
    triggers,
    conditions: [],
    actions,
    exit_actions: [],
  };
}

export const BUILTIN_ROUTINE_PRESETS: RoutineRule[] = [
  {
    v: 2,
    id: "preset_cinema_movie_start",
    name: "Cinema Movie Start",
    description: "Dim lights, activate Cinema Ambilight & Cinema EQ when video playback starts after sunset.",
    domain: "LAUNCHER",
    enabled: false,
    is_preset: true,
    tags: ["media", "cinema", "ambilight", "eq"],
    triggers: [{ t: "media_lifecycle", k: "STARTED", src: "video" }],
    conditions: [{ t: "time_window", start: 19, end: 2 }],
    actions: [
      { t: "ha", d: "light", s: "turn_on", dev: "area.living_room" },
      { t: "ambilight", preset: "cinema" },
      { t: "eq", profile: "cinema" },
    ],
    exit_actions: [{ t: "ambilight", preset: "bias" }],
  },
  {
    v: 2,
    id: "preset_morning_alarm_radio",
    name: "Morning Alarm -> Music Radio",
    description: "Switch to audio mode, set vocal EQ, and start morning radio when alarm ends.",
    domain: "LAUNCHER",
    enabled: false,
    is_preset: true,
    tags: ["media", "music", "alarm"],
    triggers: [{ t: "alarm", ev: "DISMISSED" }],
    conditions: [],
    actions: [
      { t: "av_mode", mode: "audio" },
      { t: "eq", profile: "morning_voice" },
      { t: "play_media", uri: "radio://morning", mode: "audio", dev: "local" },
    ],
    exit_actions: [],
  },
  {
    v: 2,
    id: "preset_sleep_timer_shutdown",
    name: "Sleep Timer -> Dim & Pause",
    description: "Pause media, turn off Ambilight, and enable DND when sleep timer finishes.",
    domain: "LAUNCHER",
    enabled: false,
    is_preset: true,
    tags: ["media", "sleep", "ambilight"],
    triggers: [{ t: "sleep_timer" }],
    conditions: [],
    actions: [
      { t: "media_cmd", cmd: "PAUSE" },
      { t: "ambilight", preset: "off" },
      { t: "audio", c: "ENABLE_DND" },
    ],
    exit_actions: [],
  },
  {
    v: 2,
    id: "preset_cast_handoff_cinema",
    name: "Cast Session -> Cinema Preset",
    description: "Switch Ambilight to cinema preset and notify TV when a Cast session connects.",
    domain: "LAUNCHER",
    enabled: false,
    is_preset: true,
    tags: ["media", "cast", "ambilight"],
    triggers: [{ t: "cast_session", conn: true }],
    conditions: [],
    actions: [
      { t: "ambilight", preset: "cinema" },
      { t: "notice", m: "Cast session active" },
    ],
    exit_actions: [{ t: "ambilight", preset: "off" }],
  },
  {
    v: 2,
    id: "preset_sponsorblock_notify",
    name: "SponsorBlock Skip Notice",
    description: "Show a subtle notice whenever SponsorBlock skips a sponsored segment.",
    domain: "LAUNCHER",
    enabled: false,
    is_preset: true,
    tags: ["media", "sponsorblock"],
    triggers: [{ t: "sponsorblock", cat: "sponsor" }],
    conditions: [],
    actions: [{ t: "notice", m: "Skipped sponsored segment" }],
    exit_actions: [],
  },
];
