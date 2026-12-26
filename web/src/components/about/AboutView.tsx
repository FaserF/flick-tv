// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import {
  BookOpen,
  Calendar,
  Code2,
  Cpu,
  Disc3,
  ExternalLink,
  GitBranch,
  HardDrive,
  History,
  Layers,
  MessageSquare,
  Monitor,
  Puzzle,
  Server,
  Shield,
  Smartphone,
  X,
} from "lucide-react";
import rawStats from "../../assets/project_stats.json";
import rawContributors from "../../assets/contributors.json";
import rawDependencies from "../../assets/dependencies.json";
import { APP_IDENTITY } from "../../config/appIdentity";
import { apiJson } from "../../lib/api";
import { fetchAggregatedChangelog, type AggregatedChangelogResponse } from "../../lib/ecosystemApi";
import type { AppRouteId } from "../../lib/routeResolver";
import { UpdateChangelogSheet } from "../UpdateChangelogSheet";
import {
  AboutStatsAndDeps,
  type ContributorEntry,
  type DependencyEntry,
  type ProjectStatsData,
} from "./AboutStatsAndDeps";

export interface SystemInfoPayload {
  ok: boolean;
  service: string;
  app_name: string;
  repo_slug: string;
  hub_version: string;
  commit_id: string;
  uptime_seconds: number;
  runtime: { python: string; fastapi: string; pydantic: string; uvicorn: string; aiohttp?: string };
  platform: { os: string; release: string; arch: string };
  features: Record<string, boolean>;
  enabled_subapps: string[];
  plugins: { installed_count: number; private_loaded_count: number };
  storage: {
    db_backend: string;
    cache_max_mb: number;
    data_dir_ready: boolean;
    disk_total_mb: number | null;
    disk_free_mb: number | null;
    disk_used_pct: number | null;
  };
  capabilities: { cdp_connected: boolean; novnc_enabled: boolean; active_group_sessions: number };
}

const statsData = rawStats as ProjectStatsData;
const contributorsData = (Array.isArray(rawContributors) ? rawContributors : []) as ContributorEntry[];
const dependenciesData = (Array.isArray(rawDependencies) ? rawDependencies : []) as DependencyEntry[];

function formatUptime(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds));
  const d = Math.floor(s / 86400);
  const h = Math.floor((s % 86400) / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (d > 0) return `${d}d ${h}h ${m}m`;
  if (h > 0) return `${h}h ${m}m`;
  if (m > 0) return `${m}m ${s % 60}s`;
  return `${s}s`;
}

function formatBuildDate(iso?: string): string {
  if (!iso) return "Unknown";
  const dt = new Date(iso);
  if (Number.isNaN(dt.getTime())) return iso;
  return dt.toLocaleDateString("en-US", { year: "numeric", month: "short", day: "numeric" });
}

