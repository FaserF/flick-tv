// SPDX-License-Identifier: GPL-3.0-only
import { useMemo, useState } from "react";
import { ArrowUpDown, BarChart3, Box, ChevronDown, ChevronRight, ExternalLink, RefreshCw, TestTube2, Users } from "lucide-react";

export interface StatsBucket {
  files: number;
  lines: number;
}

export interface StatsAreaBucket extends StatsBucket {
  subareas?: Record<string, StatsBucket>;
}

export interface TestAreaBucket {
  files: number;
  tests?: number;
  cases?: number;
}

export interface ProjectStatsData {
  repo?: string;
  version?: string;
  commit_id?: string;
  commit_count?: number;
  generated_at?: string;
  code?: {
    by_group?: Record<string, StatsBucket>;
    backend?: StatsAreaBucket;
    frontend?: StatsAreaBucket;
    other?: StatsAreaBucket;
    total?: StatsBucket;
  };
  tests?: {
    files?: number;
    cases?: number;
    backend?: TestAreaBucket;
    frontend?: TestAreaBucket;
    total?: TestAreaBucket;
  };
}

export interface ContributorEntry {
  username: string;
  name?: string;
  commit_count: number;
  last_commit_date?: string;
  profile_url?: string;
  is_bot?: boolean;
}

export interface DependencyEntry {
  name: string;
  category: string;
  version: string;
  source: string;
}

interface DepUpdateState {
  loading?: boolean;
  error?: boolean;
  latestVersion?: string;
  isLatest?: boolean;
}

type SortKey = "name" | "category" | "version" | "source" | "latestVersion" | "status";

const formatNum = (n?: number) => (typeof n === "number" ? n.toLocaleString("en-US") : "0");

function parseSemver(ver: string): number[] {
  const cleaned = ver.replace(/^v/i, "").split("-")[0] ?? "";
  const parts = cleaned.split(".").map((p) => Number.parseInt(p, 10) || 0);
  while (parts.length < 3) parts.push(0);
  return parts;
}

function isNewerVersion(latest: string, current: string): boolean {
  if (!latest) return false;
  if (!current || current === "unknown") return true;
  const a = parseSemver(latest);
  const b = parseSemver(current);
  for (let i = 0; i < 3; i += 1) {
    if (a[i] > b[i]) return true;
    if (a[i] < b[i]) return false;
  }
  return latest !== current;
}

function dependencyUrl(dep: DependencyEntry): string {
  const clean = dep.name.split("[")[0] ?? dep.name;
  if (dep.source === "pypi") return `https://pypi.org/project/${encodeURIComponent(clean.toLowerCase())}/`;
  if (dep.source === "github") return "https://github.com/FaserF/repo-template";
  return `https://www.npmjs.com/package/${encodeURIComponent(clean)}`;
}

async function fetchLatestVersion(dep: DependencyEntry): Promise<string | null> {
  const clean = (dep.name.split("[")[0] ?? dep.name).trim();
  if (!clean || (dep.source !== "pypi" && dep.source !== "npm")) return null;
  try {
    const url =
      dep.source === "pypi"
        ? `https://pypi.org/pypi/${encodeURIComponent(clean)}/json`
        : `https://registry.npmjs.org/${encodeURIComponent(clean)}`;
    const res = await fetch(url);
    if (!res.ok) return null;
    const data = (await res.json()) as { info?: { version?: string }; "dist-tags"?: { latest?: string } };
    return dep.source === "pypi" ? (data.info?.version ?? null) : (data["dist-tags"]?.latest ?? null);
  } catch {
    return null;
  }
}

