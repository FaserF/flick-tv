import { useRef, useState } from "react";
import {
  Activity,
  AppWindow,
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  Camera,
  ChevronLeft,
  Home,
  Keyboard,
  Moon,
  MousePointer2,
  Play,
  Power,
  Send,
  Shield,
  Terminal,
  Tv,
  Volume2,
  VolumeX,
  Wrench,
} from "lucide-react";
import { useI18n } from "../i18n";

type RemoteTab = "control" | "pointer" | "apps" | "debloat" | "vitals" | "tweaks" | "shell";

export interface TvNowPlaying {
  title?: string;
  artist?: string;
  appLabel?: string;
  playing?: boolean;
}

export function TvRemoteCard({
  remoteEntity,
  onChangeEntity,
  onCommand,
  onSendText,
  companionBaseUrl,
  companionToken,
  nowPlaying,
}: {
  remoteEntity: string;
  onChangeEntity: (entityId: string) => void;
  onCommand: (cmd: string) => void;
  onSendText?: (text: string) => void;
  companionBaseUrl?: string;
  companionToken?: string;
  nowPlaying?: TvNowPlaying;
}) {
  const { t } = useI18n();
  const [tab, setTab] = useState<RemoteTab>("control");
  const [showKeyboard, setShowKeyboard] = useState(false);
  const [draft, setDraft] = useState("");
  const [shellCmd, setShellCmd] = useState("getprop ro.product.model");
  const [shellOut, setShellOut] = useState("");
  const [vitals, setVitals] = useState<Record<string, unknown> | null>(null);
  const [apps, setApps] = useState<Array<{ package: string; label: string }>>([]);
  const [debloatList, setDebloatList] = useState<Array<{ package: string; label?: string }>>([]);
  const [panelStatus, setPanelStatus] = useState("");
  const dragStart = useRef<{ x: number; y: number } | null>(null);

  async function companionFetch(path: string, method = "GET", body?: Record<string, unknown>) {
    if (!companionBaseUrl) {
      setPanelStatus("Configure Companion URL or use HA proxy.");
      return null;
    }
    const headers: Record<string, string> = { "Content-Type": "application/json" };
    if (companionToken) headers.Authorization = `Bearer ${companionToken}`;
    try {
      const resp = await fetch(`${companionBaseUrl.replace(/\/$/, "")}${path}`, {
        method,
        headers,
        body: body ? JSON.stringify(body) : undefined,
      });
      const json = await resp.json();
      if (!resp.ok) setPanelStatus(String(json.error ?? `HTTP ${resp.status}`));
      else setPanelStatus("");
      return json;
    } catch (err) {
      setPanelStatus(err instanceof Error ? err.message : "Request failed");
      return null;
    }
  }

  const tabs: Array<{ id: RemoteTab; label: string; icon: typeof Tv }> = [
    { id: "control", label: "Pad", icon: Tv },
    { id: "pointer", label: "Ptr", icon: MousePointer2 },
    { id: "apps", label: "Apps", icon: AppWindow },
    { id: "debloat", label: "Debloat", icon: Shield },
    { id: "vitals", label: "Vitals", icon: Activity },
    { id: "tweaks", label: "Care", icon: Wrench },
    { id: "shell", label: "Shell", icon: Terminal },
  ];

  return (
    <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-4">
      <div className="flex items-center justify-between gap-2">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Tv className="h-4 w-4 text-sky-400" aria-hidden="true" />
          {t("smarthome.remote")}
        </h2>
        <input
          value={remoteEntity}
          onChange={(e) => onChangeEntity(e.target.value)}
          placeholder="remote.living_room_tv"
          aria-label={t("smarthome.remote_target")}
          className="w-44 rounded-lg border border-border bg-bg/70 px-2 py-1 font-mono text-[11px] text-text-muted"
        />
      </div>

      {nowPlaying?.title && (
        <div className="flex items-center justify-between gap-2 rounded-xl border border-sky-500/20 bg-sky-950/30 px-3 py-2 text-xs">
          <div className="min-w-0">
            <p className="truncate font-semibold text-text">{nowPlaying.title}</p>
            <p className="truncate text-[11px] text-text-muted">{[nowPlaying.artist, nowPlaying.appLabel].filter(Boolean).join(" • ")}</p>
          </div>
          <button
            type="button"
            onClick={() => onCommand("MEDIA_PLAY_PAUSE")}
            aria-label="Play or pause"
            className="rounded-lg bg-sky-500/20 p-1.5 text-sky-300 hover:bg-sky-500/30"
          >
            <Play className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}

      <div className="flex flex-wrap gap-1">
        {tabs.map(({ id, label, icon: Icon }) => (
          <button
            key={id}
            type="button"
            onClick={() => setTab(id)}
            className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] transition ${
              tab === id ? "border-sky-500/60 bg-sky-500/20 text-sky-200" : "border-border bg-bg/60 text-text-muted hover:text-text"
            }`}
          >
            <Icon className="h-3 w-3" aria-hidden="true" />
            {label}
          </button>
        ))}
      </div>

      {tab === "control" && (
        <div className="space-y-3">
          <div className="mx-auto grid w-fit grid-cols-3 gap-2">
            <div />
            <button type="button" onClick={() => onCommand("DPAD_UP")} aria-label={t("smarthome.remote_up")} className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2">
              <ArrowUp className="h-4 w-4" aria-hidden="true" />
            </button>
            <div />
            <button type="button" onClick={() => onCommand("DPAD_LEFT")} aria-label={t("smarthome.remote_left")} className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2">
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            </button>
            <button type="button" onClick={() => onCommand("DPAD_CENTER")} aria-label={t("smarthome.remote_ok")} className="rounded-xl bg-sky-500 p-3 text-xs font-bold text-on-accent hover:bg-sky-400">
              {t("smarthome.remote_ok")}
            </button>
            <button type="button" onClick={() => onCommand("DPAD_RIGHT")} aria-label={t("smarthome.remote_right")} className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2">
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
            <div />
            <button type="button" onClick={() => onCommand("DPAD_DOWN")} aria-label={t("smarthome.remote_down")} className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2">
              <ArrowDown className="h-4 w-4" aria-hidden="true" />
            </button>
            <div />
          </div>

          <div className="grid grid-cols-3 gap-2">
            <button type="button" onClick={() => onCommand("BACK")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" /> {t("smarthome.remote_back")}
            </button>
            <button type="button" onClick={() => onCommand("HOME")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <Home className="h-3.5 w-3.5" aria-hidden="true" /> {t("smarthome.remote_home")}
            </button>
            <button type="button" onClick={() => onCommand("POWER")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-rose-500/30 bg-rose-950/40 px-3 py-2 text-xs text-err hover:bg-rose-900/50">
              <Power className="h-3.5 w-3.5" aria-hidden="true" /> {t("smarthome.remote_power")}
            </button>
            <button type="button" onClick={() => onCommand("VOLUME_DOWN")} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">{t("smarthome.remote_vol_down")}</button>
            <button type="button" onClick={() => onCommand("MUTE")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <VolumeX className="h-3.5 w-3.5" aria-hidden="true" /> {t("smarthome.remote_mute")}
            </button>
            <button type="button" onClick={() => onCommand("VOLUME_UP")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <Volume2 className="h-3.5 w-3.5" aria-hidden="true" /> {t("smarthome.remote_vol_up")}
            </button>
          </div>

          <div className="grid grid-cols-3 gap-2">
            <button type="button" onClick={() => setShowKeyboard((v) => !v)} className={`inline-flex items-center justify-center gap-1 rounded-xl border px-3 py-2 text-xs ${showKeyboard ? "border-sky-500/60 bg-sky-500/20 text-sky-200" : "border-border bg-bg/70 text-text hover:bg-surface-2"}`}>
              <Keyboard className="h-3.5 w-3.5" aria-hidden="true" /> Text
            </button>
            <button type="button" onClick={() => onCommand("SCREEN_OFF_AUDIO")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <Moon className="h-3.5 w-3.5" aria-hidden="true" /> Dim
            </button>
            <button type="button" onClick={() => onCommand("SCREENSHOT")} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
              <Camera className="h-3.5 w-3.5" aria-hidden="true" /> Shot
            </button>
          </div>

          {showKeyboard && (
            <form
              className="flex gap-2"
              onSubmit={(e) => {
                e.preventDefault();
                const txt = draft.trim();
                if (!txt) return;
                if (onSendText) onSendText(txt);
                else onCommand(`INPUT_TEXT:${txt}`);
                setDraft("");
              }}
            >
              <input value={draft} onChange={(e) => setDraft(e.target.value)} placeholder="Send text to TV..." className="flex-1 rounded-xl border border-border bg-bg/80 px-3 py-2 text-xs text-text outline-none focus:border-sky-400" />
              <button type="submit" aria-label="Send text" className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400">
                <Send className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
            </form>
          )}
        </div>
      )}

      {tab === "pointer" && (
        <div
          role="button"
          tabIndex={0}
          onPointerDown={(e) => { dragStart.current = { x: e.clientX, y: e.clientY }; }}
          onPointerUp={(e) => {
            const s = dragStart.current;
            dragStart.current = null;
            if (!s) return;
            const dx = Math.round(e.clientX - s.x);
            const dy = Math.round(e.clientY - s.y);
            if (Math.abs(dx) < 6 && Math.abs(dy) < 6) {
              void companionFetch("/api/v1/remote/pointer", "POST", { x: 0.5, y: 0.5, click: true });
            } else {
              void companionFetch("/api/v1/remote/pointer", "POST", { dx, dy, click: false });
            }
          }}
          className="flex h-44 cursor-crosshair select-none items-center justify-center rounded-xl border border-dashed border-sky-500/40 bg-bg/60 text-xs text-text-muted"
        >
          Swipe to move cursor • Tap to click
        </div>
      )}

      {tab === "apps" && (
        <div className="space-y-2">
          <button
            type="button"
            onClick={async () => {
              const res = await companionFetch("/api/v1/apps");
              if (res?.apps) setApps(res.apps);
            }}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            Load Apps
          </button>
          <div className="max-h-48 space-y-1 overflow-y-auto">
            {apps.map((app) => (
              <div key={app.package} className="flex items-center justify-between gap-2 rounded-lg border border-border/60 bg-bg/40 px-2.5 py-1.5 text-xs">
                <span className="truncate text-text">{app.label}</span>
                <button type="button" onClick={() => void companionFetch("/api/v1/apps/launch", "POST", { package: app.package })} className="rounded bg-sky-500/20 px-2 py-0.5 text-[11px] text-sky-200 hover:bg-sky-500/30">
                  Launch
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      {tab === "debloat" && (
        <div className="space-y-2">
          <button
            type="button"
            onClick={async () => {
              const res = await companionFetch("/api/v1/debloat");
              if (res?.packages) setDebloatList(res.packages);
            }}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            Load Debloat List
          </button>
          <div className="max-h-48 space-y-1 overflow-y-auto">
            {debloatList.map((entry) => (
              <div key={entry.package} className="flex items-center justify-between gap-2 rounded-lg border border-border/60 bg-bg/40 px-2.5 py-1.5 text-xs">
                <span className="truncate text-text">{entry.label ?? entry.package}</span>
                <button type="button" onClick={() => void companionFetch("/api/v1/debloat/apply", "POST", { packages: [entry.package] })} className="rounded bg-rose-500/20 px-2 py-0.5 text-[11px] text-err">
                  Disable
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      {tab === "vitals" && (
        <div className="space-y-2">
          <button
            type="button"
            onClick={async () => {
              const res = await companionFetch("/api/v1/vitals");
              if (res) setVitals(res);
            }}
            className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            Poll Vitals
          </button>
          {vitals && (
            <pre className="max-h-40 overflow-auto rounded-xl bg-bg/70 p-2 font-mono text-[10px] text-text-muted">
              {JSON.stringify(vitals, null, 2)}
            </pre>
          )}
        </div>
      )}

      {tab === "tweaks" && (
        <div className="grid grid-cols-3 gap-2">
          <button type="button" onClick={() => void companionFetch("/api/v1/tweaks", "POST", { key: "clear_caches", value: "1" })} className="rounded-xl border border-border bg-bg/70 px-2 py-2 text-[11px] text-text">Trim Caches</button>
          <button type="button" onClick={() => void companionFetch("/api/v1/tweaks", "POST", { key: "animation_scale", value: "0.5" })} className="rounded-xl border border-border bg-bg/70 px-2 py-2 text-[11px] text-text">Anim 0.5x</button>
          <button type="button" onClick={() => void companionFetch("/api/v1/tweaks", "POST", { key: "private_dns", value: "dns.adguard-dns.com" })} className="rounded-xl border border-border bg-bg/70 px-2 py-2 text-[11px] text-text">AdGuard DNS</button>
        </div>
      )}

      {tab === "shell" && (
        <div className="space-y-2">
          <form
            className="flex gap-2"
            onSubmit={async (e) => {
              e.preventDefault();
              const res = await companionFetch("/api/v1/shell", "POST", { command: shellCmd });
              if (res) setShellOut(String(res.output ?? res.error ?? ""));
            }}
          >
            <input value={shellCmd} onChange={(e) => setShellCmd(e.target.value)} className="flex-1 rounded-xl border border-border bg-bg/80 px-2.5 py-1.5 font-mono text-[11px] text-text" />
            <button type="submit" className="rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent">Run</button>
          </form>
          {shellOut && <pre className="max-h-36 overflow-auto rounded-xl bg-bg/80 p-2 font-mono text-[10px] text-emerald-300">{shellOut}</pre>}
        </div>
      )}

      {panelStatus && <p className="text-[11px] text-amber-300">{panelStatus}</p>}
    </section>
  );
}
