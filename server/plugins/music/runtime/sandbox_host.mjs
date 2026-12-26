// SPDX-License-Identifier: GPL-3.0-only
/**
 * Isolated Node.js VM sandbox host for hermes_music / Music Extension API v1.
 *
 * Contract: reads one JSON payload on stdin and writes one JSON response on stdout.
 * Uses Node --permission, inner-realm-only closures over serialized JSON bridges
 * (preventing .constructor escapes), execution timeouts, manifest network allowlisting,
 * and SSRF protection blocking loopback, link-local, RFC1918, CGNAT, ULA, NAT64,
 * 6to4, Teredo, IPv4-mapped IPv6 (dotted & hex), and cloud metadata addresses.
 */

import dns from "node:dns/promises";
import net from "node:net";
import vm from "node:vm";

import { INNER_PRELUDE_JS } from "./sandbox_prelude.mjs";

const SYNC_TIMEOUT_MS = 5000;
const HOOK_TIMEOUT_MS = 10000;
const MAX_FETCH_CALLS = 16;
const MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
const MAX_LOGS = 50;

function writeAndExit(obj, code) {
  process.stdout.write(JSON.stringify(obj), () => {
    process.exit(code);
  });
  // Safety net if stdout callback stalls
  setTimeout(() => process.exit(code), 250).unref();
}

function readStdin() {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    process.stdin.on("data", (chunk) => {
      total += chunk.length;
      if (total > 8 * 1024 * 1024) {
        reject(new Error("Sandbox input exceeds 8 MB limit"));
        return;
      }
      chunks.push(chunk);
    });
    process.stdin.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    process.stdin.on("error", reject);
  });
}

function collectAllowedDomains(manifest) {
  const hosts = new Set();
  if (manifest && typeof manifest === "object") {
    for (const act of Array.isArray(manifest.actions) ? manifest.actions : []) {
      if (act && act.name === "network" && Array.isArray(act.hosts)) {
        for (const h of act.hosts) {
          const clean = String(h || "").trim().toLowerCase().replace(/\.$/, "");
          if (clean) hosts.add(clean);
        }
      }
    }
    for (const list of [manifest.network, manifest.allowed_domains, manifest.permissions?.network]) {
      if (Array.isArray(list)) {
        for (const h of list) {
          const clean = String(h || "").trim().toLowerCase().replace(/\.$/, "");
          if (clean) hosts.add(clean);
        }
      }
    }
  }
  return Array.from(hosts);
}

function matchesDomain(hostname, allowedDomains) {
  const host = String(hostname || "").trim().toLowerCase().replace(/\.$/, "");
  if (!host || allowedDomains.length === 0) return false;
  for (const pattern of allowedDomains) {
    if (pattern === "*") return true;
    if (pattern.startsWith("*.")) {
      const suffix = pattern.slice(2);
      if (host === suffix || host.endsWith(`.${suffix}`)) return true;
    } else if (host === pattern) {
      return true;
    }
  }
  return false;
}

function isBlockedIpv4(ip) {
  const parts = ip.split(".").map((n) => Number.parseInt(n, 10));
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return true;
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && b >= 64 && b <= 127) return true;
  if (a >= 224) return true;
  return false;
}

