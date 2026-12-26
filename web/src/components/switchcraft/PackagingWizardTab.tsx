// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Copy, Download, Package, Sparkles, Upload } from "lucide-react";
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
  const intuneFileRef = useRef<HTMLInputElement | null>(null);
  const [appName, setAppName] = useState(analysis?.product_name ?? "");
  const [version, setVersion] = useState(analysis?.version ?? "1.0.0");
  const [installerFilename, setInstallerFilename] = useState(analysis?.filename ?? "");
  const [silentInstall, setSilentInstall] = useState(analysis?.silent_install ?? "");
  const [silentUninstall, setSilentUninstall] = useState(analysis?.silent_uninstall ?? "");
  const [detectionKey, setDetectionKey] = useState(analysis?.msi_product_code ?? "");
  const [appVendor, setAppVendor] = useState("");
  const [appArch, setAppArch] = useState("x64");
  const [bundleId, setBundleId] = useState(analysis?.macos_bundle_id ?? "");
  const [minOsVersion, setMinOsVersion] = useState("13.0");
  const [payloadType, setPayloadType] = useState("com.apple.security.firewall");
  const [mappedHostFolder, setMappedHostFolder] = useState("C:\\Packages");
  const [mappedSandboxFolder, setMappedSandboxFolder] = useState("%USERPROFILE%\\Desktop\\Packages");
  const [wsbReadOnly, setWsbReadOnly] = useState(true);
  const [wsbNetworking, setWsbNetworking] = useState(false);
  const [intuneFile, setIntuneFile] = useState<File | null>(null);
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
    if (analysis.macos_bundle_id) setBundleId(analysis.macos_bundle_id);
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
        app_vendor: appVendor || undefined,
        app_arch: appArch || undefined,
        bundle_id: bundleId || undefined,
        min_os_version: minOsVersion || undefined,
        payload_type: payloadType || undefined,
        mapped_folders: mappedHostFolder.trim()
          ? [{ host_folder: mappedHostFolder.trim(), sandbox_folder: mappedSandboxFolder.trim() || undefined, read_only: wsbReadOnly }]
          : [],
        read_only: wsbReadOnly,
        networking: wsbNetworking,
      });
      setScript(res);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleBuildIntunewin = async () => {
    if (!intuneFile) {
      setNotice("Select an installer file to build .intunewin.");
      return;
    }
    setBusy(true);
    setNotice(null);
    try {
      const res = await buildIntunewinPackage(intuneFile, {
        setup_file: installerFilename || intuneFile.name,
        package_name: appName || undefined,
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
      setAiNote(res.rationale ?? res.suggestion ?? t("common.action_done"));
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

  const inputCls = "w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text";
  const isMac = format === "macos_sh" || format === "mobileconfig";

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-3 rounded-2xl border border-border bg-surface/50 p-4 sm:grid-cols-2">
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.app_name")}</span>
          <input value={appName} onChange={(e) => setAppName(e.target.value)} disabled={disabled} className={inputCls} />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.version")}</span>
          <input value={version} onChange={(e) => setVersion(e.target.value)} disabled={disabled} className={inputCls} />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.installer_file")}</span>
          <input value={installerFilename} onChange={(e) => setInstallerFilename(e.target.value)} disabled={disabled} className={inputCls} />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.detection_key")}</span>
          <input value={detectionKey} onChange={(e) => setDetectionKey(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.silent_install")}</span>
          <input value={silentInstall} onChange={(e) => setSilentInstall(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
        </label>
        <label className="space-y-1 text-xs text-text-muted">
          <span>{t("switchcraft.silent_uninstall")}</span>
          <input value={silentUninstall} onChange={(e) => setSilentUninstall(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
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

      {format === "psadt_v4" && (
        <div className="grid grid-cols-1 gap-3 rounded-2xl border border-border bg-surface/40 p-3 sm:grid-cols-2">
          <label className="space-y-1 text-xs text-text-muted">
            <span>Vendor (app_vendor)</span>
            <input value={appVendor} onChange={(e) => setAppVendor(e.target.value)} disabled={disabled} placeholder="Contoso" className={inputCls} />
          </label>
          <label className="space-y-1 text-xs text-text-muted">
            <span>Architecture (app_arch)</span>
            <select value={appArch} onChange={(e) => setAppArch(e.target.value)} disabled={disabled} className={inputCls}>
              <option value="x64">x64</option>
              <option value="x86">x86</option>
              <option value="arm64">arm64</option>
              <option value="any">any</option>
            </select>
          </label>
        </div>
      )}

      {isMac && (
        <div className="grid grid-cols-1 gap-3 rounded-2xl border border-border bg-surface/40 p-3 sm:grid-cols-3">
          <label className="space-y-1 text-xs text-text-muted">
            <span>Bundle ID (bundle_id)</span>
            <input value={bundleId} onChange={(e) => setBundleId(e.target.value)} disabled={disabled} placeholder="com.example.app" className={`${inputCls} font-mono`} />
          </label>
          <label className="space-y-1 text-xs text-text-muted">
            <span>Min macOS (min_os_version)</span>
            <input value={minOsVersion} onChange={(e) => setMinOsVersion(e.target.value)} disabled={disabled} placeholder="13.0" className={inputCls} />
          </label>
          <label className="space-y-1 text-xs text-text-muted">
            <span>Payload Type (payload_type)</span>
            <input value={payloadType} onChange={(e) => setPayloadType(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
          </label>
        </div>
      )}

      {format === "wsb" && (
        <div className="space-y-2 rounded-2xl border border-border bg-surface/40 p-3">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <label className="space-y-1 text-xs text-text-muted">
              <span>Host Folder (mapped_folders)</span>
              <input value={mappedHostFolder} onChange={(e) => setMappedHostFolder(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
            </label>
            <label className="space-y-1 text-xs text-text-muted">
              <span>Sandbox Folder</span>
              <input value={mappedSandboxFolder} onChange={(e) => setMappedSandboxFolder(e.target.value)} disabled={disabled} className={`${inputCls} font-mono`} />
            </label>
          </div>
          <div className="flex flex-wrap gap-4 text-xs text-text">
            <label className="inline-flex items-center gap-2">
              <input type="checkbox" checked={wsbReadOnly} disabled={disabled} onChange={(e) => setWsbReadOnly(e.target.checked)} />
              <span>Read-only (read_only)</span>
            </label>
            <label className="inline-flex items-center gap-2">
              <input type="checkbox" checked={wsbNetworking} disabled={disabled} onChange={(e) => setWsbNetworking(e.target.checked)} />
              <span>Enable Networking (networking)</span>
            </label>
          </div>
        </div>
      )}

      <div
        onDragOver={(e) => { e.preventDefault(); }}
        onDragLeave={(e) => { e.preventDefault(); }}
        onDrop={(e) => {
          e.preventDefault();
          const dropped = e.dataTransfer.files?.[0];
          if (dropped && !disabled && !busy) setIntuneFile(dropped);
        }}
        className="flex flex-wrap items-center gap-2 rounded-2xl border border-dashed border-border bg-surface/40 p-3 text-xs"
      >
        <input
          ref={intuneFileRef}
          type="file"
          aria-label="Select installer for .intunewin"
          disabled={disabled || busy}
          onChange={(e) => setIntuneFile(e.target.files?.[0] ?? null)}
          className="sr-only"
        />
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => intuneFileRef.current?.click()}
          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-2 text-text hover:bg-surface-2 disabled:opacity-50"
        >
          <Upload className="h-3.5 w-3.5" aria-hidden="true" />
          {intuneFile ? intuneFile.name : "Pick .intunewin Installer"}
        </button>
        <button type="button" disabled={disabled || busy} onClick={() => void handleGenerate()} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50">
          {t("switchcraft.preview_script")}
        </button>
        <button type="button" disabled={disabled || busy} onClick={() => void handleBuildIntunewin()} className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-3.5 py-2 font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50">
          <Package className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.build_intunewin")}
        </button>
        <button type="button" disabled={disabled || busy} onClick={() => void handleAiSuggest()} className="inline-flex items-center gap-1.5 rounded-xl border border-violet-400/30 bg-violet-500/15 px-3.5 py-2 font-semibold text-violet-300 hover:bg-violet-500/25 disabled:opacity-50">
          <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.ai_suggest")}
        </button>
      </div>

      {aiNote && <p className="rounded-xl border border-violet-400/25 bg-violet-500/10 px-3 py-2 text-xs text-violet-200">{aiNote}</p>}
      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      {intunewin && (
        <div className="space-y-2 rounded-xl border border-emerald-400/30 bg-emerald-500/10 p-3 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <span className="font-mono font-semibold text-ok">{intunewin.filename}</span>
              {typeof intunewin.size_bytes === "number" && <span className="ml-2 text-text-muted">({intunewin.size_bytes} B)</span>}
              {intunewin.artifact_id && <span className="ml-2 font-mono text-[10px] text-text-muted">#{intunewin.artifact_id}</span>}
            </div>
            {intunewin.download_url && (
              <a href={intunewin.download_url} download={intunewin.filename} className="inline-flex items-center gap-1 rounded-lg bg-emerald-500 px-2.5 py-1 font-semibold text-on-accent">
                <Download className="h-3.5 w-3.5" aria-hidden="true" />
                {t("switchcraft.download")}
              </a>
            )}
          </div>
          {intunewin.detection_xml && (
            <pre className="max-h-32 overflow-auto rounded-lg bg-bg/70 p-2 font-mono text-[10px] text-text">{intunewin.detection_xml}</pre>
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
          {script.files && Object.keys(script.files).length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {Object.entries(script.files).map(([fname, fbody]) => (
                <button key={fname} type="button" onClick={() => downloadTextFile(fname, fbody)} className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface/60 px-2 py-1 font-mono text-[10px] text-text hover:bg-surface-2">
                  <Download className="h-3 w-3" aria-hidden="true" />
                  {fname}
                </button>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
