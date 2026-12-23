import { useI18n } from "../i18n";

export function CommsView() {
  const { t } = useI18n();
  const cards = ["comms.calls", "comms.telegram", "comms.webhooks", "comms.notifications"];

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-semibold text-white">{t("comms.title")}</h1>
        <p className="text-sm text-zinc-400">{t("comms.subtitle")}</p>
      </div>
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        {cards.map((k) => (
          <div key={k} className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5 text-sm font-medium text-zinc-200">
            {t(k)}
          </div>
        ))}
      </div>
    </div>
  );
}
