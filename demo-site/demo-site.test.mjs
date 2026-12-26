import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const DEMO_DIR = path.dirname(fileURLToPath(import.meta.url));
const DIST_DIR = path.join(DEMO_DIR, "dist");

test("demo-data.json and demo-fixture.json are valid non-empty JSON", () => {
  for (const name of ["demo-data.json", "demo-fixture.json"]) {
    const raw = fs.readFileSync(path.join(DEMO_DIR, name), "utf-8");
    const parsed = JSON.parse(raw);
    assert.equal(typeof parsed, "object");
    assert.ok(parsed && Object.keys(parsed).length > 0, `${name} should not be empty`);
  }
});

test("simulator JS scripts pass node --check syntax validation", () => {
  for (const name of ["build.mjs", "studio.js", "tv-sim.js", "phone-sim.js"]) {
    const full = path.join(DEMO_DIR, name);
    assert.ok(fs.existsSync(full), `missing ${name}`);
    execFileSync(process.execPath, ["--check", full], { stdio: "pipe" });
  }
});

test("demo-site/dist contains studio shell, web-hub SPA, and demo runtime", () => {
  assert.ok(fs.existsSync(path.join(DIST_DIR, "index.html")), "dist/index.html missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "faserf-demo-runtime.js")), "demo runtime missing");
  assert.ok(fs.existsSync(path.join(DIST_DIR, "web-hub", "index.html")), "web-hub/index.html missing");
  const webHtml = fs.readFileSync(path.join(DIST_DIR, "web-hub", "index.html"), "utf-8");
  assert.match(webHtml, /__FASERF_DEMO_CONFIG__/, "web-hub index missing injected demo config");
});
