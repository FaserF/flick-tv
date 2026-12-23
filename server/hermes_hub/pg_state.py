"""PostgreSQL 18 unified state store with JSON fallback & authenticated encryption."""

from __future__ import annotations

import asyncio
import base64
import hashlib
import hmac
import json
import logging
import os
import secrets
import time
from typing import Any

from .config import POSTGRES_URL, SESSION_SECRET

try:
    import asyncpg  # type: ignore[import-not-found]
except ImportError:
    asyncpg = None

try:
    from cryptography.fernet import Fernet, InvalidToken  # type: ignore[import-not-found]
except ImportError:
    Fernet = None  # type: ignore[assignment]
    InvalidToken = Exception  # type: ignore[assignment]

log = logging.getLogger("hub.pg_state")
_ENC_PREFIX = "enc:v1:"
_ENC_FALLBACK_PREFIX = "enc:fb1:"

_POOL: Any = None
_PG_CACHE: dict[str, dict[str, Any]] = {}
_PENDING_TASKS: set[asyncio.Task[Any]] = set()

# Tracked Data Files migrated automatically on first PG startup
_BOOTSTRAP_FILES: dict[str, str] = {}


def register_state_file(namespace: str, filepath: str) -> None:
    """Register a JSON state file for automatic PostgreSQL bootstrap migration."""
    _BOOTSTRAP_FILES[namespace] = filepath


def _fernet_instance() -> Any | None:
    if Fernet is None:
        return None
    digest = hashlib.sha256(b"hermes-hub-vault-v1:" + SESSION_SECRET).digest()
    return Fernet(base64.urlsafe_b64encode(digest))


def encrypt_secret(plaintext: str) -> str:
    """Encrypt sensitive credentials at rest using HKDF/SHA-256 derived Fernet AEAD."""
    raw = str(plaintext or "")
    if not raw:
        return ""
    if raw.startswith((_ENC_PREFIX, _ENC_FALLBACK_PREFIX)):
        return raw
    f = _fernet_instance()
    if f is not None:
        token = f.encrypt(raw.encode("utf-8")).decode("ascii")
        return f"{_ENC_PREFIX}{token}"
    # Deterministic stdlib stream-cipher fallback + HMAC tag if cryptography absent
    nonce = secrets.token_bytes(16)
    enc_key = hashlib.sha256(b"hermes-ctr:" + SESSION_SECRET + nonce).digest()
    mac_key = hashlib.sha256(b"hermes-mac:" + SESSION_SECRET).digest()
    data = raw.encode("utf-8")
    stream = bytearray()
    counter = 0
    while len(stream) < len(data):
        stream.extend(hashlib.sha256(enc_key + counter.to_bytes(4, "big")).digest())
        counter += 1
    cipher = bytes(b ^ k for b, k in zip(data, stream[: len(data)], strict=True))
    mac = hmac.new(mac_key, nonce + cipher, hashlib.sha256).digest()
    blob = base64.urlsafe_b64encode(nonce + mac + cipher).decode("ascii")
    return f"{_ENC_FALLBACK_PREFIX}{blob}"


def decrypt_secret(value: str) -> str:
    """Decrypt stored credentials transparently, preserving legacy plaintext strings."""
    raw = str(value or "")
    if not raw:
        return ""
    if raw.startswith(_ENC_PREFIX):
        f = _fernet_instance()
        if f is None:
            log.warning("cryptography unavailable to decrypt Fernet secret")
            return ""
        try:
            return f.decrypt(raw[len(_ENC_PREFIX) :].encode("ascii")).decode("utf-8")
        except (InvalidToken, ValueError) as exc:
            log.warning("Secret decryption failed: %s", exc)
            return ""
    if raw.startswith(_ENC_FALLBACK_PREFIX):
        try:
            blob = base64.urlsafe_b64decode(raw[len(_ENC_FALLBACK_PREFIX) :].encode("ascii"))
            nonce, mac, cipher = blob[:16], blob[16:48], blob[48:]
            mac_key = hashlib.sha256(b"hermes-mac:" + SESSION_SECRET).digest()
            expected = hmac.new(mac_key, nonce + cipher, hashlib.sha256).digest()
            if not hmac.compare_digest(mac, expected):
                return ""
            enc_key = hashlib.sha256(b"hermes-ctr:" + SESSION_SECRET + nonce).digest()
            stream = bytearray()
            counter = 0
            while len(stream) < len(cipher):
                stream.extend(hashlib.sha256(enc_key + counter.to_bytes(4, "big")).digest())
                counter += 1
            return bytes(b ^ k for b, k in zip(cipher, stream[: len(cipher)], strict=True)).decode("utf-8")
        except (ValueError, UnicodeDecodeError) as exc:
            log.warning("Fallback secret decryption failed: %s", exc)
            return ""
    return raw


def _read_disk_json(path: str) -> dict[str, Any]:
    if not path or not os.path.isfile(path):
        return {}
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError) as exc:
        log.warning("Failed reading state file %s: %s", path, exc)
        return {}


