import { useI18n, type LangMode } from "../i18n";
import type { HubHealth } from "../lib/api";

export function SettingsView({ health }: { health: HubHealth | null }) {
  const { mode, setMode, t } = useI18n();
  const features = health?.features ?? {};
  const langs: Array<{ id: LangMode; label: string }> = [
    { id: "system", label: t("settings.language_system") },
    { id: "en", label: t("settings.language_en") },
    { id: "de", label: t("settings.language_de") },
  ];

  const plugins = [
    ["media", "settings.plugin_media"],
    ["hermes", "settings.plugin_hermes"],
    ["webhooks", "settings.plugin_webhooks"],
    ["calls", "settings.plugin_calls"],
    ["finance", "settings.plugin_finance"],
    ["ocr", "settings.plugin_ocr"],
    ["shop", "settings.plugin_shop"],
  ] as const;

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-semibold text-white">{t("settings.title")}</h1>
        <p className="text-sm text-zinc-400">{t("settings.subtitle")}</p>
      </div>

      <section className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
        <h2 className="mb-3 text-sm font-semibold text-white">{t("settings.language")}</h2>
        <div className="flex flex-wrap gap-2">
          {langs.map((l) => (
            <button
              key={l.id}
              type="button"
              onClick={() => setMode(l.id)}
              aria-label={`Set language to ${l.label}`}
              title={l.label}
              aria-pressed={mode === l.id}
              className={`rounded-xl px-4 py-2 text-sm font-medium transition ${
                mode === l.id
                  ? "bg-sky-500 text-zinc-950"
                  : "border border-white/10 bg-zinc-950/60 text-zinc-300 hover:bg-zinc-800"
              }`}
            >
              {l.label}
            </button>
          ))}
        </div>
      </section>

      <section className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
        <h2 className="mb-3 text-sm font-semibold text-white">{t("settings.plugins")}</h2>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {plugins.map(([id, labelKey]) => {
            const on = Boolean(features[id]);
            return (
              <div
                key={id}
                className="flex items-center justify-between rounded-xl border border-white/5 bg-zinc-950/50 px-4 py-3 text-sm"
              >
                <span className="text-zinc-200">{t(labelKey)}</span>
                <span className={`text-xs font-medium ${on ? "text-emerald-400" : "text-zinc-500"}`}>
                  {on ? t("common.enabled") : t("common.disabled")}
                </span>
              </div>
            );
          })}
        </div>
      </section>
    </div>
  );
}
