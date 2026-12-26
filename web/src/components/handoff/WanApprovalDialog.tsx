import { useEffect } from "react";
import { createPortal } from "react-dom";
import { ShieldAlert, Check, X } from "lucide-react";
import { useI18n } from "../../i18n";
import type { HandoffApprovalRequest } from "../../lib/handoffTypes";

export function WanApprovalDialog({
  request,
  onApprove,
  onReject,
}: {
  request: HandoffApprovalRequest | null;
  onApprove: () => void;
  onReject: () => void;
}) {
  const { t } = useI18n();
  useEffect(() => {
    if (!request) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onReject();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [request, onReject]);
  if (!request || typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="wan-approval-title"
      className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-md"
    >
      <div className="w-full max-w-md space-y-4 rounded-2xl border border-amber-400/40 bg-bg/90 p-5 shadow-2xl backdrop-blur-xl">
        <div className="flex items-start gap-3">
          <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-500/20 text-warn">
            <ShieldAlert className="h-5 w-5" aria-hidden="true" />
          </div>
          <div className="min-w-0">
            <h2 id="wan-approval-title" className="text-base font-semibold text-text">
              {t("handoff.wan_title")}
            </h2>
            <p className="mt-0.5 text-xs text-amber-200/90">
              {t("handoff.wan_subtitle", { sender: request.sender_name })}
            </p>
          </div>
        </div>

        <div className="space-y-1 rounded-xl border border-border bg-surface/70 p-3 text-xs">
          <div className="flex items-center justify-between gap-2">
            <span className="text-text-muted">{t("handoff.wan_content")}</span>
            <span className="rounded-full bg-amber-500/20 px-2 py-0.5 text-[10px] font-medium uppercase text-warn">
              {request.trust_zone === "remote_wan" ? t("handoff.trust_wan") : t("handoff.trust_lan")}
            </span>
          </div>
          <div className="truncate font-semibold text-text">{request.payload.title}</div>
          <div className="font-mono text-[11px] text-text-subtle">
            {request.payload.kind}
            {request.sender_ip ? ` · ${request.sender_ip}` : ""}
          </div>
        </div>

        <div className="flex items-center justify-end gap-2">
          <button
            type="button"
            onClick={onReject}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-4 py-2 text-xs font-medium text-text hover:bg-surface-2"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.reject")}
          </button>
          <button
            type="button"
            onClick={onApprove}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400"
          >
            <Check className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.approve")}
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
