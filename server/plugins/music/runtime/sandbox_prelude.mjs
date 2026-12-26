// SPDX-License-Identifier: GPL-3.0-only
/**
 * Inner-realm bootstrap executed strictly inside the guest Node.js VM context.
 * Wraps the serialized JSON host bridge so guest code never receives any
 * outer-realm object or function whose `.constructor` can access host `Function`.
 */

export const INNER_PRELUDE_JS = `"use strict";
(function () {
  const _rawBridge = globalThis.__mhBridge;
  const _initJson = globalThis.__mhInitJson;
  delete globalThis.__mhBridge;
  delete globalThis.__mhInitJson;

  const _JSON = JSON;
  const _Object = Object;
  const _Promise = Promise;
  const _Error = Error;
  const _String = String;
  const _Number = Number;

  const _init = _JSON.parse(_initJson);
  const _hooks = _Object.create(null);
  const _pendingFetches = _Object.create(null);
  const _timers = _Object.create(null);
  let _nextFetchId = 1;
  let _nextTimerId = 1;

  function _call(op, payload) {
    const raw = _rawBridge(op, _JSON.stringify(payload === undefined ? null : payload));
    const parsed = _JSON.parse(raw);
    if (!parsed.ok) throw new _Error(_String(parsed.error || "Host bridge error"));
    return parsed.value;
  }

  function _safeFetch(url, options) {
    const id = _nextFetchId++;
    return new _Promise(function (resolve, reject) {
      _pendingFetches[id] = { resolve: resolve, reject: reject };
      try {
        _call("fetch", { id: id, url: _String(url), options: options || {} });
      } catch (err) {
        delete _pendingFetches[id];
        reject(new _Error(_String(err && err.message || err)));
      }
    });
  }

  function _pushLog(level, args) {
    const parts = [];
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      parts.push(typeof a === "string" ? a : _JSON.stringify(a));
    }
    _call("log", { level: level, message: parts.join(" ") });
  }

  const _console = _Object.freeze({
    log: function () { _pushLog("info", arguments); },
    info: function () { _pushLog("info", arguments); },
    warn: function () { _pushLog("warn", arguments); },
    error: function () { _pushLog("error", arguments); },
  });

  const _storage = _Object.freeze({
    get: function (k, d) {
      return _call("storage.get", { key: _String(k), defaultValue: d === undefined ? null : d });
    },
    set: function (k, v) {
      _call("storage.set", { key: _String(k), value: v === undefined ? null : v });
    },
    remove: function (k) {
      _call("storage.remove", { key: _String(k) });
    },
    all: function () {
      return _call("storage.all", {});
    },
  });

  const _mutate = _Object.freeze({
    saveTrack: function (track) { _call("mutate.library", { op: "save", track: track || {} }); },
    removeTrack: function (trackId) { _call("mutate.library", { op: "remove", trackId: _String(trackId) }); },
    addPlaylist: function (op) { _call("mutate.playlists", op || {}); },
    playback: function (cmd) { _call("mutate.playback", cmd || {}); },
  });

  const _api = _Object.freeze({
    settings: _Object.freeze(_init.settings || {}),
    storage: _storage,
    locale: _String(_init.locale || "en"),
    hostContext: _Object.freeze(_init.hostContext || {}),
    fetch: _safeFetch,
    log: function () { _pushLog("info", arguments); },
    on: function (name, fn) { if (typeof fn === "function") _hooks[_String(name)] = fn; },
    mutate: _mutate,
  });

  const _module = { exports: _Object.create(null) };
  globalThis.console = _console;
  globalThis.fetch = _safeFetch;
  globalThis.api = _api;
  globalThis.module = _module;
  globalThis.exports = _module.exports;
  globalThis.registerHook = function (name, fn) { if (typeof fn === "function") _hooks[_String(name)] = fn; };
  globalThis.setTimeout = function (fn, ms) {
    if (typeof fn !== "function") return 0;
    const id = _nextTimerId++;
    _timers[id] = fn;
    _call("timer.set", { id: id, ms: _Number(ms) || 0 });
    return id;
  };
  globalThis.clearTimeout = function (id) {
    delete _timers[id];
    _call("timer.clear", { id: _Number(id) || 0 });
  };

  globalThis.process = undefined;
  globalThis.require = undefined;
  globalThis.Buffer = undefined;
  globalThis.global = undefined;
  globalThis.Function = undefined;
  globalThis.eval = undefined;

  const V2_FACET_HOOKS = ["onAudioSearch", "onAudioResolveStream", "onMediaBrowse", "onMediaResolveStream", "onConnectorCards"];
  const HOOK_ALIASES = {
    onAudioSearch: ["search", "audioSearch"],
    onAudioResolveStream: ["resolveStream", "stream", "audioStream"],
    onMediaBrowse: ["browse", "mediaBrowse"],
    onMediaResolveStream: ["resolveMediaStream", "mediaStream", "resolveStream"],
    onConnectorCards: ["connectorCards", "cards", "homeShelves"],
  };

  function _lookupHook(name) {
    if (typeof _hooks[name] === "function") return _hooks[name];
    const exp = _module.exports;
    if (exp && typeof exp === "object") {
      if (typeof exp[name] === "function") return exp[name];
      if (exp.hooks && typeof exp.hooks[name] === "function") return exp.hooks[name];
      if (exp.default && typeof exp.default === "object" && typeof exp.default[name] === "function") {
        return exp.default[name];
      }
    }
    return null;
  }

  function _resolveHook(hookName) {
    const direct = _lookupHook(hookName);
    if (direct) return direct;
    const aliases = HOOK_ALIASES[hookName] || [];
    for (let i = 0; i < aliases.length; i++) {
      const found = _lookupHook(aliases[i]);
      if (found) return found;
    }
    if (V2_FACET_HOOKS.indexOf(hookName) >= 0) {
      const exp = _module.exports;
      if (exp && typeof exp === "object" && typeof exp.run === "function") return exp.run;
      if (typeof exp === "function") return exp;
      return null;
    }
    const exp = _module.exports;
    if (exp && typeof exp === "object" && typeof exp.run === "function") return exp.run;
    if (typeof exp === "function") return exp;
    return null;
  }

  return _Object.freeze({
    resolveFetch: function (id, ok, jsonStr) {
      const slot = _pendingFetches[id];
      if (!slot) return;
      delete _pendingFetches[id];
      const data = _JSON.parse(jsonStr);
      if (!ok) {
        slot.reject(new _Error(_String(data.error || "Fetch failed")));
        return;
      }
      const bodyText = _String(data.bodyText || "");
      slot.resolve(_Object.freeze({
        ok: Boolean(data.ok),
        status: _Number(data.status),
        statusText: _String(data.statusText || ""),
        url: _String(data.url || ""),
        headers: _Object.freeze(data.headers || {}),
        text: function () { return _Promise.resolve(bodyText); },
        json: function () { return _Promise.resolve().then(function () { return _JSON.parse(bodyText); }); },
      }));
    },
    fireTimer: function (id) {
      const fn = _timers[id];
      if (!fn) return;
      delete _timers[id];
      fn();
    },
    runHook: function (hookName, inputJson, doneCb) {
      const fn = _resolveHook(_String(hookName));
      if (!fn) {
        doneCb("not-found", "null");
        return;
      }
      const input = _JSON.parse(inputJson);
      _Promise.resolve().then(function () {
        return fn(input, _api, _String(hookName));
      }).then(function (result) {
        const out = result === undefined ? "null" : _JSON.stringify(result);
        doneCb(result === null || result === undefined ? "empty" : "found", out);
      }, function (err) {
        doneCb("error", _JSON.stringify({ error: _String(err && err.message || err) }));
      });
    },
  });
})();
`;
