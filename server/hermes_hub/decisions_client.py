"""Async Google Gemini Decisions API Client (`gemini-decision-2`).

Evaluates typed `noul`, `choice`, and `score` questions in a single prefill pass
with zero output tokens (`total_output_tokens == 0`, ~120-170ms latency).
Respects `vertex_credit_state.json` cutoff flags so callers fall back cleanly
to OmniRoute `auto/system1-router` if credit caps are active.
"""

from __future__ import annotations

import json
import logging
import os
import time
from pathlib import Path
from typing import Any

import aiohttp

from .telemetry import record_upstream_call

log = logging.getLogger("hub.decisions_client")

DECISIONS_ENDPOINT = os.getenv(
    "GEMINI_DECISIONS_URL",
    "https://generativelanguage.googleapis.com/v1beta/decisions",
)
DECISIONS_MODEL = os.getenv("GEMINI_DECISIONS_MODEL", "gemini-decision-2")
CREDIT_STATE_PATHS = (
    os.getenv("VERTEX_CREDIT_STATE_PATH", ""),
    os.path.join(os.getenv("HERMES_DATA_DIR", "/hermes-data"), "state", "vertex_credit_state.json"),
    "/opt/data/state/vertex_credit_state.json",
)


def _is_credit_cutoff_active() -> bool:
    for p in CREDIT_STATE_PATHS:
        if p and os.path.exists(p):
            try:
                data = json.loads(Path(p).read_text(encoding="utf-8"))
                if data.get("cutoff_active"):
                    return True
            except (OSError, ValueError):
                pass
    return False


def _get_api_key() -> str:
    return (
        os.getenv("GEMINI_DECISIONS_API_KEY") or os.getenv("GEMINI_API_KEY") or os.getenv("GOOGLE_API_KEY") or ""
    ).strip()


async def evaluate_decisions(
    input_content: str | list[dict[str, Any]],
    questions: dict[str, dict[str, Any]],
    *,
    timeout_s: float = 2.5,
    model: str | None = None,
) -> dict[str, Any] | None:
    """Evaluate typed questions via `POST /v1beta/decisions`.

    Returns parsed `{answers, usage, model, latency_ms}` or `None` when
    unconfigured, credit-capped, or upstream fails.
    """
    api_key = _get_api_key()
    if not api_key or not questions or _is_credit_cutoff_active():
        return None

    target_model = model or DECISIONS_MODEL
    payload = {"model": target_model, "input": input_content, "questions": questions}
    t0 = time.perf_counter()
    try:
        timeout = aiohttp.ClientTimeout(total=timeout_s)
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.post(
                DECISIONS_ENDPOINT,
                json=payload,
                headers={"x-goog-api-key": api_key, "Content-Type": "application/json"},
            ) as resp:
                latency_ms = round((time.perf_counter() - t0) * 1000, 1)
                if resp.status != 200:
                    err_txt = (await resp.text())[:200]
                    record_upstream_call("gemini_decisions", target_model, resp.status, latency_ms, error=err_txt)
                    log.debug("Decisions API HTTP %s: %s", resp.status, err_txt)
                    return None
                data = await resp.json()
                record_upstream_call("gemini_decisions", target_model, 200, latency_ms)
                return {
                    "answers": data.get("answers") or {},
                    "usage": data.get("usage") or {},
                    "model": target_model,
                    "latency_ms": latency_ms,
                }
    except Exception as exc:
        latency_ms = round((time.perf_counter() - t0) * 1000, 1)
        record_upstream_call("gemini_decisions", target_model, 502, latency_ms, error=str(exc)[:180])
        log.debug("Decisions API fallback triggered: %s", exc)
        return None
