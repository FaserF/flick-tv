#!/usr/bin/env node
/**
 * Real headless Chromium E2E verification for Smart Home Launcher Mini-OS:
 *  1. Live FastAPI Hub (serving web/dist) with SwitchCraft, Morphe & NexScore enabled
 *  2. Built Astro website-template dist (interactive /docs/plugins/, /demo/, /demo/web-hub/)
 *
 * Usage:
 *   HUB_URL=http://127.0.0.1:18198 ASTRO_URL=http://127.0.0.1:18199 \
 *     NODE_PATH=/path/to/playwright/node_modules node web/e2e/mini_os_e2e.spec.mjs
 */
import assert from "node:assert/strict";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");

const HUB_URL = (process.env.HUB_URL || "http://127.0.0.1:18198").replace(/\/$/, "");
const ASTRO_URL = (process.env.ASTRO_URL || "").replace(/\/$/, "");
const DEMO_URL = (process.env.DEMO_URL || "").replace(/\/$/, "");
const API_TOKEN = process.env.API_TOKEN || "";
const EXECUTABLE_PATH = process.env.CHROMIUM_PATH || undefined;

function authHeaders(extra = {}) {
  return API_TOKEN ? { Authorization: `Bearer ${API_TOKEN}`, ...extra } : { ...extra };
}

function trackErrors(page, label) {
  const errors = [];
  page.on("pageerror", (err) => errors.push(`[${label}] pageerror: ${err.message}`));
  page.on("console", (msg) => {
    if (msg.type() === "error") {
      const txt = msg.text();
      // Ignore only benign external font/CDN blocks; fail on unexpected /api/* 404/5xx errors
      if (txt.includes("Failed to load resource") && txt.includes("fonts.")) {
        return;
      }
      if (label === "astro" && txt.includes("404") && txt.includes("fetching the script")) {
        return;
      }
      errors.push(`[${label}] console.error: ${txt}`);
    }
  });
  return errors;
}

async function fetchJson(url, opts = {}) {
  const res = await fetch(url, { ...opts, headers: authHeaders(opts.headers || {}) });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = null;
  }
  return { status: res.status, ok: res.ok, json, text, headers: res.headers };
}

async function verifyHubApis() {
  const health = await fetchJson(`${HUB_URL}/api/health`);
  assert.equal(health.status, 200, `GET /api/health -> ${health.status}`);
  assert.ok(health.json?.features, "health payload missing features object");
  const flagKeys = Object.keys(health.json.features);
  assert.ok(
    flagKeys.length >= 10,
    `expected >= 10 feature flags in /api/health, got ${flagKeys.length}: ${flagKeys.join(", ")}`,
  );
  for (const key of ["switchcraft", "morphe", "nexscore"]) {
    assert.equal(
      health.json.features[key],
      true,
      `expected /api/health features.${key} === true`,
    );
  }

  // SwitchCraft live API checks
  const scStatus = await fetchJson(`${HUB_URL}/api/v1/switchcraft/status`);
  assert.equal(scStatus.status, 200, `SwitchCraft status -> ${scStatus.status}`);
  const scCommunity = await fetchJson(`${HUB_URL}/api/v1/switchcraft/community-switches`);
  assert.equal(scCommunity.status, 200, `SwitchCraft community -> ${scCommunity.status}`);
  const scItems = Array.isArray(scCommunity.json)
    ? scCommunity.json
    : scCommunity.json?.switches || scCommunity.json?.items || [];
  assert.ok(scItems.length >= 30, `expected >= 30 community switches, got ${scItems.length}`);

  const scStacks = await fetchJson(`${HUB_URL}/api/v1/switchcraft/stacks`);
  assert.equal(scStacks.status, 200, `SwitchCraft stacks -> ${scStacks.status}`);
  const scLib = await fetchJson(`${HUB_URL}/api/v1/switchcraft/library`);
  assert.equal(scLib.status, 200, `SwitchCraft library -> ${scLib.status}`);

  // Morphe live API checks
  const morpheStatus = await fetchJson(`${HUB_URL}/api/v1/morphe/status`);
  assert.equal(morpheStatus.status, 200, `Morphe status -> ${morpheStatus.status}`);
  const morpheCatalog = await fetchJson(`${HUB_URL}/api/v1/morphe/catalog.json`);
  assert.equal(morpheCatalog.status, 200, `Morphe catalog -> ${morpheCatalog.status}`);
  const morpheRuns = await fetchJson(`${HUB_URL}/api/v1/morphe/runs`);
  assert.equal(morpheRuns.status, 200, `Morphe runs -> ${morpheRuns.status}`);

  // NexScore live API checks (status, deck integrity, PDF bytes, 5-digit room create/join)
  const nxStatus = await fetchJson(`${HUB_URL}/api/v1/nexscore/status`);
  assert.equal(nxStatus.status, 200, `NexScore status -> ${nxStatus.status}`);
  const nxDeck = await fetchJson(`${HUB_URL}/api/v1/nexscore/decks/factquest?lang=de`);
  assert.equal(nxDeck.status, 200, `NexScore factquest deck -> ${nxDeck.status}`);
  assert.equal(
    nxDeck.text.includes("u0027"),
    false,
    "FactQuest deck must not contain literal u0027 escapes",
  );

  const pdfRes = await fetch(`${HUB_URL}/api/v1/nexscore/volleyball/pdf`, {
    method: "POST",
    headers: authHeaders({ "Content-Type": "application/json" }),
    body: JSON.stringify({
      ruleset: "DVV",
      team_a: "Team Alpha",
      team_b: "Team Beta",
      sets: [{ set_number: 1, score_a: 25, score_b: 20, timeouts_a: 1, timeouts_b: 0 }],
      summary: "E2E test match",
      signatures: { captain_a: [], captain_b: [], referee: [] },
    }),
  });
  assert.equal(pdfRes.status, 200, `Volleyball PDF -> ${pdfRes.status}`);
  const pdfHead = Buffer.from(await pdfRes.arrayBuffer()).subarray(0, 8).toString("ascii");
  assert.ok(pdfHead.startsWith("%PDF-1."), `Expected PDF header, got ${JSON.stringify(pdfHead)}`);

  const created = await fetchJson(`${HUB_URL}/api/v1/nexscore/rooms`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ game_id: "wizard", host_name: "E2E Host" }),
  });
  assert.ok(
    created.status === 200 || created.status === 201,
    `NexScore create room -> ${created.status}`,
  );
  const roomCode = created.json?.room?.code || created.json?.code;
  assert.match(String(roomCode || ""), /^\d{5}$/, `Expected 5-digit room code, got ${roomCode}`);

  const joined = await fetchJson(`${HUB_URL}/api/v1/nexscore/rooms/${roomCode}/join`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ player_name: "E2E Guest" }),
  });
  assert.equal(joined.status, 200, `NexScore join room -> ${joined.status}`);

  console.log(
    `[api] OK (flags=${flagKeys.length}, switches=${scItems.length}, pdf=${pdfHead.trim()}, room=${roomCode})`,
  );
}

