"""Upstream clients: Hermes API server, Paseo MCP, Komodo, OmniRoute (LLM, STT, TTS)."""

import json
import logging
import time

import aiohttp

from . import config as cfg
from .endpoints import (
    report_endpoint_failure,
    report_endpoint_success,
    resolve_endpoint_url,
)
from .telemetry import record_upstream_call
from .upstream_cloudflare import CloudflareMemoryMixin
from .upstream_omniroute import (  # noqa: F401
    OMNIROUTE_AUDIO_TIMEOUT,
    OMNIROUTE_STREAM_TIMEOUT,
    OmniRouteMixin,
)

HERMES_KEY, HERMES_URL = cfg.HERMES_KEY, cfg.HERMES_URL
KOMODO_KEY, KOMODO_SECRET, KOMODO_URL = cfg.KOMODO_KEY, cfg.KOMODO_SECRET, cfg.KOMODO_URL
MCPHUB_TOKEN, MCPHUB_URL = cfg.MCPHUB_TOKEN, cfg.MCPHUB_URL
OMNIROUTE_KEY, OMNIROUTE_URL, OMNIROUTE_ADMIN_KEY = cfg.OMNIROUTE_KEY, cfg.OMNIROUTE_URL, cfg.OMNIROUTE_ADMIN_KEY
PASEO_KEY, PASEO_URL = cfg.PASEO_KEY, cfg.PASEO_URL
STT_MODEL, TTS_MODEL, TTS_VOICE = cfg.STT_MODEL, cfg.TTS_MODEL, cfg.TTS_VOICE

log = logging.getLogger("hub.upstream")

# Explicit timeout matrix per upstream provider
DEFAULT_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=5, sock_read=25)
HERMES_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=5, sock_read=25)
HERMES_STREAM_TIMEOUT = aiohttp.ClientTimeout(total=600, connect=5, sock_read=180)
PASEO_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=2, sock_read=25)
OMNIROUTE_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=3, sock_read=25)
MCPHUB_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=3, sock_read=25)
KOMODO_TIMEOUT = aiohttp.ClientTimeout(total=10, connect=2, sock_read=8)


class UpstreamError(RuntimeError):
    """Raised when an upstream service returns an error."""


