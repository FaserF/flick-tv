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
      className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-accent/30 bg-bg/75 px-4 py-3 backdrop-blur-md"
    >
      <div className="flex min-w-0 items-center gap-3">
        <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-accent-soft text-accent-text">
          <MapPin className="h-4 w-4" aria-hidden="true" />
        </div>
        <div className="min-w-0">
          <div className="truncate text-xs font-semibold text-text">
            {t("handoff.proximity_title", { room: suggestion.room, device: suggestion.target_name })}
          </div>
          {suggestion.payload?.title && (
            <div className="truncate text-[11px] text-text-muted">{suggestion.payload.title}</div>
          )}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <label className="inline-flex cursor-pointer items-center gap-2 rounded-xl border border-border bg-surface/70 px-2.5 py-1.5 text-[11px] text-text-muted">
          <input
            type="checkbox"
            checked={autoEnabled}
            onChange={(e) => onToggleAutoSwitch(suggestion.room, suggestion.target_id, e.target.checked)}
            className="accent-accent"
          />
          <span>{t("handoff.proximity_auto_switch")}</span>
        </label>
        <button
          type="button"
          onClick={() => onAccept(suggestion)}
          className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-accent-hover"
        >
          <span>{t("handoff.proximity_accept")}</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
        <button
          type="button"
          onClick={onDismiss}
          aria-label={t("handoff.dismiss")}
          className="inline-flex items-center justify-center rounded-xl border border-border bg-surface/70 p-2 text-text-muted hover:bg-surface-2 hover:text-text"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>
    </div>
  );
}
