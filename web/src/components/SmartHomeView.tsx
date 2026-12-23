import { useEffect, useState } from "react";
import { useI18n } from "../i18n";
import { fetchBackups, fetchUpdates } from "../lib/api";

export function SmartHomeView() {
  const { t } = useI18n();
  const [backups, setBackups] = useState<string | null>(null);
  const [updates, setUpdates] = useState<string | null>(null);

  useEffect(() => {
    fetchBackups().then((d) => setBackups(JSON.stringify(d, null, 2))).catch(() => setBackups(null));
    fetchUpdates().then((d) => setUpdates(JSON.stringify(d, null, 2))).catch(() => setUpdates(null));
  }, []);

  const cards = [
    { key: "smarthome.entities", data: null },
    { key: "smarthome.remote", data: null },
    { key: "smarthome.backups", data: backups },
    { key: "smarthome.updates", data: updates },
  ];

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-semibold text-white">{t("smarthome.title")}</h1>
        <p className="text-sm text-zinc-400">{t("smarthome.subtitle")}</p>
      </div>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {cards.map((c) => (
          <div key={c.key} className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
            <h2 className="mb-2 text-sm font-semibold text-white">{t(c.key)}</h2>
            {c.data ? (
              <pre className="max-h-48 overflow-auto text-xs text-zinc-300">{c.data}</pre>
            ) : (
              <p className="text-xs text-zinc-400">{t("smarthome.empty")}</p>
            )}
          </div>
        ))}
      </div>
    </div>
  );
}
