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
  if (!request) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="wan-approval-title"
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-md"
    >
      <div className="w-full max-w-md space-y-4 rounded-2xl border border-amber-400/40 bg-zinc-950/90 p-5 shadow-2xl backdrop-blur-xl">
        <div className="flex items-start gap-3">
          <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-500/20 text-amber-300">
            <ShieldAlert className="h-5 w-5" aria-hidden="true" />
          </div>
          <div className="min-w-0">
            <h2 id="wan-approval-title" className="text-base font-semibold text-white">
              {t("handoff.wan_title")}
            </h2>
            <p className="mt-0.5 text-xs text-amber-200/90">
              {t("handoff.wan_subtitle", { sender: request.sender_name })}
            </p>
          </div>
        </div>

        <div className="space-y-1 rounded-xl border border-white/10 bg-zinc-900/70 p-3 text-xs">
          <div className="flex items-center justify-between gap-2">
            <span className="text-zinc-400">{t("handoff.wan_content")}</span>
            <span className="rounded-full bg-amber-500/20 px-2 py-0.5 text-[10px] font-medium uppercase text-amber-200">
              {request.trust_zone === "remote_wan" ? t("handoff.trust_wan") : t("handoff.trust_lan")}
            </span>
          </div>
          <div className="truncate font-semibold text-white">{request.payload.title}</div>
          <div className="font-mono text-[11px] text-zinc-500">
            {request.payload.kind}
            {request.sender_ip ? ` · ${request.sender_ip}` : ""}
          </div>
        </div>

        <div className="flex items-center justify-end gap-2">
          <button
            type="button"
            onClick={onReject}
            className="inline-flex items-center gap-1.5 rounded-xl border border-white/10 bg-zinc-900 px-4 py-2 text-xs font-medium text-zinc-200 hover:bg-zinc-800"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.reject")}
          </button>
          <button
            type="button"
            onClick={onApprove}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-zinc-950 hover:bg-sky-400"
          >
            <Check className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.approve")}
          </button>
        </div>
      </div>
    </div>
  );
}