function expandIpv6(ip) {
  let clean = ip.toLowerCase().split("%")[0];
  if (clean.includes(".")) {
    const lastColon = clean.lastIndexOf(":");
    const v4 = clean.slice(lastColon + 1).split(".").map((n) => Number.parseInt(n, 10));
    if (v4.length !== 4 || v4.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return null;
    const h1 = ((v4[0] << 8) | v4[1]).toString(16);
    const h2 = ((v4[2] << 8) | v4[3]).toString(16);
    clean = `${clean.slice(0, lastColon)}:${h1}:${h2}`;
  }
  const halves = clean.split("::");
  if (halves.length > 2) return null;
  const left = halves[0] ? halves[0].split(":").filter(Boolean) : [];
  const right = halves.length === 2 && halves[1] ? halves[1].split(":").filter(Boolean) : [];
  const fill = 8 - (left.length + right.length);
  if (halves.length === 1 && left.length !== 8) return null;
  if (halves.length === 2 && fill < 0) return null;
  const groups = halves.length === 2 ? [...left, ...Array(fill).fill("0"), ...right] : left;
  if (groups.length !== 8) return null;
  return groups.map((g) => Number.parseInt(g || "0", 16));
}

function isBlockedIp(rawIp) {
  const ip = String(rawIp || "").trim().toLowerCase().replace(/^\[|\]$/g, "");
  const version = net.isIP(ip);
  if (version === 4) return isBlockedIpv4(ip);
  if (version === 6) {
    const groups = expandIpv6(ip);
    if (!groups) return true;
    const isZero = groups.slice(0, 7).every((g) => g === 0);
    if (isZero && (groups[7] === 0 || groups[7] === 1)) return true; // :: and ::1
    const isMapped = groups.slice(0, 5).every((g) => g === 0) && groups[5] === 0xffff;
    if (isMapped) {
      const a = (groups[6] >> 8) & 0xff;
      const b = groups[6] & 0xff;
      const c = (groups[7] >> 8) & 0xff;
      const d = groups[7] & 0xff;
      return isBlockedIpv4(`${a}.${b}.${c}.${d}`);
    }
    // NAT64 well-known (64:ff9b::/96) and local-use (64:ff9b:1::/48)
    if (groups[0] === 0x0064 && groups[1] === 0xff9b) return true;
    // 6to4 (2002::/16) and Teredo (2001:0000::/32)
    if (groups[0] === 0x2002) return true;
    if (groups[0] === 0x2001 && groups[1] === 0x0000) return true;
    // Link-local fe80::/10, ULA fc00::/7, Multicast ff00::/8
    if ((groups[0] & 0xffc0) === 0xfe80) return true;
    if ((groups[0] & 0xfe00) === 0xfc00) return true;
    if ((groups[0] & 0xff00) === 0xff00) return true;
    return false;
  }
  return true;
}

async function assertSafePublicUrl(rawUrl, allowedDomains) {
  let parsed;
  try {
    parsed = new URL(String(rawUrl));
  } catch {
    throw new Error("Invalid URL");
  }
  if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
    throw new Error(`Blocked URL protocol: ${parsed.protocol}`);
  }
  const hostname = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, "");
  if (!hostname || hostname === "localhost" || hostname.endsWith(".localhost") || hostname.endsWith(".internal")) {
    throw new Error(`Blocked local hostname: ${hostname}`);
  }
  if (!matchesDomain(hostname, allowedDomains)) {
    throw new Error(`Domain not allowed by manifest: ${hostname}`);
  }
  if (net.isIP(hostname)) {
    if (isBlockedIp(hostname)) {
      throw new Error(`Blocked private or metadata IP: ${hostname}`);
    }
    return parsed;
  }
  const records = await dns.lookup(hostname, { all: true, verbatim: true });
  if (!records || records.length === 0) {
    throw new Error(`DNS resolution failed for ${hostname}`);
  }
  for (const rec of records) {
    if (isBlockedIp(rec.address)) {
      throw new Error(`Blocked resolved private/metadata IP for ${hostname}`);
    }
  }
  return parsed;
}

function deepCloneJson(value, fallback) {
  try {
    return value === undefined ? fallback : JSON.parse(JSON.stringify(value));
  } catch {
    return fallback;
  }
}

async function performSafeFetch(allowedDomains, url, options, state) {
  state.fetchCalls += 1;
  if (state.fetchCalls > MAX_FETCH_CALLS) {
    state.networkError = true;
    throw new Error(`Fetch call limit exceeded (${MAX_FETCH_CALLS})`);
  }
  let parsed;
  try {
    parsed = await assertSafePublicUrl(url, allowedDomains);
  } catch (err) {
    state.networkError = true;
    throw err;
  }
  const method = String(options?.method || "GET").toUpperCase();
  const headers = {};
  if (options?.headers && typeof options.headers === "object") {
    for (const [k, v] of Object.entries(options.headers)) {
      headers[String(k)] = String(v);
    }
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 8000);
  try {
    const resp = await globalThis.fetch(parsed.toString(), {
      method,
      headers,
      body: options?.body !== undefined ? options.body : undefined,
      redirect: "manual",
      signal: controller.signal,
    });
    if (resp.status >= 300 && resp.status < 400) {
      state.networkError = true;
      throw new Error(`Blocked HTTP redirect (${resp.status})`);
    }
    const rawBuf = Buffer.from(await resp.arrayBuffer());
    if (rawBuf.length > MAX_RESPONSE_BYTES) {
      state.networkError = true;
      throw new Error("Response exceeds 2 MB sandbox limit");
    }
    const respHeaders = {};
    resp.headers.forEach((v, k) => {
      respHeaders[k] = v;
    });
    return {
      ok: resp.ok,
      status: resp.status,
      statusText: resp.statusText,
      url: resp.url,
      headers: respHeaders,
      bodyText: rawBuf.toString("utf8"),
    };
  } catch (err) {
    state.networkError = true;
    throw err;
  } finally {
    clearTimeout(timer);
  }
}

