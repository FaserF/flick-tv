import type { ReceiverSessionPayload } from "../lib/handoffTypes";

export const HANDOFF_CAST_NAMESPACE = "urn:x-cast:de.faserf.launcher.handoff";

export type ReceiverViewKind =
  | "dbf_departures"
  | "google_home"
  | "cameras"
  | "hermes"
  | "music"
  | "video"
  | "clipboard"
  | "web_url"
  | "idle";

export interface ParsedReceiverView {
  view: ReceiverViewKind;
  title: string;
  subtitle: string;
  safeUrl: string | null;
  safeStreamUrl: string | null;
  safeArtworkUrl: string | null;
  lyrics: string | null;
  clipboardText: string | null;
  entries: Array<{ label: string; value: string; meta?: string }>;
}

export function sanitizeHttpUrl(raw?: string | null): string | null {
  if (!raw || typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (trimmed.startsWith("/") && !trimmed.startsWith("//")) return trimmed;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol === "http:" || parsed.protocol === "https:") {
      return parsed.toString();
    }
    return null;
  } catch {
    return null;
  }
}

export function sanitizeArtworkUrl(raw?: string | null): string | null {
  if (!raw || typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (/^data:image\/(png|jpeg|jpg|webp|gif);base64,[A-Za-z0-9+/=]+$/.test(trimmed)) {
    return trimmed;
  }
  return sanitizeHttpUrl(trimmed);
}

export function extractTokenFromSearch(search: string): string | null {
  const params = new URLSearchParams(search);
  const token = params.get("token")?.trim();
  return token ? token : null;
}

export function extractTokenFromCastMessage(raw: unknown): string | null {
  if (typeof raw === "string") {
    try {
      const parsed = JSON.parse(raw) as Record<string, unknown>;
      return extractTokenFromCastMessage(parsed);
    } catch {
      return raw.trim() || null;
    }
  }
  if (raw && typeof raw === "object") {
    const obj = raw as Record<string, unknown>;
    const token = obj.token ?? obj.receiver_token ?? obj.session_token;
    if (typeof token === "string" && token.trim()) return token.trim();
  }
  return null;
}

export function parseReceiverSession(raw: unknown): ReceiverSessionPayload | null {
  if (!raw || typeof raw !== "object") return null;
  const envelope = raw as Record<string, unknown>;
  const data = (
    envelope.payload && typeof envelope.payload === "object"
      ? envelope.payload
      : envelope.session && typeof envelope.session === "object"
        ? envelope.session
        : envelope
  ) as Record<string, unknown>;
  const kind = typeof data.kind === "string" ? data.kind : "";
  const title = typeof data.title === "string" ? data.title : "";
  if (!kind && !title) return null;

  let virtualState: Record<string, unknown> | null = null;
  if (data.virtual_app_state && typeof data.virtual_app_state === "object") {
    virtualState = data.virtual_app_state as Record<string, unknown>;
  } else if (typeof data.virtual_app_state_json === "string") {
    try {
      const parsed = JSON.parse(data.virtual_app_state_json) as unknown;
      if (parsed && typeof parsed === "object") virtualState = parsed as Record<string, unknown>;
    } catch {
      virtualState = null;
    }
  }

  return {
    token: typeof data.token === "string" ? data.token : "",
    kind: (kind || "virtual_app") as ReceiverSessionPayload["kind"],
    title: title || "Smart Home Launcher",
    subtitle: typeof data.subtitle === "string" ? data.subtitle : undefined,
    virtual_app_id: typeof data.virtual_app_id === "string" ? data.virtual_app_id : null,
    virtual_app_route: typeof data.virtual_app_route === "string" ? data.virtual_app_route : null,
    virtual_app_state: virtualState,
    web_url: typeof data.web_url === "string" ? data.web_url : null,
    stream_url: typeof data.stream_url === "string" ? data.stream_url : null,
    artwork_url: typeof data.artwork_url === "string" ? data.artwork_url : null,
    lyrics: typeof data.lyrics === "string" ? data.lyrics : null,
    clipboard_text: typeof data.clipboard_text === "string" ? data.clipboard_text : null,
    expires_at: typeof data.expires_at === "number" ? data.expires_at : undefined,
  };
}

function extractEntries(state: Record<string, unknown> | null | undefined): Array<{ label: string; value: string; meta?: string }> {
  if (!state) return [];
  const rawList = state.departures ?? state.items ?? state.entities ?? state.cameras ?? state.runs;
  if (Array.isArray(rawList)) {
    return rawList.slice(0, 12).map((item, idx) => {
      if (item && typeof item === "object") {
        const rec = item as Record<string, unknown>;
        return {
          label: String(rec.line ?? rec.name ?? rec.title ?? rec.id ?? `Item ${idx + 1}`),
          value: String(rec.time ?? rec.state ?? rec.status ?? rec.destination ?? ""),
          meta: rec.platform || rec.room || rec.delay ? String(rec.platform ?? rec.room ?? rec.delay) : undefined,
        };
      }
      return { label: `Item ${idx + 1}`, value: String(item) };
    });
  }
  return Object.entries(state)
    .filter(([, v]) => ["string", "number", "boolean"].includes(typeof v))
    .slice(0, 12)
    .map(([k, v]) => ({ label: k, value: String(v) }));
}

export function buildReceiverView(session: ReceiverSessionPayload | null): ParsedReceiverView {
  if (!session) {
    return {
      view: "idle",
      title: "Smart Home Launcher",
      subtitle: "Ready for Universal Handoff",
      safeUrl: null,
      safeStreamUrl: null,
      safeArtworkUrl: null,
      lyrics: null,
      clipboardText: null,
      entries: [],
    };
  }

  const appId = (session.virtual_app_id ?? "").toLowerCase();
  const entries = extractEntries(session.virtual_app_state);
  const safeUrl = sanitizeHttpUrl(session.web_url);
  const safeStreamUrl = sanitizeHttpUrl(session.stream_url);
  const safeArtworkUrl = sanitizeArtworkUrl(session.artwork_url);

  let view: ReceiverViewKind = "web_url";
  if (session.kind === "music_audio") view = "music";
  else if (session.kind === "camera_stream" || appId.includes("camera")) view = "cameras";
  else if (session.kind === "cinema_video" || session.kind === "video_youtube" || session.kind === "live_tv") view = "video";
  else if (session.kind === "clipboard_text") view = "clipboard";
  else if (appId.includes("dbf") || appId.includes("depart")) view = "dbf_departures";
  else if (appId.includes("home") || appId.includes("smarthome")) view = "google_home";
  else if (appId.includes("hermes") || appId.includes("agy")) view = "hermes";
  else if (entries.length > 0 && !safeUrl) view = "google_home";

  return {
    view,
    title: session.title,
    subtitle: session.subtitle ?? (session.virtual_app_id || session.kind),
    safeUrl,
    safeStreamUrl,
    safeArtworkUrl,
    lyrics: session.lyrics ?? null,
    clipboardText: session.clipboard_text ?? null,
    entries,
  };
}