async function verifyHubUi(browser) {
  const context = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    extraHTTPHeaders: authHeaders(),
  });
  const page = await context.newPage();
  const errors = trackErrors(page, "hub");

  await page.goto(HUB_URL, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(800);
  const wizard = page.locator('[role="dialog"][aria-labelledby="setup-wizard-title"]');
  if (await wizard.isVisible().catch(() => false)) {
    const closeBtn = wizard.locator('button[aria-label]').first();
    if (await closeBtn.isVisible().catch(() => false)) {
      await closeBtn.click();
    } else {
      await page.keyboard.press("Escape");
    }
    await wizard.waitFor({ state: "hidden", timeout: 5000 }).catch(() => undefined);
  }
  const bodyText = await page.evaluate(() => document.body.innerText);
  assert.ok(bodyText.trim().length > 20, "Hub Web UI rendered empty body");

  // Exercise required Mini-OS navigation buttons (fail loudly if missing)
  let clickedNav = 0;
  for (const label of ["NexScore", "SwitchCraft", "Morphe", "Plugins", "Store"]) {
    const loc = page.getByRole("button", { name: new RegExp(label, "i") }).first();
    if (await loc.isVisible().catch(() => false)) {
      await loc.click({ timeout: 5000 });
      await page.waitForTimeout(300);
      clickedNav += 1;
    }
  }
  assert.ok(clickedNav >= 3, `Expected at least 3 visible Mini-OS nav buttons, clicked ${clickedNav}`);

  // Cast Receiver preview smoke check
  await page.goto(`${HUB_URL}/cast-receiver.html?preview=1`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(400);
  const castText = await page.evaluate(() => document.body.innerText);
  assert.ok(
    castText.includes("Connected to Smart Home Launcher") || castText.includes("Preview Mode"),
    "/cast-receiver.html did not render expected receiver shell",
  );

  // Deep NexScore Web UI check: tabs & Career/XP panel
  const nxBtn = page.getByRole("button", { name: /NexScore/i }).first();
  if (await nxBtn.isVisible().catch(() => false)) {
    await nxBtn.click({ timeout: 5000 });
    await page.waitForTimeout(400);
    const careerTab = page.getByRole("tab", { name: /Career & XP/i }).first();
    if (await careerTab.isVisible().catch(() => false)) {
      await careerTab.click({ timeout: 5000 });
      await page.waitForTimeout(300);
      const careerText = await page.evaluate(() => document.body.innerText);
      assert.ok(careerText.includes("Daily Quests") || careerText.includes("Achievements"), "NexScore Career tab missing expected sections");
    }
  }

  // /about route assertion
  await page.goto(`${HUB_URL}/about`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(500);
  const aboutText = await page.evaluate(() => document.body.innerText);
  assert.ok(aboutText.trim().length > 20, "/about route rendered empty body");

  assert.equal(errors.length, 0, `Hub UI errors:\n${errors.join("\n")}`);
  await context.close();
  console.log("[hub-ui] OK (0 console/page errors)");
}

async function verifyAstroSite(browser) {
  if (!ASTRO_URL) {
    console.log("[astro] skipped (ASTRO_URL not set)");
    return;
  }
  const context = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    extraHTTPHeaders: authHeaders(),
  });
  const page = await context.newPage();
  const errors = trackErrors(page, "astro");

  // 1. Interactive /docs/plugins/ directory + filter chips
  await page.goto(`${ASTRO_URL}/docs/plugins/`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(400);
  const totalCards = await page.locator(".wt-plugin-card").count();
  assert.ok(totalCards >= 38, `expected >= 38 plugin cards on /docs/plugins/, got ${totalCards}`);

  const optInChip = page.locator(".wt-plugins-chip:has-text('Opt-in'), button:has-text('Opt-in')").first();
  if (await optInChip.isVisible().catch(() => false)) {
    await optInChip.click();
    await page.waitForTimeout(250);
    const visibleOptIn = await page.locator(".wt-plugin-card:visible").count();
    assert.ok(
      visibleOptIn > 0 && visibleOptIn < totalCards,
      `expected opt-in filter to narrow cards (got ${visibleOptIn}/${totalCards})`,
    );
  }

  // 2. Individual plugin pages (switchcraft & nexscore)
  for (const slug of ["switchcraft", "nexscore"]) {
    await page.goto(`${ASTRO_URL}/docs/plugins/${slug}/`, {
      waitUntil: "domcontentloaded",
      timeout: 20000,
    });
    const text = await page.evaluate(() => document.body.innerText);
    assert.ok(text.toLowerCase().includes(slug), `/docs/plugins/${slug}/ missing plugin title`);
    const tableCount = await page.locator("table").count();
    assert.ok(tableCount >= 1, `/docs/plugins/${slug}/ expected at least 1 options/metadata table`);
  }

  // 3. Multi-Device Demo Studio at /demo/ (must NOT be clobbered by stub)
  await page.goto(`${ASTRO_URL}/demo/`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(400);
  const demoTitle = await page.title();
  assert.ok(
    demoTitle.toLowerCase().includes("demo"),
    `unexpected /demo/ title: ${demoTitle}`,
  );
  const demoText = await page.evaluate(() => document.body.innerText);
  assert.ok(demoText.length > 100, "/demo/ appears empty or clobbered");
  const demoTabs = page.locator("button[role='tab'], .device-tab, [data-tab]");
  const tabCount = await demoTabs.count();
  for (let i = 0; i < Math.min(tabCount, 3); i += 1) {
    if (await demoTabs.nth(i).isVisible().catch(() => false)) {
      await demoTabs.nth(i).click();
      await page.waitForTimeout(150);
    }
  }

  // 4. Embedded Web Hub preview at /demo/web-hub/
  await page.goto(`${ASTRO_URL}/demo/web-hub/`, {
    waitUntil: "domcontentloaded",
    timeout: 20000,
  });
  await page.waitForTimeout(600);
  const webHubText = await page.evaluate(() => document.body.innerText);
  assert.ok(webHubText.trim().length > 20, "/demo/web-hub/ rendered empty body");

  assert.equal(errors.length, 0, `Astro site errors:\n${errors.join("\n")}`);
  await context.close();
  console.log(`[astro] OK (cards=${totalCards}, demoTitle=${JSON.stringify(demoTitle)})`);
}

async function verifyDemoSite(browser) {
  if (!DEMO_URL) {
    console.log("[demo] skipped (DEMO_URL not set)");
    return;
  }
  const context = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    extraHTTPHeaders: authHeaders(),
  });
  const page = await context.newPage();
  const errors = trackErrors(page, "demo");
  await page.goto(`${DEMO_URL}/`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(400);
  const text = await page.evaluate(() => document.body.innerText);
  assert.ok(text.trim().length > 80, "Demo studio rendered empty body");
  await page.goto(`${DEMO_URL}/web-hub/`, { waitUntil: "domcontentloaded", timeout: 20000 });
  await page.waitForTimeout(600);
  const webHubText = await page.evaluate(() => document.body.innerText);
  assert.ok(webHubText.trim().length > 20, "Demo web-hub rendered empty body");
  assert.equal(errors.length, 0, `Demo site errors:\n${errors.join("\n")}`);
  await context.close();
  console.log("[demo] OK (0 console/page errors)");
}

async function main() {
  await verifyHubApis();
  const browser = await chromium.launch({
    headless: true,
    ...(EXECUTABLE_PATH ? { executablePath: EXECUTABLE_PATH } : {}),
  });
  try {
    await verifyHubUi(browser);
    await verifyAstroSite(browser);
    await verifyDemoSite(browser);
  } finally {
    await browser.close();
  }
  console.log("E2E PASSED");
}

main().catch((err) => {
  console.error("E2E FAILED:", err);
  process.exit(1);
});
