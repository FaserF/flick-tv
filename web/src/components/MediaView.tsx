import { useEffect, useState } from "react";
import { useI18n } from "../i18n";
import { fetchMediaState } from "../lib/api";

export function MediaView() {
  const { t } = useI18n();
  const [state, setState] = useState<string | null>(null);
  const [error, setError] = useState(false);

  useEffect(() => {
    fetchMediaState()
      .then((d) => setState(JSON.stringify(d, null, 2)))
      .catch(() => setError(true));
  }, []);

  const sections = ["media.playback", "media.extensions", "media.cast", "media.together"];

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-semibold text-white">{t("media.title")}</h1>
        <p className="text-sm text-zinc-400">{t("media.subtitle")}</p>
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
        {sections.map((k) => (
          <div key={k} className="rounded-2xl border border-white/10 bg-zinc-900/50 p-4 text-sm font-medium text-zinc-200">
            {t(k)}
          </div>
        ))}
      </div>
      <div className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5 text-sm text-zinc-300">
        {error ? t("media.empty") : state ? <pre className="overflow-auto text-xs">{state}</pre> : t("common.loading")}
      </div>
    </div>
  );
}
