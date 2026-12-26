// SPDX-License-Identifier: GPL-3.0-only
/**
 * Isolated Node.js VM sandbox host for hermes_music / Music Extension API v1.
 *
 * Contract: reads one JSON payload on stdin and writes one JSON response on stdout.
 * Enforces strict frozen globals (no process/require/fs/child_process), execution
 * timeouts, manifest network allowlisting, and SSRF protection blocking loopback,
 * link-local, RFC1918, CGNAT, ULA, and cloud metadata addresses.
 */

import dns from "node:dns/promises";
import net from "node:net";
import vm from "node:vm";

const SYNC_TIMEOUT_MS = 5000;
const HOOK_TIMEOUT_MS = 10000;
const MAX_FETCH_CALLS = 16;
const MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
const MAX_LOGS = 50;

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
    const direct = [
      manifest.network,
      manifest.allowed_domains,
      manifest.permissions && manifest.permissions.network,
    ];
    for (const list of direct) {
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

function isBlockedIp(rawIp) {
  const ip = String(rawIp || "").trim().toLowerCase().replace(/^\[|\]$/g, "");
  const version = net.isIP(ip);
  if (version === 4) return isBlockedIpv4(ip);
  if (version === 6) {
    if (ip === "::" || ip === "::1") return true;
    const mapped = ip.match(/^::ffff:(\d+\.\d+\.\d+\.\d+)$/i);
    if (mapped) return isBlockedIpv4(mapped[1]);
    if (ip.startsWith("fe8") || ip.startsWith("fe9") || ip.startsWith("fea") || ip.startsWith("feb")) return true;
    if (ip.startsWith("fc") || ip.startsWith("fd")) return true;
    if (ip.startsWith("ff")) return true;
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

function createSafeFetch(allowedDomains, onNetworkError) {
  let calls = 0;
  return async function sandboxFetch(url, options = {}) {
    calls += 1;
    if (calls > MAX_FETCH_CALLS) {
      onNetworkError();
      throw new Error(`Fetch call limit exceeded (${MAX_FETCH_CALLS})`);
    }
    let parsed;
    try {
      parsed = await assertSafePublicUrl(url, allowedDomains);
    } catch (err) {
      onNetworkError();
      throw err;
    }
    const method = String((options && options.method) || "GET").toUpperCase();
    const headers = {};
    if (options && options.headers && typeof options.headers === "object") {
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
        body: options && options.body !== undefined ? options.body : undefined,
        redirect: "manual",
        signal: controller.signal,
      });
      if (resp.status >= 300 && resp.status < 400) {
        onNetworkError();
        throw new Error(`Blocked HTTP redirect (${resp.status})`);
      }
      const rawBuf = Buffer.from(await resp.arrayBuffer());
      if (rawBuf.length > MAX_RESPONSE_BYTES) {
        onNetworkError();
        throw new Error("Response exceeds 2 MB sandbox limit");
      }
      const bodyText = rawBuf.toString("utf8");
      const respHeaders = {};
      resp.headers.forEach((v, k) => {
        respHeaders[k] = v;
      });
      return Object.freeze({
        ok: resp.ok,
        status: resp.status,
        statusText: resp.statusText,
        url: resp.url,
        headers: Object.freeze(respHeaders),
        text: async () => bodyText,
        json: async () => JSON.parse(bodyText),
      });
    } catch (err) {
      onNetworkError();
      throw err;
    } finally {
      clearTimeout(timer);
    }
  };
}

function deepCloneJson(value, fallback) {
  try {
    return value === undefined ? fallback : JSON.parse(JSON.stringify(value));
  } catch {
    return fallback;
  }
}

function createSandboxContext(payload, state) {
  const logs = state.logs;
  const storageObj = state.storage;
  const mutations = state.mutations;
  const allowedDomains = collectAllowedDomains(payload.manifest);
  const safeFetch = createSafeFetch(allowedDomains, () => {
    state.networkError = true;
  });
  const pushLog = (level, args) => {
    if (logs.length >= MAX_LOGS) return;
    const msg = args.map((a) => (typeof a === "string" ? a : JSON.stringify(a))).join(" ");
    logs.push(`[${level}] ${msg.slice(0, 300)}`);
  };

  const sandboxConsole = Object.freeze({
    log: (...args) => pushLog("info", args),
    info: (...args) => pushLog("info", args),
    warn: (...args) => pushLog("warn", args),
    error: (...args) => pushLog("error", args),
  });

  const hooks = Object.create(null);
  const moduleObj = { exports: Object.create(null) };
  const apiObj = Object.freeze({
    settings: Object.freeze(deepCloneJson(payload.settings, {})),
    storage: Object.freeze({
      get: (k, d = null) => (Object.prototype.hasOwnProperty.call(storageObj, k) ? storageObj[k] : d),
      set: (k, v) => {
        storageObj[String(k)] = deepCloneJson(v, null);
      },
      remove: (k) => {
        delete storageObj[String(k)];
      },
      all: () => deepCloneJson(storageObj, {}),
    }),
    locale: String(payload.locale || "en"),
    hostContext: Object.freeze(deepCloneJson(payload.hostContext, {})),
    fetch: safeFetch,
    log: (...args) => pushLog("info", args),
    on: (name, fn) => {
      if (typeof fn === "function") hooks[String(name)] = fn;
    },
    mutate: Object.freeze({
      saveTrack: (track) => mutations.library.push({ op: "save", track: deepCloneJson(track, {}) }),
      removeTrack: (trackId) => mutations.library.push({ op: "remove", trackId: String(trackId) }),
      addPlaylist: (op) => mutations.playlists.push(deepCloneJson(op, {})),
      playback: (cmd) => mutations.playback.push(deepCloneJson(cmd, {})),
    }),
  });

  const sandboxGlobals = Object.create(null);
  sandboxGlobals.Object = Object;
  sandboxGlobals.Array = Array;
  sandboxGlobals.String = String;
  sandboxGlobals.Number = Number;
  sandboxGlobals.Boolean = Boolean;
  sandboxGlobals.JSON = JSON;
  sandboxGlobals.Math = Math;
  sandboxGlobals.Date = Date;
  sandboxGlobals.RegExp = RegExp;
  sandboxGlobals.Map = Map;
  sandboxGlobals.Set = Set;
  sandboxGlobals.Promise = Promise;
  sandboxGlobals.Error = Error;
  sandboxGlobals.TypeError = TypeError;
  sandboxGlobals.RangeError = RangeError;
  sandboxGlobals.URL = URL;
  sandboxGlobals.URLSearchParams = URLSearchParams;
  sandboxGlobals.TextEncoder = TextEncoder;
  sandboxGlobals.TextDecoder = TextDecoder;
  sandboxGlobals.encodeURIComponent = encodeURIComponent;
  sandboxGlobals.decodeURIComponent = decodeURIComponent;
  sandboxGlobals.parseInt = parseInt;
  sandboxGlobals.parseFloat = parseFloat;
  sandboxGlobals.isNaN = isNaN;
  sandboxGlobals.isFinite = isFinite;
  sandboxGlobals.console = sandboxConsole;
  sandboxGlobals.fetch = safeFetch;
  sandboxGlobals.api = apiObj;
  sandboxGlobals.module = moduleObj;
  sandboxGlobals.exports = moduleObj.exports;
  sandboxGlobals.registerHook = (name, fn) => {
    if (typeof fn === "function") hooks[String(name)] = fn;
  };
  sandboxGlobals.setTimeout = (fn, ms) => {
    const delay = Math.min(Math.max(0, Number(ms) || 0), HOOK_TIMEOUT_MS);
    return setTimeout(fn, delay);
  };
  sandboxGlobals.clearTimeout = clearTimeout;
  // Explicitly shadow host escapes so scripts cannot probe them.
  sandboxGlobals.process = undefined;
  sandboxGlobals.require = undefined;
  sandboxGlobals.Buffer = undefined;
  sandboxGlobals.global = undefined;
  sandboxGlobals.Function = undefined;
  sandboxGlobals.eval = undefined;

  return {
    context: vm.createContext(sandboxGlobals, { codeGeneration: { strings: false, wasm: false } }),
    hooks,
    moduleObj,
    apiObj,
  };
}

const V2_FACET_HOOKS = Object.freeze([
  "onAudioSearch",
  "onAudioResolveStream",
  "onMediaBrowse",
  "onMediaResolveStream",
  "onConnectorCards",
]);

const HOOK_ALIASES = Object.freeze({
  onAudioSearch: ["search", "audioSearch"],
  onAudioResolveStream: ["resolveStream", "stream", "audioStream"],
  onMediaBrowse: ["browse", "mediaBrowse"],
  onMediaResolveStream: ["resolveMediaStream", "mediaStream", "resolveStream"],
  onConnectorCards: ["connectorCards", "cards", "homeShelves"],
});

function lookupHook(name, hooks, moduleObj) {
  if (typeof hooks[name] === "function") return hooks[name];
  const exp = moduleObj.exports;
  if (exp && typeof exp === "object") {
    if (typeof exp[name] === "function") return exp[name];
    if (exp.hooks && typeof exp.hooks[name] === "function") return exp.hooks[name];
    if (typeof exp.default === "object" && exp.default && typeof exp.default[name] === "function") {
      return exp.default[name];
    }
  }
  return null;
}

function resolveHookFn(hookName, hooks, moduleObj) {
  const direct = lookupHook(hookName, hooks, moduleObj);
  if (direct) return direct;
  const aliases = HOOK_ALIASES[hookName] || [];
  for (const alias of aliases) {
    const found = lookupHook(alias, hooks, moduleObj);
    if (found) return found;
  }
  if (V2_FACET_HOOKS.includes(hookName)) {
    const exp = moduleObj.exports;
    if (exp && typeof exp === "object" && typeof exp.run === "function") return exp.run;
    if (typeof exp === "function") return exp;
    return null;
  }
  const exp = moduleObj.exports;
  if (exp && typeof exp === "object" && typeof exp.run === "function") return exp.run;
  if (typeof exp === "function") return exp;
  return null;
}

async function main() {
  const raw = await readStdin();
  const payload = JSON.parse(raw || "{}");
  const state = {
    logs: [],
    storage: deepCloneJson(payload.storage, {}),
    mutations: { playlists: [], library: [], playback: [] },
    networkError: false,
  };

  const { context, hooks, moduleObj, apiObj } = createSandboxContext(payload, state);
  const code = String(payload.code || "");
  const script = new vm.Script(code, { filename: String(payload.manifest?.main || "main.js") });
  script.runInContext(context, { timeout: SYNC_TIMEOUT_MS });

  const hookName = String(payload.hook || "").trim();
  const fn = resolveHookFn(hookName, hooks, moduleObj);
  if (!fn) {
    process.stdout.write(
      JSON.stringify({
        ok: true,
        network: false,
        outcome: "not-found",
        result: null,
        storage: state.storage,
        logs: state.logs,
        mutations: state.mutations,
      })
    );
    return;
  }

  const input = deepCloneJson(payload.input, {});
  const hookTimer = { id: null };
  const result = await Promise.race([
    Promise.resolve().then(() => fn(input, apiObj, hookName)),
    new Promise((_, reject) => {
      hookTimer.id = setTimeout(() => {
        state.networkError = true;
        reject(new Error(`Hook '${hookName}' timed out`));
      }, HOOK_TIMEOUT_MS);
    }),
  ]);
  if (hookTimer.id) clearTimeout(hookTimer.id);

  process.stdout.write(
    JSON.stringify({
      ok: true,
      network: false,
      outcome: result === null || result === undefined ? "empty" : "found",
      result: deepCloneJson(result, null),
      storage: state.storage,
      logs: state.logs,
      mutations: state.mutations,
    })
  );
}

main().catch((err) => {
  const message = err && err.message ? String(err.message) : String(err);
  process.stdout.write(
    JSON.stringify({
      ok: false,
      network: /domain|blocked|dns|fetch|redirect|timed out|abort|ssrf|network/i.test(message),
      outcome: "error",
      result: null,
      error: message.slice(0, 300),
    })
  );
});
