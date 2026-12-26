import { useCallback, useEffect, useState } from "react";
import { deleteClipboardEntry, fetchClipboardHistory, pushClipboardEntry } from "./handoffApi";
import { hasSessionAuth } from "./sessionAuth";
import type { ClipboardEntry } from "./handoffTypes";

export const MAX_CLIPBOARD_HISTORY = 20;

export interface PrivacyCheckResult {
  allowed: boolean;
  reason?: string;
}

const API_KEY_PATTERNS: ReadonlyArray<{ regex: RegExp; reason: string }> = [
  { regex: /\bsk-[A-Za-z0-9_-]{12,}/, reason: "api_key" },
  { regex: /\bsk_live_[A-Za-z0-9]{12,}/, reason: "api_key" },
  { regex: /\bgh[pousr]_[A-Za-z0-9]{20,}/, reason: "api_key" },
  { regex: /\bAKIA[0-9A-Z]{16}\b/, reason: "api_key" },
  { regex: /\bBearer\s+[A-Za-z0-9._~+/-]{16,}=*/i, reason: "bearer_token" },
  { regex: /\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}/, reason: "jwt_token" },
  { regex: /(?:password|passcode|passwd|pwd|otp|2fa|totp|secret\s*key|pin\s*code)\s*[:=]\s*\S+/i, reason: "secret_hint" },
  { regex: /\b(?:one[-\s]?time\s+(?:code|password)|verification\s+code|login\s+code)\b.*\b\d{4,8}\b/i, reason: "otp_code" },
];

export function evaluateClipboardPrivacy(
  text: string,
  options?: { isSensitive?: boolean; kidsMode?: boolean },
): PrivacyCheckResult {
  if (options?.kidsMode) return { allowed: false, reason: "kids_mode" };
  if (options?.isSensitive) return { allowed: false, reason: "sensitive_flag" };
  const trimmed = text.trim();
  if (!trimmed) return { allowed: false, reason: "empty" };
  for (const rule of API_KEY_PATTERNS) {
    if (rule.regex.test(trimmed)) {
      return { allowed: false, reason: rule.reason };
    }
  }
  return { allowed: true };
}

function classifyClipboardText(text: string): "url" | "snippet" | "text" {
  const trimmed = text.trim();
  if (/^https?:\/\/\S+$/i.test(trimmed)) return "url";
  if (trimmed.includes("\n") || trimmed.length > 120) return "snippet";
  return "text";
}

export function useClipboardSync(params: {
  deviceId: string;
  deviceName?: string;
  wsEntries?: ClipboardEntry[];
  kidsMode?: boolean;
}) {
  const { deviceId, deviceName = "Web Hub", wsEntries, kidsMode = false } = params;
  const [entries, setEntries] = useState<ClipboardEntry[]>([]);
  const [filterWarning, setFilterWarning] = useState<string | null>(null);
  const [lastCopiedId, setLastCopiedId] = useState<string | null>(null);

  const mergeEntries = useCallback((incoming: ClipboardEntry[]) => {
    setEntries((prev) => {
      const map = new Map<string, ClipboardEntry>();
      for (const item of [...incoming, ...prev]) {
        if (item.id && !map.has(item.id)) map.set(item.id, item);
      }
      return Array.from(map.values())
        .sort((a, b) => (b.created_at ?? 0) - (a.created_at ?? 0))
        .slice(0, MAX_CLIPBOARD_HISTORY);
    });
  }, []);

  const refresh = useCallback(async () => {
    if (!(await hasSessionAuth())) return;
    const remote = await fetchClipboardHistory();
    if (remote.length > 0) mergeEntries(remote);
  }, [mergeEntries]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  useEffect(() => {
    if (wsEntries && wsEntries.length > 0) mergeEntries(wsEntries);
  }, [wsEntries, mergeEntries]);

  const pushText = useCallback(
    async (text: string, options?: { isSensitive?: boolean }) => {
      const check = evaluateClipboardPrivacy(text, {
        isSensitive: options?.isSensitive,
        kidsMode,
      });
      if (!check.allowed) {
        setFilterWarning(check.reason ?? "blocked");
        return { ok: false, blocked: true, reason: check.reason };
      }
      setFilterWarning(null);
      const kind = classifyClipboardText(text);
      const optimistic: ClipboardEntry = {
        id: `clip_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
        text: text.trim(),
        kind,
        source_device_id: deviceId,
        source_device_name: deviceName,
        created_at: Date.now(),
      };
      const res = await pushClipboardEntry({
        text: optimistic.text,
        kind,
        source_device_id: deviceId,
        source_device_name: deviceName,
        is_sensitive: false,
      });
      if (res.blocked) {
        setFilterWarning(res.reason ?? "blocked");
        return { ok: false, blocked: true, reason: res.reason };
      }
      mergeEntries([res.entry ?? optimistic]);
      return { ok: true, blocked: false, entry: res.entry ?? optimistic };
    },
    [deviceId, deviceName, kidsMode, mergeEntries],
  );

  const copyEntry = useCallback(async (entry: ClipboardEntry) => {
    try {
      await navigator.clipboard?.writeText(entry.text);
      setLastCopiedId(entry.id);
      window.setTimeout(() => setLastCopiedId((cur) => (cur === entry.id ? null : cur)), 1500);
      return true;
    } catch {
      return false;
    }
  }, []);

  const removeEntry = useCallback(async (id: string) => {
    setEntries((prev) => prev.filter((item) => item.id !== id));
    await deleteClipboardEntry(id);
  }, []);

  const clearAll = useCallback(async () => {
    setEntries([]);
    await deleteClipboardEntry();
  }, []);

  return {
    entries,
    filterWarning,
    clearFilterWarning: () => setFilterWarning(null),
    lastCopiedId,
    refresh,
    pushText,
    copyEntry,
    removeEntry,
    clearAll,
  };
}
