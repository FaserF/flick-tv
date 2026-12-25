import { Share2 } from "lucide-react";
import { useI18n } from "../../i18n";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";

function HandoffButtonInner({
  payload,
  onOpen,
  label,
  compact,
  className,
}: {
  payload: UniversalHandoffPayload;
  onOpen: (payload: UniversalHandoffPayload) => void;
  label?: string;
  compact: boolean;
  className: string;
}) {
  const { t } = useI18n();
  const text = label ?? t("handoff.button");
  return (
    <button
      type="button"
      onClick={() => onOpen(payload)}
      aria-label={`${text}: ${payload.title}`}
      title={`${text}: ${payload.title}`}
      className={`inline-flex items-center gap-1.5 rounded-xl border border-accent/30 bg-accent-soft px-3 py-1.5 text-xs font-medium text-[var(--faserf-text)] backdrop-blur-md transition hover:border-accent/50 ${className}`}
    >
      <Share2 className="h-3.5 w-3.5" aria-hidden="true" />
      {!compact || label ? <span>{text}</span> : <span className="hidden sm:inline">{text}</span>}
    </button>
  );
}

export function HandoffActionButton({
  payload,
  onOpen,
  label,
  compact = true,
  className = "",
}: {
  payload: UniversalHandoffPayload;
  onOpen?: (payload: UniversalHandoffPayload) => void;
  label?: string;
  compact?: boolean;
  className?: string;
}) {
  if (!onOpen) return null;
  return (
    <HandoffButtonInner
      payload={payload}
      onOpen={onOpen}
      label={label}
      compact={compact}
      className={className}
    />
  );
}
