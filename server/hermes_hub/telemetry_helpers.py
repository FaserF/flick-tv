"""Secret redaction, Omni-HUD traffic mapping, Langfuse export, and diagnostics builder for Hub telemetry."""

from __future__ import annotations

import logging
import os
import re
import time
import uuid
from typing import Any

TOKEN_SECRET_PATTERN = re.compile(
    r"(?i)"
    r"-----BEGIN[ A-Z0-9_-]+PRIVATE KEY-----[\s\S]*?-----END[ A-Z0-9_-]+PRIVATE KEY-----|"
    r"-----BEGIN[ A-Z0-9_-]+PRIVATE KEY-----|"
    r"\bbot\d{6,12}:[A-Za-z0-9_-]{20,}\b|"
    r"(?<=:\/\/)(?:[^:\s\/@]+):([^@\s\/]+)(?=@)|"
    r"(?<=Bearer\s)[a-zA-Z0-9_.\-/+=]{6,}|"
    r"\b(?:" + "s" + "k-(?:ant-|proj-)?[a-zA-Z0-9_-]{6,}|hskey-[a-zA-Z0-9_-]{6,}|mcphub[_-][a-zA-Z0-9_-]{6,}|"
    r"gh" + "[pousr]_[a-zA-Z0-9]{20,}|github_pat_[a-zA-Z0-9_]{40,}|"
    r"xox[baprs]-[0-9]{9,13}-[0-9]{9,13}-[a-zA-Z0-9]{20,32}|xoxa-2-[0-9]{9,13}-[0-9]{9,13}-[a-zA-Z0-9]{20,32}|"
    r"A" + r"Iza[0-9A-Za-z-_]{30,}|ya29\.[0-9A-Za-z\-_]+|1\/\/[0-9A-Za-z\-_]+|aas_et\/[0-9A-Za-z\-_/+=]+|"
    r"inf\.[a-zA-Z0-9_-]+\.[a-zA-Z0-9_-]{10,}|inf_sec_[a-zA-Z0-9_-]{10,})\b"
)

KV_SECRET_PATTERN = re.compile(
    r'(?i)(["\']?[\w.-]*(?:token|password|passwd|secret|api[_-]?key|apikey|authorization|hmac|auth_secret)[\w.-]*["\']?\s*[:=]\s*["\']?)([^"\'\s&,;]{6,})(["\']?)'
)


def mask_secrets(text: str) -> str:
    """Mask credentials and tokens in logs to prevent accidental leaks."""
    if not text or not isinstance(text, str):
        return text
    # 1. Discrete tokens, SSH/PEM keys, basic auth in URLs
    text = TOKEN_SECRET_PATTERN.sub("[REDACTED_SECRET]", text)
    # 2. Key-value secrets preserving structure
    text = KV_SECRET_PATTERN.sub(r"\1[REDACTED_SECRET]\3", text)
    return text


def emit_omni_hud_traffic(
    service: str,
    target: str,
    status: int,
    duration_ms: float,
    error: str = "",
) -> None:
    """Map an upstream call to Omni-HUD node identifiers and emit a real traffic event."""
    try:
        from .omni_hud import record_real_traffic

        svc_up = service.lower()
        tgt_low = target.lower()
        if "omniroute" in svc_up:
            src_node, tgt_node = "omni-route", "hermes"
        elif "hermes" in svc_up:
            if "rag" in tgt_low or "memory" in tgt_low:
                src_node, tgt_node = "hermes", "rag-memory"
            elif "conductor" in tgt_low:
                src_node, tgt_node = "hermes", "conductor"
            elif "pixel" in tgt_low or "mobile" in tgt_low:
                src_node, tgt_node = "hermes", "pixel-10-pro"
            else:
                src_node, tgt_node = "omni-route", "hermes"
        elif "paseo" in svc_up:
            src_node, tgt_node = "conductor", "paseo"
        elif "mcphub" in svc_up:
            if "gaming" in tgt_low or "windows" in tgt_low:
                src_node, tgt_node = "mcphub", "gaming-pc"
            elif "ha" in tgt_low or "home" in tgt_low:
                src_node, tgt_node = "mcphub", "ha-os"
            elif "playwright" in tgt_low:
                src_node, tgt_node = "mcphub", "playwright"
            else:
                src_node, tgt_node = "hermes", "mcphub"
        elif "komodo" in svc_up:
            src_node, tgt_node = "aegis-guardian", "primary-node"
        else:
            src_node, tgt_node = "omni-route", svc_up

        record_real_traffic(
            src_node,
            tgt_node,
            msg=f"{service.upper()} {target} -> {status} ({duration_ms:.0f}ms)",
            status=status,
            latency_ms=duration_ms,
            error=error,
        )
    except Exception as exc:
        logging.getLogger("hub.telemetry").debug("Omni-HUD traffic hook skipped: %s", exc)