export function AboutStatsAndDeps({
  stats,
  contributors,
  dependencies,
}: {
  stats: ProjectStatsData;
  contributors: ContributorEntry[];
  dependencies: DependencyEntry[];
}) {
  const [contributorsOpen, setContributorsOpen] = useState(false);
  const [depsOpen, setDepsOpen] = useState(false);
  const [selectedCategory, setSelectedCategory] = useState("All");
  const [sortConfig, setSortConfig] = useState<{ key: SortKey; dir: "asc" | "desc" }>({ key: "name", dir: "asc" });
  const [depUpdates, setDepUpdates] = useState<Record<string, DepUpdateState>>({});
  const [checkingDeps, setCheckingDeps] = useState(false);

  const layers: Array<{ label: string; data?: StatsAreaBucket }> = [
    { label: "Backend & Native", data: stats.code?.backend },
    { label: "Frontend (Web)", data: stats.code?.frontend },
    { label: "Docs, CI & Config", data: stats.code?.other },
  ];

  const testRows: Array<{ label: string; data?: TestAreaBucket }> = [
    { label: "Backend & Native Tests", data: stats.tests?.backend },
    { label: "Frontend Tests", data: stats.tests?.frontend },
  ];

  const categories = useMemo(
    () => ["All", ...Array.from(new Set(dependencies.map((d) => d.category))).sort()],
    [dependencies],
  );

  const sortedDeps = useMemo(() => {
    const filtered = dependencies.filter((d) => selectedCategory === "All" || d.category === selectedCategory);
    const dir = sortConfig.dir === "asc" ? 1 : -1;
    return [...filtered].sort((a, b) => {
      let va = "";
      let vb = "";
      if (sortConfig.key === "latestVersion") {
        va = depUpdates[a.name]?.latestVersion ?? "";
        vb = depUpdates[b.name]?.latestVersion ?? "";
      } else if (sortConfig.key === "status") {
        const rank = (name: string) => {
          const u = depUpdates[name];
          if (!u) return "4";
          if (u.loading) return "0";
          if (u.error) return "1";
          return u.isLatest ? "2" : "3";
        };
        va = rank(a.name);
        vb = rank(b.name);
      } else {
        va = String(a[sortConfig.key] ?? "").toLowerCase();
        vb = String(b[sortConfig.key] ?? "").toLowerCase();
      }
      return va.localeCompare(vb) * dir;
    });
  }, [dependencies, depUpdates, selectedCategory, sortConfig]);

  const toggleSort = (key: SortKey) => {
    setSortConfig((prev) => ({ key, dir: prev.key === key && prev.dir === "asc" ? "desc" : "asc" }));
  };

  const handleCheckLatest = async () => {
    if (checkingDeps) return;
    setCheckingDeps(true);
    const queue = [...dependencies.filter((d) => d.source === "pypi" || d.source === "npm")];
    const worker = async () => {
      while (queue.length > 0) {
        const dep = queue.shift();
        if (!dep) continue;
        setDepUpdates((prev) => ({ ...prev, [dep.name]: { loading: true } }));
        const latest = await fetchLatestVersion(dep);
        setDepUpdates((prev) => ({
          ...prev,
          [dep.name]: latest
            ? { loading: false, latestVersion: latest, isLatest: !isNewerVersion(latest, dep.version) }
            : { loading: false, error: true },
        }));
      }
    };
    await Promise.all(Array.from({ length: 4 }, () => worker()));
    setCheckingDeps(false);
  };

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <section className="rounded-2xl border border-border bg-surface p-4 space-y-3" aria-label="Code Breakdown">
          <div className="flex items-center justify-between gap-2">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <BarChart3 className="h-4 w-4 text-accent-text" aria-hidden="true" />
              Code Breakdown
            </h2>
            <span className="text-[11px] text-text-muted">
              {formatNum(stats.code?.total?.files)} files · {formatNum(stats.code?.total?.lines)} lines
            </span>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-border text-[11px] text-text-muted">
                  <th className="py-1.5 font-medium">Layer / Subarea</th>
                  <th className="py-1.5 text-right font-medium">Files</th>
                  <th className="py-1.5 text-right font-medium">Lines</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/60">
                {layers.map(({ label, data }) => (
                  <LayerRows key={label} label={label} data={data} />
                ))}
                <tr className="font-semibold text-text">
                  <td className="py-2">Total</td>
                  <td className="py-2 text-right tabular-nums">{formatNum(stats.code?.total?.files)}</td>
                  <td className="py-2 text-right tabular-nums">{formatNum(stats.code?.total?.lines)}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section className="rounded-2xl border border-border bg-surface p-4 space-y-3" aria-label="Test Coverage">
          <div className="flex items-center justify-between gap-2">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <TestTube2 className="h-4 w-4 text-accent-text" aria-hidden="true" />
              Test Coverage
            </h2>
            <span className="text-[11px] text-text-muted">
              {formatNum(stats.tests?.total?.files ?? stats.tests?.files)} files ·{" "}
              {formatNum(stats.tests?.total?.cases ?? stats.tests?.cases)} cases
            </span>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-border text-[11px] text-text-muted">
                  <th className="py-1.5 font-medium">Suite</th>
                  <th className="py-1.5 text-right font-medium">Test Files</th>
                  <th className="py-1.5 text-right font-medium">Test Cases</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/60">
                {testRows.map(({ label, data }) => (
                  <tr key={label} className="text-text-muted">
                    <td className="py-2 text-text">{label}</td>
                    <td className="py-2 text-right tabular-nums">{formatNum(data?.files)}</td>
                    <td className="py-2 text-right tabular-nums">{formatNum(data?.cases ?? data?.tests)}</td>
                  </tr>
                ))}
                <tr className="font-semibold text-text">
                  <td className="py-2">Total</td>
                  <td className="py-2 text-right tabular-nums">{formatNum(stats.tests?.total?.files ?? stats.tests?.files)}</td>
                  <td className="py-2 text-right tabular-nums">{formatNum(stats.tests?.total?.cases ?? stats.tests?.cases)}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div className="flex flex-wrap gap-1.5 pt-1">
            {Object.entries(stats.code?.by_group ?? {}).map(([group, val]) => (
              <span key={group} className="rounded-full border border-border bg-bg/60 px-2 py-0.5 text-[10px] text-text-muted">
                {group}: {formatNum(val.files)}
              </span>
            ))}
          </div>
        </section>
      </div>

      <section className="rounded-2xl border border-border bg-surface">
        <button
          type="button"
          onClick={() => setContributorsOpen((v) => !v)}
          aria-expanded={contributorsOpen}
          className="flex w-full items-center justify-between gap-2 p-4 text-left"
        >
          <span className="flex items-center gap-2 text-sm font-semibold text-text">
            <Users className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Contributors ({contributors.length})
          </span>
          {contributorsOpen ? <ChevronDown className="h-4 w-4 text-text-muted" /> : <ChevronRight className="h-4 w-4 text-text-muted" />}
        </button>
        {contributorsOpen && (
          <div className="overflow-x-auto border-t border-border px-4 pb-4">
            <table className="mt-2 w-full text-left text-xs">
              <thead>
                <tr className="border-b border-border text-[11px] text-text-muted">
                  <th className="py-1.5 font-medium">Contributor</th>
                  <th className="py-1.5 font-medium">Type</th>
                  <th className="py-1.5 text-right font-medium">Commits</th>
                  <th className="py-1.5 text-right font-medium">Last Active</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/60">
                {contributors.length === 0 ? (
                  <tr>
                    <td colSpan={4} className="py-3 text-center text-text-muted">No contributor data bundled.</td>
                  </tr>
                ) : (
                  contributors.map((c) => (
                    <tr key={c.username}>
                      <td className="py-2">
                        {c.profile_url ? (
                          <a href={c.profile_url} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 font-medium text-accent-text hover:underline">
                            {c.name || c.username}
                            <ExternalLink className="h-3 w-3" aria-hidden="true" />
                          </a>
                        ) : (
                          <span className="font-medium text-text">{c.name || c.username}</span>
                        )}
                      </td>
                      <td className="py-2">
                        {c.is_bot ? (
                          <span className="rounded-full border border-sky-500/30 bg-sky-500/10 px-2 py-0.5 text-[10px] font-semibold text-sky-600 dark:text-sky-300">Bot</span>
                        ) : (
                          <span className="rounded-full border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:text-emerald-300">Human</span>
                        )}
                      </td>
                      <td className="py-2 text-right tabular-nums text-text">{formatNum(c.commit_count)}</td>
                      <td className="py-2 text-right tabular-nums text-text-muted">{c.last_commit_date || "—"}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <section className="rounded-2xl border border-border bg-surface">
        <button
          type="button"
          onClick={() => setDepsOpen((v) => !v)}
          aria-expanded={depsOpen}
          className="flex w-full items-center justify-between gap-2 p-4 text-left"
        >
          <span className="flex items-center gap-2 text-sm font-semibold text-text">
            <Box className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Open Source Dependencies ({dependencies.length})
          </span>
          {depsOpen ? <ChevronDown className="h-4 w-4 text-text-muted" /> : <ChevronRight className="h-4 w-4 text-text-muted" />}
        </button>
        {depsOpen && (
          <div className="space-y-3 border-t border-border p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap gap-1.5" role="group" aria-label="Dependency categories">
                {categories.map((cat) => (
                  <button
                    key={cat}
                    type="button"
                    onClick={() => setSelectedCategory(cat)}
                    className={`rounded-full border px-2.5 py-1 text-[11px] font-medium transition ${
                      selectedCategory === cat
                        ? "border-accent bg-accent text-on-accent"
                        : "border-border bg-bg/60 text-text-muted hover:text-text"
                    }`}
                  >
                    {cat}
                  </button>
                ))}
              </div>
              <button
                type="button"
                onClick={() => void handleCheckLatest()}
                disabled={checkingDeps || dependencies.length === 0}
                className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/60 px-3 py-1.5 text-xs font-medium text-text hover:bg-bg disabled:opacity-50"
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                {checkingDeps ? "Checking…" : "Check latest"}
              </button>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-border text-[11px] text-text-muted">
                    {([
                      ["name", "Package"],
                      ["category", "Category"],
                      ["version", "Declared"],
                      ["source", "Source"],
                      ["latestVersion", "Latest"],
                      ["status", "Status"],
                    ] as Array<[SortKey, string]>).map(([key, title]) => (
                      <th key={key} className="py-1.5 pr-2 font-medium">
                        <button type="button" onClick={() => toggleSort(key)} className="inline-flex items-center gap-1 hover:text-text">
                          {title}
                          <ArrowUpDown className="h-3 w-3 opacity-60" aria-hidden="true" />
                        </button>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-border/60">
                  {sortedDeps.length === 0 ? (
                    <tr>
                      <td colSpan={6} className="py-3 text-center text-text-muted">No dependencies match the selected category.</td>
                    </tr>
                  ) : (
                    sortedDeps.map((dep) => {
                      const info = depUpdates[dep.name];
                      return (
                        <tr key={`${dep.source}:${dep.name}`}>
                          <td className="py-1.5 pr-2">
                            <a href={dependencyUrl(dep)} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 font-mono text-[11px] text-accent-text hover:underline">
                              {dep.name}
                              <ExternalLink className="h-2.5 w-2.5" aria-hidden="true" />
                            </a>
                          </td>
                          <td className="py-1.5 pr-2 text-text-muted">{dep.category}</td>
                          <td className="py-1.5 pr-2 font-mono text-[11px] text-text">{dep.version}</td>
                          <td className="py-1.5 pr-2 uppercase text-[10px] text-text-muted">{dep.source}</td>
                          <td className="py-1.5 pr-2 font-mono text-[11px] text-text-muted">
                            {info?.loading ? "…" : info?.latestVersion || "—"}
                          </td>
                          <td className="py-1.5">
                            {!info && <span className="text-[10px] text-text-muted">Not checked</span>}
                            {info?.loading && <span className="text-[10px] text-text-muted">Checking</span>}
                            {info?.error && <span className="text-[10px] text-amber-600 dark:text-amber-300">Unavailable</span>}
                            {info && !info.loading && !info.error && (
                              <span
                                className={`rounded-full border px-2 py-0.5 text-[10px] font-semibold ${
                                  info.isLatest
                                    ? "border-emerald-500/30 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300"
                                    : "border-amber-500/30 bg-amber-500/10 text-amber-700 dark:text-amber-300"
                                }`}
                              >
                                {info.isLatest ? "Up to date" : "Update"}
                              </span>
                            )}
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}
      </section>
    </div>
  );
}

function LayerRows({ label, data }: { label: string; data?: StatsAreaBucket }) {
  const subs = Object.entries(data?.subareas ?? {}).sort((a, b) => b[1].lines - a[1].lines);
  return (
    <>
      <tr className="font-medium text-text">
        <td className="py-1.5">{label}</td>
        <td className="py-1.5 text-right tabular-nums">{formatNum(data?.files)}</td>
        <td className="py-1.5 text-right tabular-nums">{formatNum(data?.lines)}</td>
      </tr>
      {subs.map(([subName, subVal]) => (
        <tr key={`${label}:${subName}`} className="text-text-muted">
          <td className="py-1 pl-4 text-[11px]">{subName}</td>
          <td className="py-1 text-right text-[11px] tabular-nums">{formatNum(subVal.files)}</td>
          <td className="py-1 text-right text-[11px] tabular-nums">{formatNum(subVal.lines)}</td>
        </tr>
      ))}
    </>
  );
}
