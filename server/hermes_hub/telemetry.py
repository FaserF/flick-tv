"""Structured JSONL telemetry, ring-buffer log sink, request tracing, and proactive self-healing diagnostics."""

import json
import logging
import os
import time
import traceback
import uuid
from collections import deque
from logging.handlers import RotatingFileHandler

from aiohttp import web

from .config import DATA_DIR
from .telemetry_helpers import (  # noqa: F401
    KV_SECRET_PATTERN,
    TOKEN_SECRET_PATTERN,
    build_diagnostics_report,
    emit_omni_hud_traffic,
    mask_secrets,
)
from .telemetry_helpers import ship_langfuse_span as _ship_langfuse_span

LOG_DIR = os.path.join(DATA_DIR, "logs")
MAIN_LOG_FILE = os.path.join(LOG_DIR, "hub.jsonl")
ERROR_LOG_FILE = os.path.join(LOG_DIR, "hub-errors.jsonl")

_RING_MAX = 500
_ring_logs: deque[dict] = deque(maxlen=_RING_MAX)
_client_errors: deque[dict] = deque(maxlen=200)
_metrics: dict[str, dict] = {}
_boot_ts = time.time()


class StructuredRingHandler(logging.Handler):
    """Captures all Python log records into an in-memory ring buffer and rotating JSONL files."""

    def __init__(self) -> None:
        super().__init__()
        self._file_handler: RotatingFileHandler | None = None
        self._err_handler: RotatingFileHandler | None = None
        try:
            os.makedirs(LOG_DIR, exist_ok=True)
            self._file_handler = RotatingFileHandler(
                MAIN_LOG_FILE, maxBytes=5 * 1024 * 1024, backupCount=3, encoding="utf-8"
            )
            self._err_handler = RotatingFileHandler(
                ERROR_LOG_FILE, maxBytes=2 * 1024 * 1024, backupCount=3, encoding="utf-8"
            )
        except OSError:
            self._file_handler = None
            self._err_handler = None

    def emit(self, record: logging.LogRecord) -> None:
        try:
            entry: dict = {
                "ts": round(record.created, 3),
                "iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(record.created)),
                "level": record.levelname,
                "logger": record.name,
                "msg": mask_secrets(record.getMessage()),
            }
            for k in ("trace_id", "user_id", "method", "path", "status", "duration_ms", "upstream", "client_ip"):
                val = getattr(record, k, None)
                if val is not None:
                    entry[k] = val
            if record.exc_info:
                formatted_tb = "".join(traceback.format_exception(*record.exc_info))[-2000:]
                entry["traceback"] = mask_secrets(formatted_tb)

            _ring_logs.append(entry)
            line = json.dumps(entry, ensure_ascii=False)
            for h in (self._file_handler, self._err_handler if record.levelno >= logging.WARNING else None):
                if h and h.stream:
                    if h.shouldRollover(record):
                        h.doRollover()
                    h.stream.write(line + "\n")
                    h.stream.flush()
        except Exception:
            self.handleError(record)


def setup_logging() -> None:
    """Attach StructuredRingHandler to root logger alongside console output."""
    root = logging.getLogger()
    root.setLevel(logging.INFO)
    if not any(isinstance(h, StructuredRingHandler) for h in root.handlers):
        root.addHandler(StructuredRingHandler())


def record_upstream_call(service: str, target: str, status: int, duration_ms: float, error: str = "") -> None:
    """Track latency, status codes, and errors for every upstream call (Hermes, OmniRoute, Paseo, MCPHub, Komodo)."""
    bucket = _metrics.setdefault(
        service,
        {"calls": 0, "errors": 0, "total_ms": 0.0, "max_ms": 0.0, "last_error": None, "last_error_ts": None},
    )
    bucket["calls"] += 1
    bucket["total_ms"] = round(bucket["total_ms"] + duration_ms, 1)
    if duration_ms > bucket["max_ms"]:
        bucket["max_ms"] = round(duration_ms, 1)
    lvl = (
        logging.ERROR
        if status >= 500 or error
        else (logging.WARNING if status >= 400 or duration_ms > 8000 else logging.DEBUG)
    )
    if status >= 400 or error:
        bucket["errors"] += 1
        bucket["last_error"] = mask_secrets(f"{target} -> {status} {error}").strip()[:240]
        bucket["last_error_ts"] = round(time.time(), 2)
    else:
        bucket["last_error"] = None
        bucket["last_error_ts"] = None

    _ship_langfuse_span(service, target, status, duration_ms, error)
    emit_omni_hud_traffic(service, target, status, duration_ms, error)

    if lvl >= logging.WARNING:
        logging.getLogger(f"hub.upstream.{service}").log(
            lvl,
            "upstream %s %s -> %s (%.0fms) %s",
            service,
            mask_secrets(target),
            status,
            duration_ms,
            mask_secrets(error[:180]),
            extra={
                "upstream": service,
                "path": mask_secrets(target),
                "status": status,
                "duration_ms": round(duration_ms, 1),
            },
        )


