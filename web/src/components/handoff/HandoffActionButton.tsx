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
      className={`inline-flex items-center gap-1.5 rounded-xl border border-sky-400/30 bg-sky-500/15 px-3 py-1.5 text-xs font-medium text-sky-200 backdrop-blur-md transition hover:bg-sky-500/25 ${className}`}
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
