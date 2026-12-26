import React, { useEffect, useMemo, useState } from "react";
import { createPortal } from "react-dom";
import {
  ArrowDownToLine,
  ChevronDown,
  ChevronUp,
  KeyRound,
  Link2,
  RefreshCw,
  Send,
  ShieldAlert,
  UploadCloud,
  Users,
  X,
} from "lucide-react";
import { useI18n } from "../../i18n";
import { pairAirPlay, pairMatter, uploadHandoffFile } from "../../lib/handoffApi";
import {
  deduplicateAndRankTargets,
  formatProtocolLabel,
  type HandoffDeviceGroup,
  type HandoffProtocol,
  type HandoffTargetInfo,
  type UniversalHandoffPayload,
} from "../../lib/handoffTypes";
import { evaluateClipboardPrivacy } from "../../lib/useClipboardSync";

export function HandoffPickerModal({
  open,
  payload,
  targets,
  localDeviceId,
  onClose,
  onRefresh,
  onDispatch,
  onPull,
}: {
  open: boolean;
  payload: UniversalHandoffPayload | null;
  targets: HandoffTargetInfo[];
  localDeviceId: string;
  onClose: () => void;
  onRefresh: () => void;
  onDispatch: (params: {
    targetIds: string[];
    targetName: string;
    protocol: HandoffProtocol;
    forcedProtocol?: HandoffProtocol | null;
    payload: UniversalHandoffPayload;
  }) => Promise<{ ok: boolean; status?: string; message?: string }>;
  onPull: (sourceDeviceId: string) => Promise<{ ok: boolean }>;
}) {
  const { t } = useI18n();
  const [expandedGroup, setExpandedGroup] = useState<string | null>(null);
  const [protocolOverrides, setProtocolOverrides] = useState<Record<string, HandoffProtocol>>({});
  const [multiRoomIds, setMultiRoomIds] = useState<string[]>([]);
  const [togetherEnabled, setTogetherEnabled] = useState(false);
  const [togetherRoomId, setTogetherRoomId] = useState("HOME");
  const [dropText, setDropText] = useState("");
  const [dragActive, setDragActive] = useState(false);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);
  const [pairingTarget, setPairingTarget] = useState<{ id: string; kind: "airplay" | "matter"; name: string } | null>(null);
  const [pairingCode, setPairingCode] = useState("");
  const [uploadedFile, setUploadedFile] = useState<{ name: string; url: string; mime?: string } | null>(null);

  const effectiveKind = payload?.kind ?? "music_audio";
  const groups = useMemo(
    () => deduplicateAndRankTargets(effectiveKind, targets, localDeviceId),
    [effectiveKind, localDeviceId, targets],
  );
  const activeOtherDevices = useMemo(
    () => targets.filter((dev) => dev.id !== localDeviceId && (dev.active_app || dev.active_title)),
    [localDeviceId, targets],
  );

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  if (!open || !payload) return null;

  const isAudio = payload.kind === "music_audio";

  const toggleMultiRoom = (id: string) => {
    setMultiRoomIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const resolvePayload = (): UniversalHandoffPayload => {
    if (uploadedFile) {
      return {
        ...payload,
        kind: "shared_file",
        title: uploadedFile.name,
        file_name: uploadedFile.name,
        file_mime_type: uploadedFile.mime ?? "application/octet-stream",
        file_transfer_url: uploadedFile.url,
        together_room_id: togetherEnabled ? togetherRoomId.trim() || "HOME" : undefined,
      };
    }
    const trimmed = dropText.trim();
    if (trimmed) {
      const isUrl = /^https?:\/\/\S+$/i.test(trimmed);
      if (isUrl) {
        return {
          ...payload,
          kind: "web_url",
          title: trimmed,
          web_url: trimmed,
          together_room_id: togetherEnabled ? togetherRoomId.trim() || "HOME" : undefined,
        };
      }
      return {
        ...payload,
        kind: "clipboard_text",
        title: trimmed.slice(0, 60),
        clipboard_text: trimmed,
      };
    }
    return {
      ...payload,
      multi_room_target_ids: multiRoomIds,
      together_room_id: togetherEnabled ? togetherRoomId.trim() || "HOME" : payload.together_room_id,
    };
  };

  const sendToGroup = async (group: HandoffDeviceGroup) => {
    const trimmed = dropText.trim();
    if (trimmed && !/^https?:\/\/\S+$/i.test(trimmed)) {
      const privacy = evaluateClipboardPrivacy(trimmed);
      if (!privacy.allowed) {
        setStatusMsg(t("handoff.privacy_blocked", { reason: privacy.reason ?? "blocked" }));
        return;
      }
    }
    const forced = protocolOverrides[group.group_id];
    const selectedRoute = forced ? group.routes.find((r) => r.protocol === forced) : group.routes[0];
    if (selectedRoute?.requires_pairing && selectedRoute.pairing_kind) {
      setPairingTarget({ id: selectedRoute.target_id, kind: selectedRoute.pairing_kind, name: group.name });
      return;
    }
    const primaryId = selectedRoute?.target_id ?? group.best_target_id;
    const targetIds = isAudio && multiRoomIds.length > 0 ? Array.from(new Set([primaryId, ...multiRoomIds])) : [primaryId];
    const res = await onDispatch({
      targetIds,
      targetName: group.name,
      protocol: selectedRoute?.protocol ?? group.best_protocol,
      forcedProtocol: forced ?? null,
      payload: resolvePayload(),
    });
    if (res.status === "pending_approval") {
      setStatusMsg(t("handoff.awaiting_approval", { target: group.name }));
    } else if (res.ok) {
      setStatusMsg(t("handoff.sent_ok", { target: group.name }));
      onClose();
    } else {
      setStatusMsg(res.message ?? t("common.error"));
    }
  };

  const handleFile = async (file: File | undefined) => {
    if (!file) return;
    setStatusMsg(t("handoff.uploading"));
    const res = await uploadHandoffFile(file);
    if (res.ok && res.url) {
      setUploadedFile({ name: res.file_name ?? file.name, url: res.url, mime: res.mime_type ?? file.type });
      setStatusMsg(t("handoff.file_ready", { name: file.name }));
    } else {
      setStatusMsg(t("common.error"));
    }
  };

  const handlePairSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!pairingTarget) return;
    const res =
      pairingTarget.kind === "airplay"
        ? await pairAirPlay(pairingTarget.id, pairingCode.trim())
        : await pairMatter(pairingTarget.id, pairingCode.trim());
    setStatusMsg(res.ok ? t("handoff.pair_ok") : res.message ?? t("common.error"));
    if (res.ok) {
      setPairingTarget(null);
      setPairingCode("");
      onRefresh();
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="handoff-picker-title"
      className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-md"
    >
      <div className="flex max-h-[90vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-border bg-bg/90 shadow-2xl backdrop-blur-xl">
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="min-w-0">
            <h2 id="handoff-picker-title" className="text-base font-semibold text-text">
              {t("handoff.picker_title")}
            </h2>
            <p className="truncate text-xs text-text-muted">
              {payload.title} · <span className="font-mono">{payload.kind}</span>
            </p>
          </div>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              aria-label={t("media.cast_refresh")}
              onClick={onRefresh}
              className="rounded-xl border border-border bg-surface p-2 text-text-muted hover:bg-surface-2"
            >
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
            </button>
            <button
              type="button"
              aria-label={t("handoff.close")}
              onClick={onClose}
              className="rounded-xl border border-border bg-surface p-2 text-text-muted hover:bg-surface-2"
            >
              <X className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        </div>

        <div className="space-y-4 overflow-y-auto p-5">
          {statusMsg && (
            <div role="status" className="flex items-center gap-2 rounded-xl border border-sky-400/30 bg-sky-500/10 px-3 py-2 text-xs text-accent-text">
              <ShieldAlert className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{statusMsg}</span>
            </div>
          )}

          {pairingTarget && (
            <form onSubmit={(e) => void handlePairSubmit(e)} className="space-y-2 rounded-xl border border-amber-400/30 bg-amber-500/10 p-3">
              <div className="flex items-center gap-2 text-xs font-semibold text-warn">
                <KeyRound className="h-4 w-4" aria-hidden="true" />
                <span>
                  {pairingTarget.kind === "airplay"
                    ? t("handoff.pair_airplay_title", { target: pairingTarget.name })
                    : t("handoff.pair_matter_title", { target: pairingTarget.name })}
                </span>
              </div>
              <div className="flex gap-2">
                <input
                  value={pairingCode}
                  onChange={(e) => setPairingCode(e.target.value)}
                  placeholder={pairingTarget.kind === "airplay" ? "PIN" : "Matter Setup Code"}
                  className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 font-mono text-xs text-text"
                />
                <button type="submit" className="rounded-xl bg-amber-400 px-3 py-1.5 text-xs font-semibold text-on-accent">
                  {t("handoff.pair_submit")}
                </button>
              </div>
            </form>
          )}

          {activeOtherDevices.length > 0 && (
            <section className="space-y-2">
              <h3 className="text-[11px] font-semibold uppercase tracking-wider text-text-muted">
                {t("handoff.active_other_devices")}
              </h3>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                {activeOtherDevices.map((dev) => (
                  <button
                    key={`pull_${dev.id}`}
                    type="button"
                    onClick={() => void onPull(dev.id).then((r) => r.ok && onClose())}
                    className="flex items-center justify-between gap-2 rounded-xl border border-border bg-surface/60 px-3 py-2 text-left text-xs hover:border-sky-400/40"
                  >
                    <div className="min-w-0">
                      <div className="truncate font-medium text-text">{dev.name}</div>
                      <div className="truncate text-[11px] text-text-muted">{dev.active_title ?? dev.active_app}</div>
                    </div>
                    <ArrowDownToLine className="h-4 w-4 shrink-0 text-sky-400" aria-hidden="true" />
                  </button>
                ))}
              </div>
            </section>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-surface/50 px-3 py-2 text-xs">
            <label className="inline-flex cursor-pointer items-center gap-2 text-text">
              <input
                type="checkbox"
                checked={togetherEnabled}
                onChange={(e) => setTogetherEnabled(e.target.checked)}
                className="accent-violet-400"
              />
              <Users className="h-3.5 w-3.5 text-violet-400" aria-hidden="true" />
              <span>{t("handoff.together_toggle")}</span>
            </label>
            {togetherEnabled && (
              <input
                value={togetherRoomId}
                onChange={(e) => setTogetherRoomId(e.target.value)}
                aria-label={t("media.room_code_placeholder")}
                className="w-28 rounded-lg border border-border bg-bg px-2 py-1 font-mono text-xs uppercase text-text"
              />
            )}
          </div>

          <section className="space-y-2">
            <h3 className="text-[11px] font-semibold uppercase tracking-wider text-text-muted">
              {t("handoff.targets_heading")}
            </h3>
            {groups.length === 0 ? (
              <p className="rounded-xl border border-dashed border-border p-4 text-xs text-text-muted">
                {t("handoff.no_targets")}
              </p>
            ) : (
              <ul className="space-y-2">
                {groups.map((group) => {
                  const isExpanded = expandedGroup === group.group_id;
                  const activeProto = protocolOverrides[group.group_id] ?? group.best_protocol;
                  return (
                    <li key={group.group_id} className="rounded-xl border border-border bg-surface/60 p-3">
                      <div className="flex items-center justify-between gap-2">
                        <div className="flex min-w-0 items-center gap-2.5">
                          {isAudio && (
                            <input
                              type="checkbox"
                              aria-label={`${t("handoff.multi_room")}: ${group.name}`}
                              checked={multiRoomIds.includes(group.best_target_id)}
                              onChange={() => toggleMultiRoom(group.best_target_id)}
                              className="accent-sky-400"
                            />
                          )}
                          <div className="min-w-0">
                            <div className="truncate text-sm font-medium text-text">{group.name}</div>
                            <div className="text-[11px] text-text-muted">
                              {formatProtocolLabel(activeProto)}
                              {group.room ? ` · ${group.room}` : ""}
                            </div>
                          </div>
                        </div>
                        <div className="flex shrink-0 items-center gap-1.5">
                          {group.routes.length > 1 && (
                            <button
                              type="button"
                              aria-label={`${t("handoff.protocol_override")}: ${group.name}`}
                              aria-expanded={isExpanded}
                              onClick={() => setExpandedGroup(isExpanded ? null : group.group_id)}
                              className="rounded-lg border border-border bg-bg/70 p-2 text-text-muted hover:bg-surface-2"
                            >
                              {isExpanded ? <ChevronUp className="h-3.5 w-3.5" aria-hidden="true" /> : <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />}
                            </button>
                          )}
                          <button
                            type="button"
                            onClick={() => void sendToGroup(group)}
                            className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400"
                          >
                            <Send className="h-3.5 w-3.5" aria-hidden="true" />
                            {t("handoff.send")}
                          </button>
                        </div>
                      </div>
                      {isExpanded && (
                        <div className="mt-2.5 flex flex-wrap gap-1.5 border-t border-border pt-2.5">
                          <span className="w-full text-[10px] uppercase tracking-wider text-text-subtle">
                            {t("handoff.protocol_override")}
                          </span>
                          {group.routes.map((route) => {
                            const selected = activeProto === route.protocol;
                            return (
                              <button
                                key={`${route.target_id}:${route.protocol}`}
                                type="button"
                                aria-pressed={selected}
                                onClick={() =>
                                  setProtocolOverrides((prev) => ({ ...prev, [group.group_id]: route.protocol }))
                                }
                                className={`rounded-lg px-2.5 py-1 text-[11px] font-medium transition ${
                                  selected
                                    ? "bg-sky-500/25 text-accent-text ring-1 ring-sky-400/40"
                                    : "border border-border bg-bg/70 text-text-muted hover:bg-surface-2"
                                }`}
                              >
                                {formatProtocolLabel(route.protocol)}
                              </button>
                            );
                          })}
                        </div>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
          </section>

          <section
            onDragOver={(e) => {
              e.preventDefault();
              setDragActive(true);
            }}
            onDragLeave={() => setDragActive(false)}
            onDrop={(e) => {
              e.preventDefault();
              setDragActive(false);
              void handleFile(e.dataTransfer.files?.[0]);
            }}
            className={`space-y-2 rounded-xl border border-dashed p-3 transition ${
              dragActive ? "border-sky-400 bg-sky-500/10" : "border-border-strong bg-zinc-900/40"
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-text-muted">
              <span className="inline-flex items-center gap-1.5 font-medium">
                <UploadCloud className="h-4 w-4 text-sky-400" aria-hidden="true" />
                {t("handoff.drop_title")}
              </span>
              <label className="cursor-pointer rounded-lg border border-border bg-bg px-2.5 py-1 text-[11px] text-text hover:bg-surface-2">
                {t("handoff.drop_pick_file")}
                <input
                  type="file"
                  className="hidden"
                  onChange={(e) => void handleFile(e.target.files?.[0])}
                />
              </label>
            </div>
            <div className="flex items-center gap-2">
              <Link2 className="h-4 w-4 shrink-0 text-text-subtle" aria-hidden="true" />
              <input
                value={dropText}
                onChange={(e) => setDropText(e.target.value)}
                placeholder={t("handoff.drop_placeholder")}
                className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text placeholder-zinc-500"
              />
            </div>
            {uploadedFile && <div className="text-[11px] text-ok">{uploadedFile.name}</div>}
          </section>
        </div>
      </div>
    </div>,
    document.body,
  );
}
