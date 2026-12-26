// SPDX-License-Identifier: GPL-3.0-only
import type { LiveActivityRecord, UniversalHandoffPayload } from "./handoffTypes";
import type { AppRouteId } from "./routeResolver";

const VALID_ROUTES: ReadonlySet<string> = new Set([
  "home",
  "media",
  "apps",
  "antigravity",
  "plugins",
  "smarthome",
  "hermes",
  "comms",
  "switchcraft",
  "nexscore",
  "settings",
]);

export function resolveRouteFromPayload(payload: UniversalHandoffPayload): AppRouteId {
  const hint = (payload.virtual_app_route ?? payload.virtual_app_id ?? "").replace(/^\/+/, "").toLowerCase();
  if (VALID_ROUTES.has(hint)) return hint as AppRouteId;
  if (payload.kind === "music_audio" || payload.kind === "cinema_video" || payload.kind === "video_youtube" || payload.kind === "live_tv") {
    return "media";
  }
  if (payload.kind === "camera_stream") return "smarthome";
  if (payload.kind === "voice_call") return "comms";
  if (hint.includes("agy") || hint.includes("antigravity") || hint.includes("agent") || hint.includes("coding_fleet")) return "antigravity";
  if (hint.includes("hermes") || hint.includes("chat")) return "hermes";
  if (hint.includes("plugin")) return "plugins";
  if (hint.includes("switchcraft")) return "switchcraft";
  if (hint.includes("nexscore") || hint.includes("scoreboard") || hint.includes("sudoku")) return "nexscore";
  if (hint.includes("home") || hint.includes("smart")) return "smarthome";
  return "home";
}

export function payloadFromActivity(act: LiveActivityRecord): UniversalHandoffPayload {
  const kind = act.kind === "media" ? "music_audio" : act.kind === "call" ? "voice_call" : "virtual_app";
  return {
    kind,
    title: act.title,
    subtitle: act.subtitle,
    virtual_app_id: act.kind,
    virtual_app_route: act.route ?? undefined,
    virtual_app_state_json: act.state ? JSON.stringify(act.state) : undefined,
  };
}
