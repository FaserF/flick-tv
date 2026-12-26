#!/usr/bin/env node
/**
 * Builds the Multi-Device Live Demo Studio (demo-site/dist):
 * 1) Compiles the real React 19 smarthome-launcher/web SPA into dist/web-hub/
 * 2) Injects faserf-demo-runtime.js + synthetic fixtures into dist/web-hub/index.html
 * 3) Copies the Multi-Device Studio (TV 10-ft D-Pad + Phone M3 + Web Hub iframe) into dist/
 */
import { execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const WEB_DIR = path.join(ROOT, "web");
const DIST_DIR = path.join(__dirname, "dist");
const WEB_HUB_OUT = path.join(DIST_DIR, "web-hub");

function copyDir(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function ensureDemoRuntime(outDir) {
  const candidates = [
    path.join(__dirname, "faserf-demo-runtime.js"),
    path.join(WEB_DIR, "node_modules", "@faserf", "demo-runtime", "faserf-demo-runtime.js"),
    path.join(WEB_DIR, "node_modules", "@faserf", "pwa-core", "dist", "faserf-demo-runtime.js"),
  ];
  const dest = path.join(outDir, "faserf-demo-runtime.js");
  for (const src of candidates) {
    if (fs.existsSync(src)) {
      fs.copyFileSync(src, dest);
      return;
    }
  }
  const shim = `/* Lightweight synthetic fetch shim emitted by demo-site/build.mjs */
(function () {
  "use strict";
  var cfg = window.__FASERF_DEMO_CONFIG__ || {};
  var fixtures = cfg.fixtures || {};
  if (typeof window.fetch !== "function" || window.__FASERF_DEMO_RUNTIME_LOADED__) return;
  window.__FASERF_DEMO_RUNTIME_LOADED__ = true;
  var origFetch = window.fetch.bind(window);
  window.fetch = function (input, init) {
    try {
      var rawUrl = typeof input === "string" ? input : (input && input.url) || "";
      var u = new URL(rawUrl, location.href);
      var key = u.pathname.replace(/^.*\\/api\\//, "/api/");
      if (Object.prototype.hasOwnProperty.call(fixtures, key)) {
        return Promise.resolve(new Response(JSON.stringify(fixtures[key]), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }));
      }
      if (key === "/api/health") {
        return Promise.resolve(new Response(JSON.stringify({
          status: "ok",
          service: "smarthome-launcher-web-preview",
          features: {},
          upstreams: {},
        }), { status: 200, headers: { "Content-Type": "application/json" } }));
      }
    } catch (_) { /* fall through to native fetch */ }
    return origFetch(input, init);
  };
})();
`;
  fs.writeFileSync(dest, shim, "utf-8");
}

function main() {
  fs.rmSync(DIST_DIR, { recursive: true, force: true });
  fs.mkdirSync(DIST_DIR, { recursive: true });

  if (!fs.existsSync(path.join(WEB_DIR, "node_modules"))) {
    const hasLock = fs.existsSync(path.join(WEB_DIR, "package-lock.json"));
    if (hasLock) {
      try {
        execSync("npm ci --no-audit --no-fund", { cwd: WEB_DIR, stdio: "inherit" });
      } catch {
        console.warn("npm ci failed (lockfile out of sync); falling back to npm install --legacy-peer-deps");
        execSync("npm install --no-audit --no-fund --legacy-peer-deps", { cwd: WEB_DIR, stdio: "inherit" });
      }
    } else {
      execSync("npm install --no-audit --no-fund --legacy-peer-deps", { cwd: WEB_DIR, stdio: "inherit" });
    }
  }
  execSync("npm run build", { cwd: WEB_DIR, stdio: "inherit" });

  copyDir(path.join(WEB_DIR, "dist"), WEB_HUB_OUT);
  ensureDemoRuntime(DIST_DIR);

  const fixturePath = path.join(__dirname, "demo-fixture.json");
  const fixtureJson = fs.existsSync(fixturePath)
    ? JSON.parse(fs.readFileSync(fixturePath, "utf-8"))
    : { fixtures: {}, initialState: {}, scenarios: ["living_room"] };

  const webIndexPath = path.join(WEB_HUB_OUT, "index.html");
  if (fs.existsSync(webIndexPath)) {
    const safeCfg = JSON.stringify({
      backUrl: "../",
      fixtures: fixtureJson.fixtures || {},
      initialState: fixtureJson.initialState || {},
      scenarios: fixtureJson.scenarios || ["living_room"],
    }).replace(/</g, "\\u003c");
    const cfgScript = `<style>html.is-embedded #faserf-demo-bar{display:none!important}html:not(.is-embedded) body{padding-bottom:5.5rem}#faserf-demo-bar a{white-space:nowrap}</style><script>if(location.search.includes("embed=1"))document.documentElement.classList.add("is-embedded");window.__FASERF_DEMO_CONFIG__=${safeCfg};</script><script src="../faserf-demo-runtime.js"></script>`;
    let html = fs.readFileSync(webIndexPath, "utf-8");
    html = html.includes("</head>") ? html.replace("</head>", `${cfgScript}</head>`) : `${cfgScript}${html}`;
    fs.writeFileSync(webIndexPath, html, "utf-8");
  }

  for (const file of ["index.html", "studio.css", "studio.js", "tv-sim.js", "phone-sim.js", "demo-data.json"]) {
    const src = path.join(__dirname, file);
    if (fs.existsSync(src)) fs.copyFileSync(src, path.join(DIST_DIR, file));
  }
  console.log("Built Smart Home Launcher Multi-Device Demo Studio -> demo-site/dist/");
}

main();
