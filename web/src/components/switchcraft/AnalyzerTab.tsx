// SPDX-License-Identifier: GPL-3.0-only
import { useRef, useState } from "react";
import { Copy, FileUp, ShieldAlert, ShieldCheck, X } from "lucide-react";
import { useI18n } from "../../i18n";
import { analyzeInstaller, type SwitchCraftAnalyzeResult } from "../../lib/switchcraftApi";

export interface AnalyzerTabProps {
  disabled?: boolean;
  result: SwitchCraftAnalyzeResult | null;
  onAnalyzed: (res: SwitchCraftAnalyzeResult | null) => void;
}

function parseOsvInput(raw: string): Array<{ name: string; version: string }> | undefined {
  const items = raw
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean)
    .map((part) => {
      const idx = part.lastIndexOf("@");
      if (idx <= 0) return null;
      return { name: part.slice(0, idx).trim(), version: part.slice(idx + 1).trim() };
    })
    .filter((p): p is { name: string; version: string } => Boolean(p && p.name && p.version));
  return items.length > 0 ? items : undefined;
}

export function AnalyzerTab({ disabled = false, result, onAnalyzed }: AnalyzerTabProps) {
  const { t } = useI18n();
  const inputRef = useRef<HTMLInputElement | null>(null);
  const [dragging, setDragging] = useState(false);
  const [checkVt, setCheckVt] = useState(false);
  const [checkOsv, setCheckOsv] = useState(false);
  const [osvInput, setOsvInput] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  const handleFile = async (file: File | undefined) => {
    if (!file || disabled) return;
    setBusy(true);
    setError(null);
    try {
      const analyzed = await analyzeInstaller(file, {
        check_vt: checkVt,
        osv_packages: checkOsv ? parseOsvInput(osvInput) ?? osvInput.trim() : undefined,
      });
      onAnalyzed(analyzed);
    } catch {
      setError(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleClear = () => {
    onAnalyzed(null);
    setError(null);
    setCheckVt(false);
    setCheckOsv(false);
    setOsvInput("");
    setCopied(false);
    if (inputRef.current) inputRef.current.value = "";
  };

  const handleCopyHash = async () => {
    if (!result?.sha256) return;
    try {
      await navigator.clipboard.writeText(result.sha256);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard unavailable in restricted contexts
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-4 rounded-2xl border border-border bg-surface/40 px-4 py-3 text-xs text-text">
        <label className="inline-flex items-center gap-2 cursor-pointer">
          <input
            type="checkbox"
            checked={checkOsv}
            disabled={disabled || busy}
            onChange={(e) => setCheckOsv(e.target.checked)}
            className="rounded border-border"
          />
          <span>OSV Vulnerability Check</span>
        </label>
        <label className="inline-flex items-center gap-2 cursor-pointer">
          <input
            type="checkbox"
            checked={checkVt}
            disabled={disabled || busy}
            onChange={(e) => setCheckVt(e.target.checked)}
            className="rounded border-border"
          />
          <span>VirusTotal Hash Check</span>
        </label>
        {checkOsv && (
          <input
            value={osvInput}
            onChange={(e) => setOsvInput(e.target.value)}
            disabled={disabled || busy}
            placeholder="OSV packages (e.g. openssl@3.0.12, zlib@1.2.13)"
            className="min-w-[240px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 font-mono text-[11px] text-text"
          />
        )}
        <button
          type="button"
          disabled={disabled || busy}
          onClick={handleClear}
          className="ml-auto inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text-muted hover:text-text disabled:opacity-50"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
          Clear
        </button>
      </div>

      <div
        onDragOver={(e) => {
          e.preventDefault();
          if (!disabled) setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={(e) => {
          e.preventDefault();
          setDragging(false);
          void handleFile(e.dataTransfer.files?.[0]);
        }}
        className={`flex flex-col items-center justify-center gap-3 rounded-2xl border border-dashed p-8 text-center transition ${
          dragging ? "border-sky-400 bg-sky-500/10" : "border-border bg-surface/40"
        } ${disabled ? "opacity-60" : ""}`}
      >
        <FileUp className="h-8 w-8 text-accent-text" aria-hidden="true" />
        <div>
          <p className="text-sm font-semibold text-text">{t("switchcraft.analyzer_drop_title")}</p>
          <p className="text-xs text-text-muted">{t("switchcraft.analyzer_drop_hint")}</p>
        </div>
        <input
          ref={inputRef}
          type="file"
          disabled={disabled || busy}
          accept=".exe,.msi,.msix,.pkg,.dmg,.zip"
          aria-label={t("switchcraft.analyzer_pick_file")}
          onChange={(e) => void handleFile(e.target.files?.[0])}
          className="sr-only"
        />
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => inputRef.current?.click()}
          className="rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
        >
          {busy ? t("common.loading") : t("switchcraft.analyzer_pick_file")}
        </button>
      </div>

      {error && <p className="text-xs text-err">{error}</p>}

      {result && (
        <div className="rounded-2xl border border-border bg-surface/50 p-4 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h3 className="text-sm font-semibold text-text">{result.filename}</h3>
              {result.product_name && (
                <p className="text-xs text-text-muted">
                  {result.product_name} {result.version ? `· v${result.version}` : ""}
                </p>
              )}
            </div>
            <span className="rounded bg-sky-500/15 px-2 py-0.5 font-mono text-xs font-semibold text-accent-text">
              {result.engine}
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2">
            <span className="text-[10px] font-semibold uppercase text-text-subtle">SHA-256</span>
            <code className="min-w-0 flex-1 truncate font-mono text-[11px] text-text">{result.sha256}</code>
            <button
              type="button"
              onClick={() => void handleCopyHash()}
              className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text hover:bg-surface-2"
            >
              <Copy className="h-3 w-3" aria-hidden="true" />
              {copied ? t("common.saved") : t("common.copy")}
            </button>
          </div>

          <dl className="grid grid-cols-1 gap-2 sm:grid-cols-2 text-xs">
            {result.silent_install && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">{t("switchcraft.silent_install")}</dt>
                <dd className="mt-0.5 font-mono text-text">{result.silent_install}</dd>
              </div>
            )}
            {result.silent_uninstall && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">{t("switchcraft.silent_uninstall")}</dt>
                <dd className="mt-0.5 font-mono text-text">{result.silent_uninstall}</dd>
              </div>
            )}
            {result.msi_product_code && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">MSI ProductCode</dt>
                <dd className="mt-0.5 font-mono text-text">{result.msi_product_code}</dd>
              </div>
            )}
            {result.msix_package_family && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">MSIX PackageFamily</dt>
                <dd className="mt-0.5 font-mono text-text">{result.msix_package_family}</dd>
              </div>
            )}
            {result.macos_bundle_id && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">macOS Bundle ID</dt>
                <dd className="mt-0.5 font-mono text-text">{result.macos_bundle_id}</dd>
              </div>
            )}
            {result.macos_pkg_id && (
              <div className="rounded-xl border border-border bg-bg/50 p-2.5">
                <dt className="text-[10px] uppercase text-text-subtle">macOS PKG ID</dt>
                <dd className="mt-0.5 font-mono text-text">{result.macos_pkg_id}</dd>
              </div>
            )}
          </dl>

          <div className="flex flex-wrap gap-2">
            {result.osv_status && (
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium ${
                  (result.osv_vulns ?? 0) > 0
                    ? "bg-rose-500/15 text-err ring-1 ring-rose-400/30"
                    : "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30"
                }`}
              >
                {(result.osv_vulns ?? 0) > 0 ? (
                  <ShieldAlert className="h-3.5 w-3.5" aria-hidden="true" />
                ) : (
                  <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" />
                )}
                OSV: {result.osv_status}
                {typeof result.osv_vulns === "number" ? ` (${result.osv_vulns})` : ""}
              </span>
            )}
            {result.vt_status && (
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium ${
                  (result.vt_detections ?? 0) > 0
                    ? "bg-amber-500/15 text-warn ring-1 ring-amber-400/30"
                    : "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30"
                }`}
              >
                VT: {result.vt_status}
                {typeof result.vt_detections === "number" ? ` (${result.vt_detections})` : ""}
              </span>
            )}
          </div>

          {result.notes && result.notes.length > 0 && (
            <ul className="list-disc pl-5 text-xs text-text-muted space-y-0.5">
              {result.notes.map((n, idx) => (
                <li key={idx}>{n}</li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}