async function main() {
  const raw = await readStdin();
  const payload = JSON.parse(raw || "{}");
  const allowedDomains = collectAllowedDomains(payload.manifest);
  const state = {
    logs: [],
    storage: deepCloneJson(payload.storage, {}),
    mutations: { playlists: [], library: [], playback: [] },
    networkError: false,
    fetchCalls: 0,
  };
  const activeTimers = new Map();
  let ctl = null;

  function hostBridge(op, argJson) {
    try {
      const arg = argJson ? JSON.parse(argJson) : {};
      if (op === "log") {
        if (state.logs.length < MAX_LOGS) {
          state.logs.push(`[${String(arg.level || "info")}] ${String(arg.message || "").slice(0, 300)}`);
        }
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "storage.get") {
        const k = String(arg.key || "");
        const val = Object.prototype.hasOwnProperty.call(state.storage, k) ? state.storage[k] : arg.defaultValue;
        return JSON.stringify({ ok: true, value: val });
      }
      if (op === "storage.set") {
        state.storage[String(arg.key || "")] = deepCloneJson(arg.value, null);
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "storage.remove") {
        delete state.storage[String(arg.key || "")];
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "storage.all") {
        return JSON.stringify({ ok: true, value: deepCloneJson(state.storage, {}) });
      }
      if (op === "mutate.library") {
        state.mutations.library.push(deepCloneJson(arg, {}));
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "mutate.playlists") {
        state.mutations.playlists.push(deepCloneJson(arg, {}));
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "mutate.playback") {
        state.mutations.playback.push(deepCloneJson(arg, {}));
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "timer.set") {
        const tid = Number(arg.id);
        const delay = Math.min(Math.max(0, Number(arg.ms) || 0), HOOK_TIMEOUT_MS);
        const handle = setTimeout(() => {
          activeTimers.delete(tid);
          if (ctl) ctl.fireTimer(tid);
        }, delay);
        activeTimers.set(tid, handle);
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "timer.clear") {
        const tid = Number(arg.id);
        const handle = activeTimers.get(tid);
        if (handle) {
          clearTimeout(handle);
          activeTimers.delete(tid);
        }
        return JSON.stringify({ ok: true, value: null });
      }
      if (op === "fetch") {
        const fid = Number(arg.id);
        performSafeFetch(allowedDomains, arg.url, arg.options, state).then(
          (res) => {
            if (ctl) ctl.resolveFetch(fid, true, JSON.stringify(res));
          },
          (err) => {
            if (ctl) ctl.resolveFetch(fid, false, JSON.stringify({ error: String(err?.message || err) }));
          }
        );
        return JSON.stringify({ ok: true, value: null });
      }
      return JSON.stringify({ ok: false, error: `Unknown bridge op: ${op}` });
    } catch (err) {
      return JSON.stringify({ ok: false, error: String(err?.message || err) });
    }
  }

  const globals = Object.create(null);
  globals.__mhBridge = hostBridge;
  globals.__mhInitJson = JSON.stringify({
    settings: deepCloneJson(payload.settings, {}),
    locale: String(payload.locale || "en"),
    hostContext: deepCloneJson(payload.hostContext, {}),
  });

  const context = vm.createContext(globals, { codeGeneration: { strings: false, wasm: false } });
  ctl = vm.runInContext(INNER_PRELUDE_JS, context, { filename: "prelude.js", timeout: SYNC_TIMEOUT_MS });

  const code = String(payload.code || "");
  const script = new vm.Script(code, { filename: String(payload.manifest?.main || "main.js") });
  script.runInContext(context, { timeout: SYNC_TIMEOUT_MS });

  const hookName = String(payload.hook || "").trim();
  const inputJson = JSON.stringify(deepCloneJson(payload.input, {}));

  const hookOutcome = await new Promise((resolve) => {
    const timer = setTimeout(() => {
      state.networkError = true;
      resolve({ outcome: "timeout", json: JSON.stringify({ error: `Hook '${hookName}' timed out` }) });
    }, HOOK_TIMEOUT_MS);
    ctl.runHook(hookName, inputJson, (outcome, outJson) => {
      clearTimeout(timer);
      resolve({ outcome, json: outJson });
    });
  });

  for (const handle of activeTimers.values()) clearTimeout(handle);
  activeTimers.clear();

  if (hookOutcome.outcome === "error" || hookOutcome.outcome === "timeout") {
    const errObj = JSON.parse(hookOutcome.json || "{}");
    const message = String(errObj.error || "Extension error");
    writeAndExit(
      {
        ok: false,
        network: state.networkError || /domain|blocked|dns|fetch|redirect|timed out|abort|ssrf|network/i.test(message),
        outcome: "error",
        result: null,
        error: message.slice(0, 300),
      },
      1
    );
    return;
  }

  writeAndExit(
    {
      ok: true,
      network: false,
      outcome: hookOutcome.outcome,
      result: hookOutcome.json ? JSON.parse(hookOutcome.json) : null,
      storage: state.storage,
      logs: state.logs,
      mutations: state.mutations,
    },
    0
  );
}

main().catch((err) => {
  const message = err?.message ? String(err.message) : String(err);
  writeAndExit(
    {
      ok: false,
      network: /domain|blocked|dns|fetch|redirect|timed out|abort|ssrf|network/i.test(message),
      outcome: "error",
      result: null,
      error: message.slice(0, 300),
    },
    1
  );
});
