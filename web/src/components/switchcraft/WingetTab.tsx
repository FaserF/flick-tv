// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { Download, FileCode2, Info, Search, X } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  downloadTextFile,
  fetchWingetPackageDetail,
  generateWingetManifest,
  searchWingetPackages,
  type WingetManifestBundle,
  type WingetPackage,
  type WingetPackageDetail,
} from "../../lib/switchcraftApi";

type ManifestTab = "installer" | "locale" | "version";

export function WingetTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<WingetPackage[]>([]);
  const [detail, setDetail] = useState<WingetPackageDetail | null>(null);
  const [pkgId, setPkgId] = useState("");
  const [name, setName] = useState("");
  const [version, setVersion] = useState("1.0.0");
  const [publisher, setPublisher] = useState("");
  const [installerUrl, setInstallerUrl] = useState("");
  const [sha256, setSha256] = useState("");
  const [manifest, setManifest] = useState<WingetManifestBundle | null>(null);
  const [activeFile, setActiveFile] = useState<ManifestTab>("installer");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!query.trim() || disabled) return;
    setBusy(true);
    setNotice(null);
    try {
      setResults(await searchWingetPackages(query));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleSelect = (pkg: WingetPackage) => {
    setPkgId(pkg.id);
    setName(pkg.name);
    setVersion(pkg.version);
    setPublisher(pkg.publisher ?? "");
  };

  const handleOpenDetail = async (pkg: WingetPackage) => {
    setBusy(true);
    setNotice(null);
    try {
      const full = await fetchWingetPackageDetail(pkg.id);
      setDetail(full);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleGenerate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!pkgId.trim() || !name.trim() || disabled) return;
    setBusy(true);
    setNotice(null);
    try {
      const bundle = await generateWingetManifest({
        package_identifier: pkgId.trim(),
        package_name: name.trim(),
        package_version: version.trim() || "1.0.0",
        publisher: publisher.trim() || undefined,
        installer_url: installerUrl.trim() || undefined,
        installer_sha256: sha256.trim() || undefined,
      });
      setManifest(bundle);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const currentContent = manifest
    ? activeFile === "installer"
      ? manifest.installer_yaml
      : activeFile === "locale"
        ? manifest.locale_yaml
        : manifest.version_yaml
    : "";

  const currentFilename = manifest
    ? activeFile === "installer"
      ? `${manifest.package_id}.installer.yaml`
      : activeFile === "locale"
        ? `${manifest.package_id}.locale.en-US.yaml`
        : `${manifest.package_id}.yaml`
    : "";

  const handleDownloadAll = () => {
    if (!manifest) return;
    for (const [fname, content] of Object.entries(manifest.files)) {
      downloadTextFile(fname, content, "text/yaml;charset=utf-8");
    }
  };

  return (
    <div className="space-y-4">
      <form onSubmit={(e) => void handleSearch(e)} className="flex flex-wrap gap-2">
        <input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          disabled={disabled}
          placeholder={t("switchcraft.winget_search_placeholder")}
          className="min-w-[200px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text"
        />
        <button type="submit" disabled={disabled || busy || !query.trim()} className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent disabled:opacity-50">
          <Search className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.search")}
        </button>
      </form>

      {results.length > 0 && (
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {results.map((pkg) => (
            <div key={pkg.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-surface/50 p-3">
              <button type="button" onClick={() => handleSelect(pkg)} className="min-w-0 flex-1 text-left">
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-xs font-semibold text-text">{pkg.name}</span>
                  <span className="font-mono text-[10px] text-text-muted">{pkg.version}</span>
                </div>
                <div className="truncate font-mono text-[10px] text-accent-text">{pkg.id}</div>
              </button>
              <button
                type="button"
                aria-label={`Details for ${pkg.id}`}
                onClick={() => void handleOpenDetail(pkg)}
                className="rounded-lg border border-border bg-bg/70 p-1.5 text-text-muted hover:text-text"
              >
                <Info className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
            </div>
          ))}
        </div>
      )}

      {detail && typeof document !== "undefined" && createPortal(
        <div role="dialog" aria-modal="true" aria-label={detail.name} className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <div className="w-full max-w-lg rounded-2xl border border-border bg-surface p-5 space-y-3 shadow-xl">
            <div className="flex items-start justify-between gap-2">
              <div>
                <h3 className="text-sm font-semibold text-text">{detail.name}</h3>
                <p className="font-mono text-[11px] text-accent-text">{detail.id} · v{detail.version}</p>
              </div>
              <button type="button" aria-label="Close" onClick={() => setDetail(null)} className="rounded-lg border border-border p-1 text-text-muted hover:text-text">
                <X className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
            {detail.description && <p className="text-xs text-text-muted">{detail.description}</p>}
            <dl className="grid grid-cols-2 gap-2 text-xs">
              {detail.publisher && <div><dt className="text-[10px] text-text-subtle">Publisher</dt><dd className="text-text">{detail.publisher}</dd></div>}
              {detail.license && <div><dt className="text-[10px] text-text-subtle">License</dt><dd className="text-text">{detail.license}</dd></div>}
              {detail.silent_switches && <div className="col-span-2"><dt className="text-[10px] text-text-subtle">Silent Switches</dt><dd className="font-mono text-text">{detail.silent_switches}</dd></div>}
            </dl>
            <div className="flex justify-end gap-2">
              <button type="button" onClick={() => { handleSelect(detail); setDetail(null); }} className="rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent">
                Use in Manifest
              </button>
            </div>
          </div>
        </div>,
        document.body,
      )}

      <form onSubmit={(e) => void handleGenerate(e)} className="rounded-2xl border border-border bg-surface/50 p-4 space-y-3">
        <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
          <FileCode2 className="h-4 w-4 text-accent-text" aria-hidden="true" />
          {t("switchcraft.winget_manifest_title")}
        </h3>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          <input value={pkgId} onChange={(e) => setPkgId(e.target.value)} disabled={disabled} placeholder="Publisher.AppName" className="rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
          <input value={name} onChange={(e) => setName(e.target.value)} disabled={disabled} placeholder={t("switchcraft.app_name")} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <input value={version} onChange={(e) => setVersion(e.target.value)} disabled={disabled} placeholder={t("switchcraft.version")} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <input value={publisher} onChange={(e) => setPublisher(e.target.value)} disabled={disabled} placeholder="Publisher" className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <input value={installerUrl} onChange={(e) => setInstallerUrl(e.target.value)} disabled={disabled} placeholder="https://example.invalid/setup.exe" className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <input value={sha256} onChange={(e) => setSha256(e.target.value)} disabled={disabled} placeholder="SHA-256" className="rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
        </div>
        <button type="submit" disabled={disabled || busy || !pkgId.trim() || !name.trim()} className="rounded-xl bg-emerald-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50">
          {t("switchcraft.winget_generate")}
        </button>
      </form>

      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      {manifest && (
        <div className="rounded-2xl border border-border bg-bg/80 p-3 space-y-2">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex gap-1.5">
              {(["installer", "locale", "version"] as const).map((tab) => (
                <button
                  key={tab}
                  type="button"
                  aria-pressed={activeFile === tab}
                  onClick={() => setActiveFile(tab)}
                  className={`rounded-lg px-2.5 py-1 text-xs font-medium ${activeFile === tab ? "bg-sky-500/20 text-accent-text" : "border border-border text-text-muted"}`}
                >
                  {tab}.yaml
                </button>
              ))}
            </div>
            <div className="flex gap-1.5">
              <button type="button" onClick={() => downloadTextFile(currentFilename, currentContent, "text/yaml;charset=utf-8")} className="inline-flex items-center gap-1 rounded-lg bg-sky-500/20 px-2.5 py-1 text-xs font-medium text-accent-text">
                <Download className="h-3 w-3" aria-hidden="true" />
                {t("switchcraft.download")}
              </button>
              <button type="button" onClick={handleDownloadAll} className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs text-text hover:bg-surface-2">
                <Download className="h-3 w-3" aria-hidden="true" />
                All 3
              </button>
            </div>
          </div>
          <pre className="max-h-72 overflow-auto rounded-xl bg-surface/60 p-3 font-mono text-[11px] text-text">{currentContent}</pre>
        </div>
      )}
    </div>
  );
}