export function AboutView({ onNavigate }: { onNavigate?: (route: AppRouteId) => void }) {
  const [sysInfo, setSysInfo] = useState<SystemInfoPayload | null>(null);
  const [sysError, setSysError] = useState<string | null>(null);
  const [loadingSys, setLoadingSys] = useState(true);
  const [changelogOpen, setChangelogOpen] = useState(false);
  const [changelogData, setChangelogData] = useState<AggregatedChangelogResponse | null>(null);

  useEffect(() => {
    let active = true;
    apiJson<SystemInfoPayload>("/api/v1/system/info")
      .then((data) => {
        if (active) {
          setSysInfo(data);
          setSysError(null);
        }
      })
      .catch(() => {
        if (active) setSysError("Live runtime telemetry requires an active hub session.");
      })
      .finally(() => {
        if (active) setLoadingSys(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const openChangelog = () => {
    setChangelogOpen(true);
    if (!changelogData) {
      void fetchAggregatedChangelog("0.0.0", version, "stable")
        .then(setChangelogData)
        .catch(() => setChangelogData(null));
    }
  };

  const repoSlug = sysInfo?.repo_slug || APP_IDENTITY.repoSlug;
  const githubUrl = `https://github.com/${repoSlug}`;
  const version = sysInfo?.hub_version || (statsData.version && statsData.version !== "unknown" ? statsData.version : "0.8.0");
  const commitId =
    sysInfo?.commit_id && sysInfo.commit_id !== "unknown"
      ? sysInfo.commit_id
      : statsData.commit_id && statsData.commit_id !== "unknown"
        ? statsData.commit_id
        : "";
  const docsUrl = `https://faserf.github.io/${repoSlug.split("/")[1] || "smarthome-launcher"}/`;
  const origin = typeof window !== "undefined" ? window.location.origin : "";

  const platforms = [
    { label: "Android TV & Phone", detail: "Kotlin Compose launcher & companion", Icon: Smartphone },
    { label: "Desktop + OmniDesk", detail: "JVM Compose desktop & WinRT sidecar", Icon: Monitor },
    { label: "Python Hub", detail: "FastAPI Media Hub & Hermes gateway", Icon: Server },
    { label: "Web Mini-OS", detail: "React 19 PWA & HA Ingress shell", Icon: Layers },
    { label: "Plugin Store", detail: "Sandboxed JS/WASM & synced extensions", Icon: Puzzle },
  ];

  const techLinks = [
    { label: "Documentation", desc: "Guides & architecture", href: docsUrl, Icon: BookOpen },
    { label: "OpenAPI Swagger", desc: "Interactive API explorer", href: `${origin}/docs`, Icon: Code2 },
    { label: "ReDoc API Spec", desc: "Schema reference", href: `${origin}/redoc`, Icon: Code2 },
    { label: "GitHub Source", desc: repoSlug, href: githubUrl, Icon: GitBranch },
  ];

  return (
    <div className="mx-auto max-w-5xl space-y-6 pb-8">
      <header className="flex flex-col items-center space-y-3 text-center">
        <div className="grid h-16 w-16 place-items-center rounded-3xl border border-border bg-accent/15 text-accent-text shadow-sm">
          <Disc3 className="h-8 w-8" aria-hidden="true" />
        </div>
        <div>
          <h1 className="text-3xl font-bold tracking-tight text-text">{APP_IDENTITY.displayName}</h1>
          <p className="mt-1 text-xs uppercase tracking-[0.18em] text-text-muted">{APP_IDENTITY.subtitle}</p>
        </div>
        <div className="flex flex-wrap items-center justify-center gap-2">
          <button
            type="button"
            onClick={openChangelog}
            className="inline-flex items-center gap-1.5 rounded-full border border-accent/30 bg-accent/10 px-3 py-1 text-[11px] font-semibold text-accent-text hover:bg-accent/20"
          >
            <History className="h-3 w-3" aria-hidden="true" />
            Version {version}
          </button>
          {commitId && (
            <a
              href={`${githubUrl}/commit/${commitId}`}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface px-3 py-1 font-mono text-[11px] text-text-muted hover:text-text"
              title="View commit on GitHub"
            >
              <GitBranch className="h-3 w-3" aria-hidden="true" />
              {commitId}
            </a>
          )}
          {statsData.generated_at && (
            <span className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface px-3 py-1 text-[11px] text-text-muted">
              <Calendar className="h-3 w-3" aria-hidden="true" />
              Build: {formatBuildDate(statsData.generated_at)}
            </span>
          )}
        </div>
      </header>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <section className="rounded-2xl border border-border bg-surface p-4 space-y-3">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Layers className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Architecture & Multi-Platform Overview
          </h2>
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {platforms.map(({ label, detail, Icon }) => (
              <div key={label} className="rounded-xl border border-border bg-bg/60 p-2.5">
                <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
                  <Icon className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                  {label}
                </div>
                <p className="mt-0.5 text-[11px] text-text-muted">{detail}</p>
              </div>
            ))}
          </div>
        </section>

        <section className="rounded-2xl border border-border bg-surface p-4 space-y-3">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Shield className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Heritage & License
          </h2>
          <p className="text-xs leading-relaxed text-text-muted">
            {APP_IDENTITY.displayName} unifies Smart Home control, Media Hub streaming, Hermes AI workflows,
            and cross-device continuity across Android TV/Phone, Desktop, and Web PWA — succeeding the archived
            Jarvis launcher stack with upstream roots in Flick TV.
          </p>
          <div className="flex flex-wrap gap-2 text-[11px]">
            <span className="rounded-full border border-border bg-bg/60 px-2.5 py-1 font-medium text-text">GPL-3.0-only</span>
            <span className="rounded-full border border-border bg-bg/60 px-2.5 py-1 text-text-muted">Flick TV upstream (MIT)</span>
            {onNavigate && (
              <button
                type="button"
                onClick={() => onNavigate("plugins")}
                className="rounded-full border border-accent/30 bg-accent/10 px-2.5 py-1 font-medium text-accent-text hover:bg-accent/20"
              >
                Manage Plugins
              </button>
            )}
          </div>
        </section>
      </div>

      <section aria-label="Technical Resources" className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
        {techLinks.map(({ label, desc, href, Icon }) => (
          <a
            key={label}
            href={href}
            target="_blank"
            rel="noopener noreferrer"
            className="flex items-start justify-between gap-2 rounded-2xl border border-border bg-surface p-3.5 transition hover:border-accent/40"
          >
            <div>
              <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
                <Icon className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                {label}
              </div>
              <p className="mt-1 text-[11px] text-text-muted">{desc}</p>
            </div>
            <ExternalLink className="h-3.5 w-3.5 shrink-0 text-text-muted" aria-hidden="true" />
          </a>
        ))}
      </section>

      <section aria-label="Live System Environment" className="rounded-2xl border border-border bg-surface p-4 space-y-3">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Cpu className="h-4 w-4 text-accent-text" aria-hidden="true" />
          Live System Environment
        </h2>
        {loadingSys ? (
          <p className="text-xs text-text-muted">Loading runtime telemetry…</p>
        ) : sysInfo ? (
          <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
            <div className="rounded-xl border border-border bg-bg/60 p-3 space-y-1 text-xs">
              <div className="font-semibold text-text">Runtime Stack</div>
              <div className="text-text-muted">Python: <span className="font-mono text-text">{sysInfo.runtime.python}</span></div>
              <div className="text-text-muted">FastAPI: <span className="font-mono text-text">{sysInfo.runtime.fastapi}</span></div>
              <div className="text-text-muted">Pydantic: <span className="font-mono text-text">{sysInfo.runtime.pydantic}</span></div>
              <div className="text-text-muted">Uvicorn: <span className="font-mono text-text">{sysInfo.runtime.uvicorn}</span></div>
            </div>
            <div className="rounded-xl border border-border bg-bg/60 p-3 space-y-1 text-xs">
              <div className="font-semibold text-text">Platform & Uptime</div>
              <div className="text-text-muted">OS: <span className="font-mono text-text">{sysInfo.platform.os}</span></div>
              <div className="text-text-muted">Arch: <span className="font-mono text-text">{sysInfo.platform.arch}</span></div>
              <div className="text-text-muted">Uptime: <span className="font-mono text-text">{formatUptime(sysInfo.uptime_seconds)}</span></div>
              <div className="text-text-muted">Sub-apps: <span className="font-mono text-text">{sysInfo.enabled_subapps.length} enabled</span></div>
            </div>
            <div className="rounded-xl border border-border bg-bg/60 p-3 space-y-1 text-xs">
              <div className="flex items-center gap-1.5 font-semibold text-text">
                <HardDrive className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                Storage & Plugins
              </div>
              <div className="text-text-muted">DB Backend: <span className="font-mono text-text">{sysInfo.storage.db_backend}</span></div>
              <div className="text-text-muted">
                Disk Free:{" "}
                <span className="font-mono text-text">
                  {sysInfo.storage.disk_free_mb !== null ? `${Math.round(sysInfo.storage.disk_free_mb / 1024)} GB` : "—"}
                </span>
              </div>
              <div className="text-text-muted">Plugins: <span className="font-mono text-text">{sysInfo.plugins.installed_count} installed</span></div>
              <div className="text-text-muted">Cache Limit: <span className="font-mono text-text">{sysInfo.storage.cache_max_mb} MB</span></div>
            </div>
          </div>
        ) : (
          <p className="text-xs text-text-muted">{sysError ?? "Runtime telemetry unavailable."}</p>
        )}
      </section>

      <AboutStatsAndDeps stats={statsData} contributors={contributorsData} dependencies={dependenciesData} />

      <footer className="rounded-2xl border border-border bg-surface p-4 flex flex-wrap items-center justify-between gap-3 text-xs text-text-muted">
        <div className="flex flex-wrap items-center gap-3">
          <a href={`${githubUrl}/issues`} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 hover:text-text">
            <MessageSquare className="h-3.5 w-3.5" aria-hidden="true" />
            GitHub Issues
          </a>
          <a href={`${githubUrl}/discussions`} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 hover:text-text">
            <MessageSquare className="h-3.5 w-3.5" aria-hidden="true" />
            Discussions
          </a>
          <a href={`${githubUrl}/blob/main/LICENSE`} target="_blank" rel="noopener noreferrer" className="hover:text-text">
            GPL-3.0 License
          </a>
          <a href={`${githubUrl}/blob/main/THIRD_PARTY_NOTICES.md`} target="_blank" rel="noopener noreferrer" className="hover:text-text">
            Third-Party Notices
          </a>
        </div>
        <span>Built by @FaserF & contributors</span>
      </footer>

      {changelogOpen &&
        typeof document !== "undefined" &&
        createPortal(
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-label={`Changelog v${version}`}>
            <div className="w-full max-w-lg rounded-2xl border border-border bg-surface p-4 shadow-2xl space-y-3">
              <div className="flex items-center justify-between gap-2">
                <h2 className="text-sm font-semibold text-text">Release Notes · v{version}</h2>
                <button
                  type="button"
                  aria-label="Close changelog"
                  onClick={() => setChangelogOpen(false)}
                  className="rounded-lg p-1 text-text-muted hover:text-text"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <UpdateChangelogSheet
                aggregated={changelogData}
                markdown={changelogData ? undefined : `Version ${version} (${commitId || "local build"})\n\n- View full release history on GitHub Releases.`}
                releaseUrl={`${githubUrl}/releases`}
              />
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
}