def _write_disk_json(path: str, data: dict[str, Any]) -> None:
    if not path:
        return
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = f"{path}.tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
    except OSError as exc:
        if _POOL is not None:
            log.warning("Disk fallback write failed for %s (PG18 active): %s", path, exc)
            return
        raise


async def _upsert_pg(namespace: str, data: dict[str, Any]) -> None:
    if _POOL is None:
        return
    payload_str = json.dumps(data, ensure_ascii=False)
    now = int(time.time())
    try:
        async with _POOL.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO jarvis_hub_state (namespace, doc_key, payload, updated_at)
                VALUES ($1, 'root', $2::jsonb, $3)
                ON CONFLICT (namespace, doc_key)
                DO UPDATE SET payload = EXCLUDED.payload, updated_at = EXCLUDED.updated_at
                """,
                namespace,
                payload_str,
                now,
            )
    except Exception as exc:
        log.warning("PostgreSQL upsert failed for %s: %s", namespace, exc)


def _schedule_pg_upsert(namespace: str, data: dict[str, Any]) -> None:
    if _POOL is None:
        return
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return
    task = loop.create_task(_upsert_pg(namespace, json.loads(json.dumps(data))))
    _PENDING_TASKS.add(task)
    task.add_done_callback(_PENDING_TASKS.discard)


def read_namespace_map(namespace: str, fallback_file: str) -> dict[str, Any]:
    """Read a Hub state namespace from PostgreSQL cache when active, or atomic JSON file."""
    if _POOL is not None and namespace in _PG_CACHE:
        cached = _PG_CACHE[namespace]
        return json.loads(json.dumps(cached)) if isinstance(cached, dict) else {}
    return _read_disk_json(fallback_file)


def write_namespace_map(namespace: str, fallback_file: str, data: dict[str, Any]) -> None:
    """Persist a Hub state namespace atomically to JSON fallback and asynchronously to PostgreSQL."""
    _write_disk_json(fallback_file, data)
    if _POOL is not None:
        _PG_CACHE[namespace] = json.loads(json.dumps(data))
        _schedule_pg_upsert(namespace, _PG_CACHE[namespace])


async def async_write_namespace_map(namespace: str, fallback_file: str, data: dict[str, Any]) -> None:
    """Persist synchronously to disk and await PostgreSQL commit immediately."""
    _write_disk_json(fallback_file, data)
    if _POOL is not None:
        snap = json.loads(json.dumps(data))
        _PG_CACHE[namespace] = snap
        await _upsert_pg(namespace, snap)


async def init_pg_state(dsn_override: str = "") -> bool:
    """Initialize asyncpg pool, create `jarvis_hub_state`, and migrate existing DATA_DIR JSON files."""
    global _POOL
    dsn = (dsn_override or os.getenv("POSTGRES_URL") or os.getenv("HERMES_PG_DSN") or POSTGRES_URL or "").strip()
    if not dsn or asyncpg is None:
        log.info(
            "PostgreSQL state disabled (%s) — using atomic DATA_DIR JSON storage",
            "no asyncpg" if asyncpg is None else "no DSN",
        )
        return False
    try:
        _POOL = await asyncpg.create_pool(dsn, min_size=1, max_size=5, timeout=5.0)
        async with _POOL.acquire() as conn:
            await conn.execute(
                """
                CREATE TABLE IF NOT EXISTS jarvis_hub_state (
                    namespace TEXT NOT NULL,
                    doc_key TEXT NOT NULL DEFAULT 'root',
                    payload JSONB NOT NULL,
                    updated_at BIGINT NOT NULL,
                    PRIMARY KEY (namespace, doc_key)
                );
                """
            )
            rows = await conn.fetch("SELECT namespace, payload FROM jarvis_hub_state WHERE doc_key = 'root'")
            for row in rows:
                raw = row["payload"]
                parsed = json.loads(raw) if isinstance(raw, str) else dict(raw)
                if isinstance(parsed, dict):
                    _PG_CACHE[str(row["namespace"])] = parsed

        # One-time migration of local JSON files not yet stored in PG18
        migrated = 0
        for ns, fpath in list(_BOOTSTRAP_FILES.items()):
            if ns not in _PG_CACHE:
                disk = _read_disk_json(fpath)
                if disk:
                    _PG_CACHE[ns] = disk
                    await _upsert_pg(ns, disk)
                    migrated += 1
        log.info("PostgreSQL 18 jarvis_hub_state active (%d cached, %d migrated)", len(_PG_CACHE), migrated)
        return True
    except Exception as exc:
        log.warning("PostgreSQL 18 connect failed (JSON fallback active): %s", exc)
        _POOL = None
        return False


def get_pg_pool() -> Any:
    """Return the active asyncpg connection pool, or None if disabled."""
    return _POOL


async def close_pg_state() -> None:
    """Flush pending writes and close the PostgreSQL pool cleanly."""
    global _POOL
    if _PENDING_TASKS:
        await asyncio.gather(*list(_PENDING_TASKS), return_exceptions=True)
        _PENDING_TASKS.clear()
    if _POOL is not None:
        try:
            await _POOL.close()
        except Exception as exc:
            log.debug("PostgreSQL pool close note: %s", exc)
        _POOL = None
    _PG_CACHE.clear()