class Upstream(OmniRouteMixin, CloudflareMemoryMixin):
    def __init__(self) -> None:
        self.http: aiohttp.ClientSession | None = None
        self._rpc_id = 0

    async def start(self) -> None:
        self.http = aiohttp.ClientSession(
            connector=aiohttp.TCPConnector(limit=100, limit_per_host=20, keepalive_timeout=60, ttl_dns_cache=300),
            timeout=DEFAULT_TIMEOUT,
        )

    async def close(self) -> None:
        if self.http and not self.http.closed:
            await self.http.close()

    async def get_url(self, name: str, default: str = "") -> str:
        return (await resolve_endpoint_url(name)) or default

    def _hermes_headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {HERMES_KEY}"} if HERMES_KEY else {}

    async def hermes(self, method: str, path: str, json_body: dict | None = None) -> dict:
        assert self.http is not None
        base_url = await self.get_url("hermes", HERMES_URL)
        t0, url = time.perf_counter(), f"{base_url}{path}"
        try:
            async with self.http.request(
                method, url, headers=self._hermes_headers(), json=json_body, timeout=HERMES_TIMEOUT
            ) as resp:
                raw_text = await resp.text()
                try:
                    data = json.loads(raw_text) if raw_text.strip() else {}
                except json.JSONDecodeError:
                    data = {"raw": raw_text[:200]}
                dur = (time.perf_counter() - t0) * 1000
                if resp.status >= 400:
                    record_upstream_call("hermes", path, resp.status, dur, str(data)[:160])
                    raise UpstreamError(f"Hermes {path} -> {resp.status}: {data}")
                record_upstream_call("hermes", path, resp.status, dur)
                report_endpoint_success("hermes", base_url, dur)
                return data if isinstance(data, dict) else {"data": data}
        except aiohttp.ClientError as exc:
            report_endpoint_failure("hermes", base_url)
            fallback = await self.get_url("hermes")
            if fallback and fallback != base_url:
                try:
                    async with self.http.request(
                        method,
                        f"{fallback}{path}",
                        headers=self._hermes_headers(),
                        json=json_body,
                        timeout=HERMES_TIMEOUT,
                    ) as resp:
                        raw_text = await resp.text()
                        data = json.loads(raw_text) if raw_text.strip() else {}
                        if resp.status < 400:
                            report_endpoint_success("hermes", fallback)
                            return data if isinstance(data, dict) else {"data": data}
                except Exception as fb_exc:
                    log.debug("Hermes fallback %s failed: %s", fallback, fb_exc)
            record_upstream_call("hermes", path, 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"Hermes unreachable ({path}): {exc}") from exc

    async def _ensure_hermes_session(self, base_url: str, session_id: str, title: str | None = None) -> None:
        """Create a Hermes session row on demand if streaming returned 404 session_not_found."""
        assert self.http is not None
        payload: dict[str, str] = {"id": session_id}
        if title:
            payload["title"] = title
        async with self.http.post(
            f"{base_url}/api/sessions",
            headers=self._hermes_headers(),
            json=payload,
            timeout=HERMES_TIMEOUT,
        ) as create_resp:
            if create_resp.status not in (200, 201, 409):
                err_body = await create_resp.text()
                raise UpstreamError(f"Hermes session create ({session_id}) -> {create_resp.status}: {err_body[:200]}")

    async def hermes_stream(self, session_id: str, message: str, model: str | None = None, profile: str | None = None):
        """Yield raw SSE chunks from Hermes /api/sessions/{id}/chat/stream (or multiplexed /p/{profile}/...).

        If a multiplexed profile endpoint returns HTTP 404 ``profile_unknown`` (single-profile Hermes),
        transparently falls back to the root session stream with a specialist hint prefix.
        If the session ID does not exist yet (HTTP 404 ``session_not_found``), creates it and retries once.
        """
        assert self.http is not None
        base_url = await self.get_url("hermes", HERMES_URL)
        t0 = time.perf_counter()
        payload = {"message": message, "model": model} if model else {"message": message}
        prefix = f"/p/{profile}" if profile else ""
        url = f"{base_url}{prefix}/api/sessions/{session_id}/chat/stream"
        fb_url = f"{base_url}/api/sessions/{session_id}/chat/stream"
        fb_payload = {
            "message": f"[Specialist: {profile}]\n{message}" if profile else message,
            **({"model": model} if model else {}),
        }
        try:
            async with self.http.post(
                url, headers=self._hermes_headers(), json=payload, timeout=HERMES_STREAM_TIMEOUT
            ) as resp:
                retry_url: str | None = None
                retry_payload: dict | None = None
                if resp.status == 404:
                    body = await resp.text()
                    if profile and "profile_unknown" in body:
                        log.info("Hermes profile '%s' unknown; falling back to root stream", profile)
                        retry_url, retry_payload = fb_url, fb_payload
                    elif "session_not_found" in body:
                        log.info("Hermes session '%s' missing; creating and retrying", session_id)
                        await self._ensure_hermes_session(
                            base_url, session_id, f"Specialist {profile}" if profile else f"Session {session_id}"
                        )
                        retry_url, retry_payload = url, payload
                    else:
                        dur = (time.perf_counter() - t0) * 1000
                        record_upstream_call("hermes", f"stream:{session_id}", resp.status, dur, body[:160])
                        raise UpstreamError(f"Hermes stream -> {resp.status}: {body[:200]}")
                elif resp.status >= 400:
                    body = await resp.text()
                    dur = (time.perf_counter() - t0) * 1000
                    record_upstream_call("hermes", f"stream:{session_id}", resp.status, dur, body[:160])
                    raise UpstreamError(f"Hermes stream -> {resp.status}: {body[:200]}")
                else:
                    report_endpoint_success("hermes", base_url)
                    async for chunk in resp.content.iter_any():
                        if chunk:
                            yield chunk
                    record_upstream_call("hermes", f"stream:{session_id}", 200, (time.perf_counter() - t0) * 1000)
                    return

            assert retry_url is not None and retry_payload is not None
            async with self.http.post(
                retry_url, headers=self._hermes_headers(), json=retry_payload, timeout=HERMES_STREAM_TIMEOUT
            ) as fb_resp:
                if fb_resp.status == 404 and retry_url == fb_url:
                    fb_body = await fb_resp.text()
                    if "session_not_found" in fb_body:
                        log.info("Hermes root session '%s' missing; creating and retrying", session_id)
                        await self._ensure_hermes_session(
                            base_url, session_id, f"Specialist {profile}" if profile else f"Session {session_id}"
                        )
                        async with self.http.post(
                            fb_url, headers=self._hermes_headers(), json=fb_payload, timeout=HERMES_STREAM_TIMEOUT
                        ) as retry_resp:
                            if retry_resp.status >= 400:
                                r_body = await retry_resp.text()
                                dur = (time.perf_counter() - t0) * 1000
                                record_upstream_call("hermes", f"stream:{session_id}", retry_resp.status, dur, r_body[:160])
                                raise UpstreamError(f"Hermes stream -> {retry_resp.status}: {r_body[:200]}")
                            report_endpoint_success("hermes", base_url)
                            async for chunk in retry_resp.content.iter_any():
                                if chunk:
                                    yield chunk
                            record_upstream_call("hermes", f"stream:{session_id}", 200, (time.perf_counter() - t0) * 1000)
                            return
                    dur = (time.perf_counter() - t0) * 1000
                    record_upstream_call("hermes", f"stream:{session_id}", fb_resp.status, dur, fb_body[:160])
                    raise UpstreamError(f"Hermes stream -> {fb_resp.status}: {fb_body[:200]}")
                if fb_resp.status >= 400:
                    fb_body = await fb_resp.text()
                    dur = (time.perf_counter() - t0) * 1000
                    record_upstream_call("hermes", f"stream:{session_id}", fb_resp.status, dur, fb_body[:160])
                    raise UpstreamError(f"Hermes stream -> {fb_resp.status}: {fb_body[:200]}")
                report_endpoint_success("hermes", base_url)
                async for chunk in fb_resp.content.iter_any():
                    if chunk:
                        yield chunk
                record_upstream_call("hermes", f"stream:{session_id}", 200, (time.perf_counter() - t0) * 1000)
        except aiohttp.ClientError as exc:
            report_endpoint_failure("hermes", base_url)
            record_upstream_call("hermes", f"stream:{session_id}", 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"Hermes stream failed: {exc}") from exc

    # ---------- Paseo MCP (:6767) ----------
    async def paseo(self, tool: str, arguments: dict | None = None, timeout: float = 30.0) -> dict | list | str:
        assert self.http is not None
        self._rpc_id += 1
        effective_timeout = (
            PASEO_TIMEOUT if timeout == 30.0 else aiohttp.ClientTimeout(total=timeout, connect=2, sock_read=timeout - 2)
        )
        base_url = await self.get_url("paseo", PASEO_URL)
        t0 = time.perf_counter()
        payload = {
            "jsonrpc": "2.0",
            "id": self._rpc_id,
            "method": "tools/call",
            "params": {"name": tool, "arguments": arguments or {}},
        }
        headers = {"Accept": "application/json, text/event-stream"}
        if PASEO_KEY:
            headers["Authorization"] = f"Bearer {PASEO_KEY}"
        try:
            async with self.http.post(
                f"{base_url}/mcp/agents", headers=headers, json=payload, timeout=effective_timeout
            ) as resp:
                raw = await resp.text()
                dur = (time.perf_counter() - t0) * 1000
                if resp.status >= 400:
                    record_upstream_call("paseo", tool, resp.status, dur, raw[:160])
                    raise UpstreamError(f"Paseo {tool} -> {resp.status}: {raw[:200]}")
                data = self._decode_paseo_raw(raw)
                record_upstream_call("paseo", tool, resp.status, dur)
                report_endpoint_success("paseo", base_url, dur)
        except aiohttp.ClientError as exc:
            report_endpoint_failure("paseo", base_url)
            fallback = await self.get_url("paseo")
            if fallback and fallback != base_url:
                try:
                    async with self.http.post(
                        f"{fallback}/mcp/agents", headers=headers, json=payload, timeout=effective_timeout
                    ) as resp:
                        raw = await resp.text()
                        if resp.status < 400:
                            report_endpoint_success("paseo", fallback)
                            data = self._decode_paseo_raw(raw)
                            return self._parse_paseo_msg(data, tool)
                except Exception as fb_exc:
                    log.debug("Hermes fallback %s failed: %s", fallback, fb_exc)
            record_upstream_call("paseo", tool, 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"Paseo unreachable ({tool}): {exc}") from exc
        return self._parse_paseo_msg(data, tool)

    def _decode_paseo_raw(self, raw: str) -> dict:
        s = raw.strip()
        if s.startswith("{"):
            return json.loads(s)
        for ln in reversed(s.splitlines()):
            p = ln.strip()
            if p.startswith("data:") and (p := p[5:].strip()).startswith("{"):
                return json.loads(p)
        return {}

    def _parse_paseo_msg(self, msg: dict, tool: str) -> dict | list | str:
        if "error" in msg:
            raise UpstreamError(f"Paseo {tool}: {msg['error']}")
        result = msg.get("result", {})
        if isinstance(result, dict) and isinstance(result.get("structuredContent"), (dict, list)):
            return result["structuredContent"]
        content = result.get("content", []) if isinstance(result, dict) else []
        if isinstance(content, list) and content and isinstance(content[0], dict):
            text = content[0].get("text", "")
            if isinstance(result, dict) and result.get("isError"):
                raise UpstreamError(f"Paseo {tool}: {text}")
            idx = text.find("{")
            try:
                return json.loads(text[idx:] if idx > 0 else text)
            except (json.JSONDecodeError, ValueError):
                return text
        return result

    # ---------- Komodo Core (:9120) ----------
    async def komodo(self, op_type: str, params: dict | None = None) -> list | dict:
        if not KOMODO_KEY or not KOMODO_SECRET:
            log.warning("KOMODO_KEY or KOMODO_SECRET not configured")
            return []
        assert self.http is not None
        base_url = await self.get_url("komodo", KOMODO_URL)
        t0 = time.perf_counter()
        is_write = any(w in op_type for w in ("Build", "Deploy", "Stop", "Start", "Restart", "Delete"))
        endpoint = "/execute" if is_write else "/read"
        payload = {"type": op_type, "params": params or {}}
        headers = {
            "X-Api-Key": KOMODO_KEY,
            "X-Api-Secret": KOMODO_SECRET,
            "Content-Type": "application/json",
        }
        try:
            async with self.http.post(
                f"{base_url}{endpoint}", headers=headers, json=payload, timeout=aiohttp.ClientTimeout(total=10)
            ) as resp:
                data = await resp.json(content_type=None)
                dur = (time.perf_counter() - t0) * 1000
                if resp.status >= 400:
                    record_upstream_call("komodo", op_type, resp.status, dur, str(data)[:160])
                    raise UpstreamError(f"Komodo {op_type} -> {resp.status}")
                record_upstream_call("komodo", op_type, resp.status, dur)
                report_endpoint_success("komodo", base_url, dur)
                return data if isinstance(data, (list, dict)) else []
        except aiohttp.ClientError as exc:
            report_endpoint_failure("komodo", base_url)
            record_upstream_call("komodo", op_type, 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"Komodo unreachable ({op_type}): {exc}") from exc

    # ---------- MCPHub (:3000) ----------
    async def mcphub_servers(self) -> list[dict]:
        """Fetch all MCPHub connectors and their live status/tool count."""
        assert self.http is not None
        base_url = await self.get_url("mcphub", MCPHUB_URL)
        t0 = time.perf_counter()
        headers = {"Authorization": f"Bearer {MCPHUB_TOKEN}", "x-access-token": MCPHUB_TOKEN} if MCPHUB_TOKEN else {}
        try:
            async with self.http.get(
                f"{base_url}/api/servers", headers=headers, timeout=aiohttp.ClientTimeout(total=15)
            ) as r:
                dur = (time.perf_counter() - t0) * 1000
                if r.status >= 400:
                    err = f"MCPHub /api/servers -> {r.status}"
                    record_upstream_call("mcphub", "/api/servers", r.status, dur, err)
                    raise UpstreamError(err)
                body = await r.json(content_type=None)
                raw = body.get("data", []) if isinstance(body, dict) else []
                out = []
                for s in raw if isinstance(raw, list) else []:
                    tools = s.get("tools") or []
                    out.append(
                        {
                            "name": s.get("name", "?"),
                            "status": s.get("status", "unknown"),
                            "enabled": s.get("enabled", True) is not False,
                            "tools_count": len(tools) if isinstance(tools, list) else 0,
                            "error": s.get("error"),
                        }
                    )
                record_upstream_call("mcphub", "/api/servers", 200, dur)
                report_endpoint_success("mcphub", base_url, dur)
                return sorted(out, key=lambda x: (x["status"] != "connected", x["name"]))
        except aiohttp.ClientError as exc:
            report_endpoint_failure("mcphub", base_url)
            fallback = await self.get_url("mcphub")
            if fallback and fallback != base_url:
                try:
                    async with self.http.get(
                        f"{fallback}/api/servers", headers=headers, timeout=aiohttp.ClientTimeout(total=15)
                    ) as r:
                        if r.status < 400:
                            report_endpoint_success("mcphub", fallback)
                            body = await r.json(content_type=None)
                            raw = body.get("data", []) if isinstance(body, dict) else []
                            return [{"name": s.get("name", "?"), "status": s.get("status", "unknown")} for s in raw]
                except Exception as fb_exc:
                    log.debug("Hermes fallback %s failed: %s", fallback, fb_exc)
            record_upstream_call("mcphub", "/api/servers", 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"MCPHub /api/servers: {exc}") from exc

    async def mcphub_call_tool(self, server: str, tool: str, arguments: dict | None = None) -> dict | list:
        """Call a specific tool on an MCPHub server."""
        assert self.http is not None
        base_url = await self.get_url("mcphub", MCPHUB_URL)
        t0 = time.perf_counter()
        headers = (
            {"Authorization": f"Bearer {MCPHUB_TOKEN}", "Content-Type": "application/json"}
            if MCPHUB_TOKEN
            else {"Content-Type": "application/json"}
        )
        tool_name = tool if tool.startswith(f"{server}-") else f"{server}-{tool}"
        url = f"{base_url}/api/tools/call/{tool_name}"
        try:
            async with self.http.post(url, headers=headers, json=arguments or {}, timeout=MCPHUB_TIMEOUT) as r:
                dur = (time.perf_counter() - t0) * 1000
                if r.status >= 400:
                    err = f"MCPHub call {tool_name} -> {r.status}"
                    record_upstream_call("mcphub", f"call:{tool_name}", r.status, dur, err)
                    raise UpstreamError(err)
                data = await r.json(content_type=None)
                record_upstream_call("mcphub", f"call:{tool_name}", 200, dur)
                report_endpoint_success("mcphub", base_url, dur)
                try:
                    from .omni_hud import push_omni_event

                    push_omni_event(
                        "MCPHUB",
                        server.upper(),
                        f"Executed tool {tool_name} ({dur:.1f}ms)",
                        "INFO",
                        latency_ms=dur,
                        protocol="MCP-HTTP",
                    )
                except Exception as hud_exc:
                    log.debug("Push omni event failed: %s", hud_exc)
                return data
        except aiohttp.ClientError as exc:
            report_endpoint_failure("mcphub", base_url)
            fallback = await self.get_url("mcphub")
            if fallback and fallback != base_url:
                try:
                    async with self.http.post(
                        f"{fallback}/api/tools/call/{tool_name}",
                        headers=headers,
                        json=arguments or {},
                        timeout=MCPHUB_TIMEOUT,
                    ) as r:
                        if r.status < 400:
                            report_endpoint_success("mcphub", fallback)
                            return await r.json(content_type=None)
                except Exception as fb_exc:
                    log.debug("Hermes fallback %s failed: %s", fallback, fb_exc)
            record_upstream_call("mcphub", f"call:{tool_name}", 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"MCPHub tool call {tool_name} failed: {exc}") from exc


upstream = Upstream()