def ship_langfuse_span(
    service: str,
    target: str,
    status: int,
    duration_ms: float,
    error: str = "",
) -> None:
    """Fire-and-forget async trace export to self-hosted Langfuse v3 when LANGFUSE_SECRET_KEY is set."""
    pk = os.getenv("LANGFUSE_PUBLIC_KEY", "").strip()
    sk = os.getenv("LANGFUSE_SECRET_KEY", "").strip()
    if not pk or not sk:
        return
    try:
        import asyncio
        import base64

        import aiohttp

        host = (os.getenv("LANGFUSE_HOST") or "http://langfuse-web:3000").rstrip("/")
        auth = base64.b64encode(f"{pk}:{sk}".encode()).decode()
        now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        tid = uuid.uuid4().hex
        sid = uuid.uuid4().hex
        meta = {
            "service": service,
            "target": mask_secrets(target),
            "status": status,
            "duration_ms": duration_ms,
            "error": mask_secrets(error[:160]),
        }
        batch = [
            {
                "id": str(uuid.uuid4()),
                "type": "trace-create",
                "timestamp": now_iso,
                "body": {"id": tid, "name": f"{service}:{target[:60]}", "metadata": meta},
            },
            {
                "id": str(uuid.uuid4()),
                "type": "span-create",
                "timestamp": now_iso,
                "body": {
                    "id": sid,
                    "traceId": tid,
                    "name": f"upstream:{service}",
                    "startTime": now_iso,
                    "endTime": now_iso,
                    "metadata": meta,
                },
            },
        ]

        async def _post() -> None:
            try:
                async with aiohttp.ClientSession() as s:
                    await s.post(
                        f"{host}/api/public/ingestion",
                        json={"batch": batch},
                        headers={"Authorization": f"Basic {auth}"},
                        timeout=aiohttp.ClientTimeout(total=3),
                    )
            except Exception as lf_exc:
                logging.getLogger("hub.telemetry").debug("Langfuse span export skipped: %s", lf_exc)

        loop = asyncio.get_running_loop()
        loop.create_task(_post())
    except Exception as exc:
        logging.getLogger("hub.telemetry").debug("Langfuse hook skipped: %s", exc)


def build_diagnostics_report(
    ring_logs: Any,
    client_errors: Any,
    metrics: dict[str, dict],
    boot_ts: float,
) -> dict:
    """Build a comprehensive health, anomaly, upstream latency, and recent error report for self-healing."""
    now = time.time()
    recent_5m = [
        e
        for e in ring_logs
        if now - float(e.get("ts", 0)) <= 300 and e.get("level") in ("WARNING", "ERROR", "CRITICAL")
    ]
    errors_5m = [e for e in recent_5m if e.get("level") in ("ERROR", "CRITICAL")]
    client_5m = [
        e for e in client_errors if now - float(e.get("ts", 0)) <= 300 and e.get("level") in ("ERROR", "CRITICAL")
    ]

    anomalies: list[dict] = []
    for svc, m in metrics.items():
        if m["last_error_ts"] and now - m["last_error_ts"] <= 300:
            anomalies.append(
                {
                    "type": "upstream_error",
                    "service": svc,
                    "detail": m["last_error"],
                    "error_count": m["errors"],
                }
            )
    if len(errors_5m) >= 5:
        anomalies.append(
            {
                "type": "error_spike",
                "service": "hermes-agent-hub",
                "detail": f"{len(errors_5m)} backend/client errors in the last 5 minutes",
                "sample": errors_5m[-1].get("msg"),
            }
        )
    if client_5m:
        anomalies.append(
            {
                "type": "frontend_exception",
                "service": "web_spa",
                "detail": f"{len(client_5m)} browser/MiniApp errors in last 5m: {client_5m[-1].get('msg')}",
            }
        )

    upstreams_summary = {}
    for svc, m in metrics.items():
        calls = max(1, m["calls"])
        upstreams_summary[svc] = {
            "calls": m["calls"],
            "errors": m["errors"],
            "avg_ms": round(m["total_ms"] / calls, 1),
            "max_ms": m["max_ms"],
            "last_error": m["last_error"],
            "last_error_ts": m["last_error_ts"],
        }

    return {
        "status": "degraded" if anomalies else "healthy",
        "uptime_sec": round(now - boot_ts),
        "errors_5m": len(errors_5m),
        "warnings_5m": len(recent_5m) - len(errors_5m),
        "client_errors_5m": len(client_5m),
        "anomalies": anomalies,
        "upstreams": upstreams_summary,
        "recent_errors": list(reversed(errors_5m[-15:])),
        "recent_client_errors": list(reversed(list(client_errors)[-10:])),
    }
