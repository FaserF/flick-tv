import { ArrowRight, MapPin, X } from "lucide-react";
import { useI18n } from "../../i18n";
import type { ProximitySuggestion } from "../../lib/handoffTypes";

export function ProximityHandoffBanner({
  suggestion,
  onAccept,
  onDismiss,
  onToggleAutoSwitch,
}: {
  suggestion: ProximitySuggestion | null;
  onAccept: (suggestion: ProximitySuggestion) => void;
  onDismiss: () => void;
  onToggleAutoSwitch: (room: string, targetId: string, enabled: boolean) => void;
}) {
  const { t } = useI18n();
  if (!suggestion) return null;

  const autoEnabled = Boolean(suggestion.auto_switch);

  return (
    <div
      role="status"
      aria-live="polite"
      className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-sky-400/30 bg-zinc-950/75 px-4 py-3 backdrop-blur-md"
    >
      <div className="flex min-w-0 items-center gap-3">
        <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-sky-500/20 text-sky-300">
          <MapPin className="h-4 w-4" aria-hidden="true" />
        </div>
        <div className="min-w-0">
          <div className="truncate text-xs font-semibold text-white">
            {t("handoff.proximity_title", { room: suggestion.room, device: suggestion.target_name })}
          </div>
          {suggestion.payload?.title && (
            <div className="truncate text-[11px] text-zinc-400">{suggestion.payload.title}</div>
          )}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <label className="inline-flex cursor-pointer items-center gap-2 rounded-xl border border-white/10 bg-zinc-900/70 px-2.5 py-1.5 text-[11px] text-zinc-300">
          <input
            type="checkbox"
            checked={autoEnabled}
            onChange={(e) => onToggleAutoSwitch(suggestion.room, suggestion.target_id, e.target.checked)}
            className="accent-sky-400"
          />
          <span>{t("handoff.proximity_auto_switch")}</span>
        </label>
        <button
          type="button"
          onClick={() => onAccept(suggestion)}
          className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-zinc-950 hover:bg-sky-400"
        >
          <span>{t("handoff.proximity_accept")}</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
        <button
          type="button"
          onClick={onDismiss}
          aria-label={t("handoff.dismiss")}
          className="inline-flex items-center justify-center rounded-xl border border-white/10 bg-zinc-900/70 p-2 text-zinc-400 hover:bg-zinc-800 hover:text-zinc-100"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>
    </div>
  );
}