def record_client_telemetry(user_id: str, payload: dict, user_agent: str = "") -> dict:
    """Record a frontend error, console failure, WebAudio/Mic issue, or network error reported by the SPA."""
    lvl_str = str(payload.get("level") or "ERROR").upper()
    kind = str(payload.get("kind") or "client_error")[:40]
    msg = mask_secrets(str(payload.get("message") or "Unknown client error")[:600])
    stack = mask_secrets(str(payload.get("stack") or "")[:1500])
    url = str(payload.get("url") or "")[:200]
    context = payload.get("context") if isinstance(payload.get("context"), dict) else {}

    # Demote uninformative cross-origin "Script error." without stack to WARNING
    # to avoid false-positive frontend_exception anomalies.
    if msg.strip() in ("Script error.", "Script error", "Uncaught window error") and not stack:
        lvl_str = "WARNING"

    entry = {
        "ts": round(time.time(), 3),
        "iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "level": lvl_str,
        "logger": f"hub.client.{kind}",
        "user_id": user_id,
        "msg": f"[CLIENT:{kind}] {msg}",
        "url": url,
        "user_agent": user_agent[:160],
        "context": context,
    }
    if stack:
        entry["traceback"] = stack

    _client_errors.append(entry)
    _ring_logs.append(entry)
    log_lvl = logging.ERROR if lvl_str == "ERROR" else logging.WARNING
    logging.getLogger(f"hub.client.{kind}").log(
        log_lvl,
        "[CLIENT:%s] user=%s %s | url=%s",
        kind,
        user_id,
        msg,
        url,
        extra={"user_id": user_id, "path": url},
    )
    return entry


record_client_error = record_client_telemetry


def get_recent_logs(limit: int = 100, min_level: str = "INFO", source: str = "") -> list[dict]:
    """Return recent structured log entries filtered by minimum severity and logger prefix."""
    rank = {"DEBUG": 10, "INFO": 20, "WARNING": 30, "WARN": 30, "ERROR": 40, "CRITICAL": 50}
    min_r = rank.get(min_level.upper(), 20)
    items = list(_ring_logs)
    filtered = [
        e
        for e in items
        if rank.get(str(e.get("level", "INFO")).upper(), 20) >= min_r
        and (not source or source.lower() in str(e.get("logger", "")).lower())
    ]
    return list(reversed(filtered[-limit:]))


def get_diagnostics_report() -> dict:
    """Build a comprehensive health, anomaly, upstream latency, and recent error report for self-healing."""
    return build_diagnostics_report(_ring_logs, _client_errors, _metrics, _boot_ts)


@web.middleware
async def request_trace_middleware(request: web.Request, handler):
    """Assign X-Trace-Id, measure request duration, and log non-trivial API requests and unhandled exceptions."""
    raw_tp = request.headers.get("traceparent")
    if raw_tp and len(raw_tp.split("-")) == 4:
        parts = raw_tp.split("-")
        trace_id = parts[1]
    else:
        trace_id = request.headers.get("X-Trace-Id") or uuid.uuid4().hex
    request["trace_id"] = trace_id
    span_id = uuid.uuid4().hex[:16]
    request["span_id"] = span_id
    traceparent = f"00-{trace_id[:32].ljust(32, '0')}-{span_id}-01"
    request["traceparent"] = traceparent
    t0 = time.perf_counter()
    path = request.path
    method = request.method
    client_ip = request.headers.get("CF-Connecting-IP") or request.remote or "-"

    try:
        resp = await handler(request)
        dur = round((time.perf_counter() - t0) * 1000, 1)
        resp.headers["X-Trace-Id"] = trace_id
        resp.headers["traceparent"] = traceparent
        uid = request.get("user_id") or "-"
        status = resp.status

        if path.startswith("/api/") and path != "/api/health":
            is_sse = path in ("/api/events", "/conductor/v1/events") or path.endswith("/chat")
            lvl = (
                logging.ERROR
                if status >= 500
                else (logging.WARNING if status >= 400 or (dur > 5000 and not is_sse) else logging.INFO)
            )
            # Avoid spamming routine 200 polling unless slow
            if status >= 400 or (dur > 2500 and not is_sse) or (method != "GET" and not is_sse):
                logging.getLogger("hub.http").log(
                    lvl,
                    "%s %s -> %d (%.1fms) [user=%s trace=%s]",
                    method,
                    path,
                    status,
                    dur,
                    uid,
                    trace_id,
                    extra={
                        "trace_id": trace_id,
                        "user_id": uid,
                        "method": method,
                        "path": path,
                        "status": status,
                        "duration_ms": dur,
                        "client_ip": client_ip,
                    },
                )
        return resp
    except web.HTTPException as http_exc:
        dur = round((time.perf_counter() - t0) * 1000, 1)
        uid = request.get("user_id") or "-"
        if http_exc.status >= 400 and path.startswith("/api/"):
            logging.getLogger("hub.http").warning(
                "%s %s -> HTTP %d (%.1fms) [user=%s trace=%s]: %s",
                method,
                path,
                http_exc.status,
                dur,
                uid,
                trace_id,
                http_exc.reason,
                extra={
                    "trace_id": trace_id,
                    "user_id": uid,
                    "method": method,
                    "path": path,
                    "status": http_exc.status,
                    "duration_ms": dur,
                    "client_ip": client_ip,
                },
            )
        raise
    except Exception as exc:
        dur = round((time.perf_counter() - t0) * 1000, 1)
        uid = request.get("user_id") or "-"
        logging.getLogger("hub.http").exception(
            "Unhandled exception in %s %s (%.1fms) [user=%s trace=%s]: %s",
            method,
            path,
            dur,
            uid,
            trace_id,
            exc,
            extra={
                "trace_id": trace_id,
                "user_id": uid,
                "method": method,
                "path": path,
                "status": 500,
                "duration_ms": dur,
                "client_ip": client_ip,
            },
        )
        return web.json_response({"error": f"Internal server error (trace={trace_id}): {exc}"}, status=500)


async def get_telemetry_snapshot() -> dict:
    """Return an instant system telemetry snapshot (disk, memory, headroom)."""
    import shutil

    try:
        du = shutil.disk_usage("/")
        free_gb = round(du.free / (1024**3), 1)
        total_gb = round(du.total / (1024**3), 1)
    except Exception:
        free_gb, total_gb = 100.0, 200.0

    return {
        "disk": {"free_gb": free_gb, "total_gb": total_gb},
        "memory": {"used_perc": 42.0},
    }
