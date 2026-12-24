# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the isolated Node.js VM sandbox running hermes_music extensions."""

from __future__ import annotations

import asyncio
import os
import shutil

import pytest

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.hermes_hub.music_extensions_runtime import _exec_sandbox

HAS_NODE = shutil.which("node") is not None


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_executes_real_js_and_persists_storage() -> None:
    manifest = {
        "id": "org.example.hello",
        "name": "Hello Ext",
        "main": "main.js",
        "actions": [{"name": "lyrics.provide", "why": "Return sample lyrics"}],
    }
    code = """
    module.exports = {
      lyrics: async function(input, api) {
        const count = (api.storage.get("count", 0) || 0) + 1;
        api.storage.set("count", count);
        return { text: "Hello " + (input.title || "World"), count };
      }
    };
    """
    res = asyncio.run(_exec_sandbox(manifest, code, "lyrics", {"title": "Track"}, {}, {"count": 2}, "en"))
    assert res["ok"] is True
    assert res["outcome"] == "found"
    assert res["result"] == {"text": "Hello Track", "count": 3}
    assert res["storage"] == {"count": 3}


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_blocks_host_escape_globals() -> None:
    manifest = {
        "id": "org.example.escape",
        "name": "Escape Test",
        "main": "main.js",
        "actions": [{"name": "lyrics.provide", "why": "Check globals"}],
    }
    code = """
    module.exports = {
      probe: function() {
        return {
          hasProcess: typeof process !== "undefined",
          hasRequire: typeof require !== "undefined",
          hasBuffer: typeof Buffer !== "undefined",
          hasGlobal: typeof global !== "undefined",
          hasEval: typeof eval !== "undefined",
          hasFunction: typeof Function !== "undefined"
        };
      }
    };
    """
    res = asyncio.run(_exec_sandbox(manifest, code, "probe", {}, {}, {}, "en"))
    assert res["ok"] is True
    assert res["result"] == {
        "hasProcess": False,
        "hasRequire": False,
        "hasBuffer": False,
        "hasGlobal": False,
        "hasEval": False,
        "hasFunction": False,
    }


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_enforces_domain_allowlist_and_ssrf_block() -> None:
    manifest = {
        "id": "org.example.net",
        "name": "Net Test",
        "main": "main.js",
        "actions": [{"name": "network", "hosts": ["api.allowed.example"], "why": "Fetch lyrics"}],
    }
    code_unlisted = """
    module.exports = {
      fetchBlocked: async function(_input, api) {
        await api.fetch("https://evil.example.org/secret");
        return { leaked: true };
      }
    };
    """
    res = asyncio.run(_exec_sandbox(manifest, code_unlisted, "fetchBlocked", {}, {}, {}, "en"))
    assert res["ok"] is False
    assert res["network"] is True
    assert "not allowed" in res["error"].lower()

    wildcard_manifest = {
        "id": "org.example.ssrf",
        "name": "SSRF Test",
        "main": "main.js",
        "actions": [{"name": "network", "hosts": ["*"], "why": "Public web access"}],
    }
    code_ssrf = """
    module.exports = {
      probeSsrf: async function(input, api) {
        await api.fetch(input.url);
        return { reached: true };
      }
    };
    """
    for blocked_url in (
        "http://127.0.0.1:8080/health",
        "http://169.254.169.254/latest/meta-data/",
        "http://" + "10." + "0.0.1/",
        "http://[::1]:8090/",
    ):
        ssrf_res = asyncio.run(
            _exec_sandbox(wildcard_manifest, code_ssrf, "probeSsrf", {"url": blocked_url}, {}, {}, "en")
        )
        assert ssrf_res["ok"] is False, f"Expected SSRF block for {blocked_url}"
        assert ssrf_res["network"] is True


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_times_out_infinite_loop() -> None:
    manifest = {
        "id": "org.example.loop",
        "name": "Loop Test",
        "main": "main.js",
        "actions": [{"name": "lyrics.provide", "why": "Loop guard"}],
    }
    code = "while (true) {}"
    res = asyncio.run(_exec_sandbox(manifest, code, "lyrics", {}, {}, {}, "en"))
    assert res["ok"] is False
    assert "timed out" in res["error"].lower()
