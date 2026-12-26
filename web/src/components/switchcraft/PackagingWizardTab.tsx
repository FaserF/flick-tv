// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Copy, Download, Package, Sparkles } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  buildIntunewinPackage,
  downloadTextFile,
  generatePackagingScript,
  suggestWithOmniRoute,
  type IntunewinBuildResult,
  type PackagingFormat,
  type PackagingScriptResult,
  type SwitchCraftAnalyzeResult,
} from "../../lib/switchcraftApi";

const FORMATS: Array<{ id: PackagingFormat; label: string }> = [
  { id: "powershell", label: "PowerShell" },
  { id: "psadt_v4", label: "PSADT v4" },
  { id: "macos_sh", label: "macOS install.sh" },
  { id: "mobileconfig", label: ".mobileconfig" },
  { id: "wsb", label: "Sandbox .wsb" },
];

export interface PackagingWizardTabProps {
  disabled?: boolean;
  analysis?: SwitchCraftAnalyzeResult | null;
}

export function PackagingWizardTab({ disabled = false, analysis }: PackagingWizardTabProps) {
  const { t } = useI18n();
  const [appName, setAppName] = useState(analysis?.product_name ?? "");
  const [version, setVersion] = useState(analysis?.version ?? "1.0.0");
  const [installerFilename, setInstallerFilename] = useState(analysis?.filename ?? "");
  const [silentInstall, setSilentInstall] = useState(analysis?.silent_install ?? "");
  const [silentUninstall, setSilentUninstall] = useState(analysis?.silent_uninstall ?? "");
  const [detectionKey, setDetectionKey] = useState(analysis?.msi_product_code ?? "");
  const [format, setFormat] = useState<PackagingFormat>("powershell");
  const [script, setScript] = useState<PackagingScriptResult | null>(null);
  const [intunewin, setIntunewin] = useState<IntunewinBuildResult | null>(null);
  const [aiNote, setAiNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (!analysis) return;
    if (analysis.product_name) setAppName(analysis.product_name);
    if (analysis.version) setVersion(analysis.version);
    if (analysis.filename) setInstallerFilename(analysis.filename);
    if (analysis.silent_install) setSilentInstall(analysis.silent_install);
    if (analysis.silent_uninstall) setSilentUninstall(analysis.silent_uninstall);
    if (analysis.msi_product_code) setDetectionKey(analysis.msi_product_code);
  }, [analysis]);

  const handleGenerate = async () => {
    setBusy(true);
    setNotice(null);
    try {
      const res = await generatePackagingScript({
        app_name: appName || "App",
        version: version || "1.0.0",
        installer_filename: installerFilename || "installer.exe",
        silent_install: silentInstall,
        silent_uninstall: silentUninstall || undefined,
        detection_key: detectionKey || undefined,
        format,
      });
      setScript(res);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleBuildIntunewin = async () => {
    setBusy(true);
    setNotice(null);
    try {
      const res = await buildIntunewinPackage({
        app_name: appName || "App",
        version: version || "1.0.0",
        installer_filename: installerFilename || "installer.exe",
        silent_install: silentInstall,
        silent_uninstall: silentUninstall || undefined,
        detection_key: detectionKey || undefined,
      });
      setIntunewin(res);
      setNotice(t("switchcraft.intunewin_ready", { file: res.filename }));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleAiSuggest = async () => {
    setBusy(true);
    setNotice(null);
    try {
      const res = await suggestWithOmniRoute({
        app_name: appName || installerFilename || "App",
        installer_filename: installerFilename || "installer.exe",
        engine: analysis?.engine,
      });
      if (res.silent_install) setSilentInstall(res.silent_install);
      if (res.silent_uninstall) setSilentUninstall(res.silent_uninstall);
      if (res.detection_key) setDetectionKey(res.detection_key);
      setAiNote(res.rationale ?? t("common.action_done"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleCopy = async () => {
    if (!script?.content) return;
    try {
      await navigator.clipboard.writeText(script.content);
      setNotice(t("common.saved"));
    } catch {
      // Clipboard unavailable
    }
  };

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-3 rounded-2xl border border-border bg-surface/50 p-4 sm:grid-cols-2">
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.app_name")}</span>
          <input value={appName} onChange={(e) => setAppName(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.version")}</span>
          <input value={version} onChange={(e) => setVersion(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.installer_file")}</span>
          <input value={installerFilename} onChange={(e) => setInstallerFilename(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.detection_key")}</span>
          <input value={detectionKey} onChange={(e) => setDetectionKey(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.silent_install")}</span>
          <input value={silentInstall} onChange={(e) => setSilentInstall(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.silent_uninstall")}</span>
          <input value={silentUninstall} onChange={(e) => setSilentUninstall(e.target.value)} disabled={disabled} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
        </label>
      </div>

      <div className="flex flex-wrap gap-2">
        {FORMATS.map((f) => (
          <button
            key={f.id}
            type="button"
            aria-pressed={format === f.id}
            onClick={() => setFormat(f.id)}
            className={`rounded-xl px-3 py-1.5 text-xs font-medium transition ${
              format === f.id
                ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            {f.label}
          </button>
        ))}
      </div>

      <div className="flex flex-wrap gap-2">
        <button type="button" disabled={disabled || busy} onClick={() => void handleGenerate()} className="rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50">
          {t("switchcraft.preview_script")}
        </button>
        <button type="button" disabled={disabled || busy} onClick={() => void handleBuildIntunewin()} className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50">
          <Package className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.build_intunewin")}
        </button>
        <button type="button" disabled={disabled || busy} onClick={() => void handleAiSuggest()} className="inline-flex items-center gap-1.5 rounded-xl border border-violet-400/30 bg-violet-500/15 px-3.5 py-2 text-xs font-semibold text-violet-300 hover:bg-violet-500/25 disabled:opacity-50">
          <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.ai_suggest")}
        </button>
      </div>

      {aiNote && <p className="rounded-xl border border-violet-400/25 bg-violet-500/10 px-3 py-2 text-xs text-violet-200">{aiNote}</p>}
      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      {intunewin && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-400/30 bg-emerald-500/10 px-3 py-2 text-xs">
          <span className="font-mono text-ok">{intunewin.filename}</span>
          {intunewin.download_url && (
            <a href={intunewin.download_url} download={intunewin.filename} className="inline-flex items-center gap-1 rounded-lg bg-emerald-500 px-2.5 py-1 font-semibold text-on-accent">
              <Download className="h-3.5 w-3.5" aria-hidden="true" />
              {t("switchcraft.download")}
            </a>
          )}
        </div>
      )}

      {script && (
        <div className="rounded-2xl border border-border bg-bg/80 p-3 space-y-2">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="font-mono text-xs font-semibold text-text">{script.filename}</span>
            <div className="flex gap-1.5">
              <button type="button" onClick={() => void handleCopy()} className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs text-text hover:bg-surface-2">
                <Copy className="h-3 w-3" aria-hidden="true" />
                {t("common.copy")}
              </button>
              <button type="button" onClick={() => downloadTextFile(script.filename, script.content)} className="inline-flex items-center gap-1 rounded-lg bg-sky-500/20 px-2.5 py-1 text-xs font-medium text-accent-text hover:bg-sky-500/30">
                <Download className="h-3 w-3" aria-hidden="true" />
                {t("switchcraft.download")}
              </button>
            </div>
          </div>
          <pre className="max-h-80 overflow-auto rounded-xl bg-surface/60 p-3 font-mono text-[11px] text-text">{script.content}</pre>
        </div>
      )}
    </div>
  );
}
