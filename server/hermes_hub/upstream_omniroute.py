"""OmniRoute upstream client mixin (models, combos, LLM, streaming, STT, TTS, quotas)."""

from __future__ import annotations

import json
import logging
import time

import aiohttp

from . import config as cfg
from .endpoints import report_endpoint_failure, report_endpoint_success
from .omniroute_quotas import parse_omniroute_quotas
from .telemetry import record_upstream_call

log = logging.getLogger("hub.upstream")

OMNIROUTE_STREAM_TIMEOUT = aiohttp.ClientTimeout(total=300, connect=5, sock_read=60)
OMNIROUTE_AUDIO_TIMEOUT = aiohttp.ClientTimeout(total=45, connect=5, sock_read=40)


class OmniRouteMixin:
    """Mixin providing OmniRoute (:20128) LLM, streaming, audio, and quota endpoints."""

    http: aiohttp.ClientSession | None

    def _omni_headers(self) -> dict[str, str]:
        headers = {"Authorization": f"Bearer {cfg.OMNIROUTE_KEY}"} if cfg.OMNIROUTE_KEY else {}
        headers["x-omniroute-key"] = cfg.OMNIROUTE_KEY or ""
        return headers

    def _omni_admin_headers(self) -> dict[str, str]:
        key = cfg.OMNIROUTE_ADMIN_KEY or cfg.OMNIROUTE_KEY
        headers = {"Authorization": f"Bearer {key}"} if key else {}
        headers["x-omniroute-key"] = key or ""
        return headers

    async def omniroute_models(self) -> list[dict]:
        """Fetch available models and cascades from OmniRoute /v1/models."""
        assert self.http is not None
        base_url = await self.get_url("omniroute", cfg.OMNIROUTE_URL)
        root_base = base_url.rsplit("/v1", 1)[0]
        try:
            async with self.http.get(
                f"{root_base}/v1/models", headers=self._omni_headers(), timeout=aiohttp.ClientTimeout(total=5)
            ) as resp:
                if resp.status < 400:
                    data = await resp.json(content_type=None)
                    report_endpoint_success("omniroute", base_url)
                    return data.get("data", []) if isinstance(data, dict) else []
        except Exception as exc:
            report_endpoint_failure("omniroute", base_url)
            log.warning("OmniRoute models fetch failed: %s", exc)
        return []

    async def omniroute_combos(self) -> list[dict]:
        """Fetch active combos dynamically from OmniRoute /api/combos."""
        assert self.http is not None
        base_url = await self.get_url("omniroute", cfg.OMNIROUTE_URL)
        root_base = base_url.rsplit("/v1", 1)[0]
        try:
            async with self.http.get(
                f"{root_base}/api/combos", headers=self._omni_admin_headers(), timeout=aiohttp.ClientTimeout(total=5)
            ) as resp:
                if resp.status < 400:
                    data = await resp.json(content_type=None)
                    report_endpoint_success("omniroute", base_url)
                    return data.get("combos", []) if isinstance(data, dict) else []
        except Exception as exc:
            report_endpoint_failure("omniroute", base_url)
            log.warning("OmniRoute combos fetch failed: %s", exc)
        return []

    async def llm(self, model: str, system: str, user: str, max_tokens: int = 500) -> str:
        from .upstream import UpstreamError

        assert self.http is not None
        payload = {
            "model": model,
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": user},
            ],
            "max_tokens": max_tokens,
            "temperature": 0.3,
        }
        base_url = await self.get_url("omniroute", cfg.OMNIROUTE_URL)
        t0 = time.perf_counter()
        headers = {**self._omni_headers(), "Content-Type": "application/json"}
        try:
            async with self.http.post(
                f"{base_url}/chat/completions",
                headers=headers,
                json=payload,
                timeout=aiohttp.ClientTimeout(total=30),
            ) as resp:
                data = await resp.json(content_type=None)
                dur = (time.perf_counter() - t0) * 1000
                if resp.status >= 400:
                    record_upstream_call("omniroute", f"llm:{model}", resp.status, dur, str(data)[:160])
                    raise UpstreamError(f"OmniRoute -> {resp.status}: {data}")
                record_upstream_call("omniroute", f"llm:{model}", resp.status, dur)
                report_endpoint_success("omniroute", base_url, dur)
                choices = data.get("choices", []) if isinstance(data, dict) else []
                if choices:
                    return choices[0].get("message", {}).get("content", "").strip()
                return ""
        except aiohttp.ClientError as exc:
            report_endpoint_failure("omniroute", base_url)
            record_upstream_call("omniroute", f"llm:{model}", 502, (time.perf_counter() - t0) * 1000, str(exc))
            raise UpstreamError(f"OmniRoute unreachable ({model}): {exc}") from exc

    async def omniroute_stream(
        self,
        prompt: str | list[dict],
        model: str | None = None,
        system_prompt: str | None = None,
        history: list[dict] | None = None,
        image_b64: str | None = None,
    ):
        """Stream chat completions from OmniRoute with automatic line-by-line SSE transformation."""
        from .upstream import UpstreamError

        assert self.http is not None
        use_model = model or ("chat-cascade" if image_b64 else "chat-cascade")
        sys_msg = system_prompt or (
            "You are Hermes, an executive AI assistant. Answer directly with hard facts in the first sentence. "
            "No filler or polite greetings. Use concise fragment-style bullet points and ground time-sensitive facts via tools."
        )
        msgs: list[dict] = [{"role": "system", "content": sys_msg}]
        if history:
            for m in history[-10:]:
                if m.get("role") in ("user", "assistant") and m.get("content"):
                    msgs.append({"role": m["role"], "content": str(m["content"])})
        if image_b64:
            img_url = image_b64 if image_b64.startswith("data:") else f"data:image/jpeg;base64,{image_b64}"
            user_content: str | list[dict] = [
                {
                    "type": "text",
                    "text": str(prompt)
                    if prompt
                    else "Was ist auf diesem Bildschirm zu sehen? Analysiere den Inhalt präzise.",
                },
                {"type": "image_url", "image_url": {"url": img_url}},
            ]
        else:
            user_content = prompt
        msgs.append({"role": "user", "content": user_content})
        payload = {"model": use_model, "stream": True, "messages": msgs}
        base_url = await self.get_url("omniroute", cfg.OMNIROUTE_URL)
        headers = {**self._omni_headers(), "Content-Type": "application/json"}
        async with self.http.post(
            f"{base_url}/chat/completions", headers=headers, json=payload, timeout=OMNIROUTE_STREAM_TIMEOUT
        ) as resp:
            if resp.status >= 400:
                err_text = await resp.text()
                raise UpstreamError(f"OmniRoute stream -> {resp.status}: {err_text[:160]}")
            async for line in resp.content:
                if not line:
                    continue
                decoded = line.decode("utf-8", errors="ignore").strip()
                if not decoded or decoded.startswith(":"):
                    continue
                if decoded.startswith("data: "):
                    raw_json = decoded[6:].strip()
                    if raw_json == "[DONE]":
                        yield b"data: [DONE]\n\n"
                        break
                    try:
                        parsed = json.loads(raw_json)
                        delta = parsed.get("choices", [{}])[0].get("delta", {}).get("content", "")
                        if delta:
                            yield f"event: message\ndata: {json.dumps({'delta': delta})}\n\n".encode()
                    except Exception:
                        continue

    async def stt(self, audio_bytes: bytes, filename: str = "speech.webm", content_type: str = "audio/webm") -> str:
        """Transcribe spoken audio via OmniRoute /v1/audio/transcriptions (stt-latest)."""
        from .calls import filter_stt_hallucination
        from .upstream import UpstreamError

        assert self.http is not None
        if len(audio_bytes) < 1200:
            return ""
        form = aiohttp.FormData()
        for k, v in [("model", cfg.STT_MODEL), ("language", "de"), ("temperature", "0")]:
            form.add_field(k, v)
        form.add_field("file", audio_bytes, filename=filename, content_type=content_type)
        t0 = time.perf_counter()
        async with self.http.post(
            f"{cfg.OMNIROUTE_URL}/audio/transcriptions",
            headers=self._omni_headers(),
            data=form,
            timeout=OMNIROUTE_AUDIO_TIMEOUT,
        ) as resp:
            data = await resp.json(content_type=None)
            dur = (time.perf_counter() - t0) * 1000
            if resp.status >= 400:
                record_upstream_call("omniroute", f"stt:{cfg.STT_MODEL}", resp.status, dur, str(data)[:160])
                raise UpstreamError(f"OmniRoute STT -> {resp.status}: {data}")
            raw_text = str(data.get("text") or "").strip()
            filtered = filter_stt_hallucination(raw_text)
            record_upstream_call("omniroute", f"stt:{cfg.STT_MODEL}", resp.status, dur)
            return filtered

    async def tts(self, text: str, voice: str = "") -> tuple[bytes, str]:
        """Synthesize natural speech via OmniRoute /v1/audio/speech (tts-latest)."""
        from .upstream import UpstreamError

        assert self.http is not None
        payload = {"model": cfg.TTS_MODEL, "input": text[:1600], "voice": voice or cfg.TTS_VOICE}
        t0 = time.perf_counter()
        async with self.http.post(
            f"{cfg.OMNIROUTE_URL}/audio/speech",
            headers={**self._omni_headers(), "Content-Type": "application/json"},
            json=payload,
            timeout=OMNIROUTE_AUDIO_TIMEOUT,
        ) as resp:
            dur = (time.perf_counter() - t0) * 1000
            if resp.status >= 400:
                err_txt = await resp.text()
                record_upstream_call("omniroute", f"tts:{cfg.TTS_MODEL}", resp.status, dur, err_txt[:160])
                raise UpstreamError(f"OmniRoute TTS -> {resp.status}: {err_txt}")
            body = await resp.read()
            record_upstream_call("omniroute", f"tts:{cfg.TTS_MODEL}", resp.status, dur)
            return body, resp.headers.get("Content-Type", "audio/mpeg")

    async def omniroute_quotas(self) -> dict:
        """Fetch live AGY, Gemini pool, and upstream quotas from OmniRoute."""
        assert self.http is not None
        base = await self.get_url("omniroute", cfg.OMNIROUTE_URL)
        root_base = base.rsplit("/v1", 1)[0]
        headers = self._omni_admin_headers()

        async def _get(path: str) -> dict:
            t0 = time.perf_counter()
            try:
                async with self.http.get(
                    f"{root_base}{path}", headers=headers, timeout=aiohttp.ClientTimeout(total=15)
                ) as r:
                    dur = (time.perf_counter() - t0) * 1000
                    record_upstream_call("omniroute", path, r.status, dur)
                    if r.status >= 400:
                        return {}
                    data = await r.json(content_type=None)
                    return data if isinstance(data, dict) else {}
            except Exception as exc:
                record_upstream_call("omniroute", path, 502, (time.perf_counter() - t0) * 1000, str(exc))
                log.warning("omniroute %s failed: %s", path, exc)
                return {}

        prov_res, lim_res, ana_res = (
            await _get("/api/providers"),
            await _get("/api/usage/provider-limits"),
            await _get("/api/usage/analytics?range=1d"),
        )
        return parse_omniroute_quotas(prov_res, lim_res, ana_res)
