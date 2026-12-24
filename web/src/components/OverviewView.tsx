import type { ReactNode } from "react";
import { Disc3, Bot, Tv, Settings, CheckCircle2, AlertCircle } from "lucide-react";
import { AgyShowcaseCard } from "./AgyShowcaseCard";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import { useI18n } from "../i18n";
import type { HubHealth } from "../lib/api";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import type { RouteId } from "../App";

export function OverviewView({
  health,
  onNavigate,
  onHandoff,
}: {
  health: HubHealth | null;
  onNavigate: (r: RouteId) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const { t } = useI18n();
  const upstreams = health?.upstreams ?? {};
  const allOk = health !== null && Object.values(upstreams).every((u) => u.ok);

  const actions: Array<{ id: RouteId; label: string; icon: ReactNode }> = [
    { id: "media", label: t("home.open_media"), icon: <Disc3 className="h-5 w-5 text-sky-400" /> },
    { id: "hermes", label: t("home.open_hermes"), icon: <Bot className="h-5 w-5 text-violet-400" /> },
    { id: "smarthome", label: t("home.open_smarthome"), icon: <Tv className="h-5 w-5 text-emerald-400" /> },
    { id: "settings", label: t("home.open_settings"), icon: <Settings className="h-5 w-5 text-amber-400" /> },
  ];

  return (
    <div className="space-y-6">
      <div className="rounded-2xl border border-white/10 bg-zinc-900/60 p-6 backdrop-blur-xl">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            {allOk ? (
              <CheckCircle2 className="h-6 w-6 text-emerald-400" />
            ) : (
              <AlertCircle className="h-6 w-6 text-amber-400" />
            )}
            <div>
              <h1 className="text-xl font-semibold text-white">{t("app.title")}</h1>
              <p className="text-sm text-zinc-400">
                {allOk ? t("home.status_online") : t("home.status_degraded")}
              </p>
            </div>
          </div>
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("app.title"),
              virtual_app_id: "home",
              virtual_app_route: "home",
              virtual_app_state_json: JSON.stringify({ status: health?.status ?? "unknown", upstreams: Object.keys(upstreams).length }),
            }}
          />
        </div>
      </div>

      <section>
        <h2 className="mb-3 text-sm font-medium uppercase tracking-wider text-zinc-400">
          {t("home.quick_actions")}
        </h2>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {actions.map((a) => (
            <button
              key={a.id}
              type="button"
              onClick={() => onNavigate(a.id)}
              aria-label={a.label}
              title={a.label}
              className="flex items-center gap-3 rounded-2xl border border-white/10 bg-zinc-900/50 p-4 text-left text-sm font-medium text-zinc-100 transition hover:border-sky-400/40 hover:bg-zinc-900/80"
            >
              {a.icon}
              <span>{a.label}</span>
            </button>
          ))}
        </div>
      </section>

      <AgyShowcaseCard />

      <section className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
        <h2 className="mb-3 text-sm font-medium uppercase tracking-wider text-zinc-400">
          {t("home.services")}
        </h2>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          {Object.entries(upstreams).map(([name, status]) => (
            <div
              key={name}
              className="flex items-center justify-between rounded-xl border border-white/5 bg-zinc-950/50 px-4 py-3"
            >
              <span className="font-mono text-sm text-zinc-200">{name}</span>
              <span className={`text-xs font-medium ${status.ok ? "text-emerald-400" : "text-rose-400"}`}>
                {status.ok ? t("common.online") : t("common.offline")}
              </span>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
