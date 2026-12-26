// SPDX-License-Identifier: GPL-3.0-only
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

/**
 * Ensure project_stats.json, contributors.json, and dependencies.json exist
 * with valid unified v2 shapes so builds and Vitest runs never fail offline.
 */
export function ensureStatsPlaceholders(assetsDir, repoName = "smarthome-launcher", version = "0.0.0-dev") {
  fs.mkdirSync(assetsDir, { recursive: true });
  const statsPath = path.join(assetsDir, "project_stats.json");
  if (!fs.existsSync(statsPath)) {
    const placeholder = {
      repo: repoName,
      version,
      commit_id: "unknown",
      commit_count: 0,
      generated_at: new Date().toISOString(),
      addons_count: 0,
      code: {
        by_group: {},
        backend: { files: 0, lines: 0, subareas: {} },
        frontend: { files: 0, lines: 0, subareas: {} },
        other: { files: 0, lines: 0, subareas: {} },
        total: { files: 0, lines: 0 },
      },
      tests: {
        files: 0,
        cases: 0,
        backend: { files: 0, tests: 0, cases: 0 },
        frontend: { files: 0, tests: 0, cases: 0 },
        total: { files: 0, tests: 0, cases: 0 },
      },
    };
    fs.writeFileSync(statsPath, `${JSON.stringify(placeholder, null, 2)}\n`, "utf-8");
  }
  const contribPath = path.join(assetsDir, "contributors.json");
  if (!fs.existsSync(contribPath)) {
    fs.writeFileSync(contribPath, "[]\n", "utf-8");
  }
  const depsPath = path.join(assetsDir, "dependencies.json");
  if (!fs.existsSync(depsPath)) {
    fs.writeFileSync(depsPath, "[]\n", "utf-8");
  }
}

/**
 * Vite plugin that runs the repo-template collector when available alongside
 * this repository (or via STATS_COLLECTOR_SCRIPT), falling back gracefully to
 * existing committed assets or valid v2 placeholders when offline.
 */
export function statsAssetsVitePlugin({ repoRoot, assetsDir, repoName = "smarthome-launcher" }) {
  return {
    name: "smarthome-stats-assets",
    buildStart() {
      const configured = process.env.STATS_COLLECTOR_SCRIPT;
      const scriptPath = configured
        ? path.resolve(configured)
        : path.resolve(repoRoot, "../repo-template/scripts/collect_stats.py");
      const statsPath = path.join(assetsDir, "project_stats.json");

      if (fs.existsSync(scriptPath) && !fs.existsSync(statsPath)) {
        const candidates = process.platform === "win32" ? ["python", "python3"] : ["python3", "python"];
        for (const bin of candidates) {
          const res = spawnSync(
            bin,
            [scriptPath, "--repo-root", repoRoot, "--json", "--out", statsPath, "--contributors", "--deps"],
            { stdio: ["ignore", "pipe", "pipe"], encoding: "utf-8" },
          );
          if (res.error && res.error.code === "ENOENT") continue;
          if (res.status === 0) break;
          console.warn(`[stats] collect_stats.py exited ${res.status}; using placeholders.`);
          break;
        }
      }

      ensureStatsPlaceholders(assetsDir, repoName);
    },
  };
}
