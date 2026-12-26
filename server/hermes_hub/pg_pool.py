"""Lightweight zero-dependency PostgreSQL v3 wire-protocol client with connection pooling.

Supports SCRAM-SHA-256, MD5, cleartext, and trust authentication using only Python's standard library.
Provides thread-safe `%s` / `%(name)s` parameterized queries, context-managed cursors, and automatic
connection reuse across `jarvis-hub`, `hermes`, and host scripts without needing C extensions.
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import logging
import os
import re
import secrets
import socket
import struct
import threading
import time
from pathlib import Path
from typing import Any

log = logging.getLogger("pg_pool")

_NAME_PARAM_RE = re.compile(r"%\(([a-zA-Z0-9_]+)\)s")


def resolve_pg_config(dbname: str = "hermes_memory") -> dict[str, Any]:
    """Resolve PostgreSQL connection parameters from environment or stack `.env`."""
    pwd = os.environ.get("PGPASSWORD") or os.environ.get("MCPHUB_POSTGRES_PASSWORD") or ""
    if not pwd:
        data_dir = os.environ.get("HUB_DATA_DIR") or os.environ.get("DATA_DIR") or "/data"
        env_candidates = [
            p
            for p in (
                os.environ.get("HUB_ENV_PATH", "").strip(),
                os.path.join(data_dir, ".env"),
                "/opt/data/.env",
                "/data/.env",
            )
            if p
        ]
        for env_path in env_candidates:
            p = Path(env_path)
            if p.exists():
                try:
                    for line in p.read_text(encoding="utf-8", errors="ignore").splitlines():
                        if line.startswith("MCPHUB_POSTGRES_PASSWORD="):
                            pwd = line.split("=", 1)[1].strip().strip("\"'")
                            break
                except OSError:
                    continue
            if pwd:
                break
    return {
        "hosts": [
            h
            for h in (
                os.environ.get("PGHOST"),
                "mcphub-postgres",
                "127.0.0.1",





            )
            if h
        ],
        "port": int(os.environ.get("PGPORT", "5432")),
        "user": os.environ.get("PGUSER", "mcphub"),
        "password": pwd,
        "dbname": dbname,
    }


def quote_pg_literal(val: Any) -> str:
    """Safely format a Python value as a PostgreSQL literal."""
    if val is None:
        return "NULL"
    if isinstance(val, bool):
        return "TRUE" if val else "FALSE"
    if isinstance(val, (int, float)):
        return str(val)
    if isinstance(val, (list, tuple)):
        s = "[" + ",".join(str(float(x)) for x in val) + "]"
        return "'" + s.replace("'", "''") + "'"
    s = str(val).replace("\x00", "")
    return "'" + s.replace("'", "''") + "'"


def format_pg_sql(sql: str, params: tuple[Any, ...] | list[Any] | dict[str, Any] | None = None) -> str:
    """Interpolate `%s` or `%(key)s` placeholders safely into SQL."""
    if not params:
        return sql
    if isinstance(params, dict):
        return _NAME_PARAM_RE.sub(lambda m: quote_pg_literal(params.get(m.group(1))), sql)
    parts = sql.split("%s")
    if len(parts) == 1:
        return sql
    out: list[str] = [parts[0]]
    for idx, val in enumerate(params):
        if idx + 1 < len(parts):
            out.append(quote_pg_literal(val))
            out.append(parts[idx + 1])
    return "".join(out)


class WirePGCursor:
    """DB-API 2.0 compatible cursor wrapper around WirePGConnection."""

    def __init__(self, conn: WirePGConnection) -> None:
        self._conn = conn
        self._rows: list[tuple[Any, ...]] = []
        self.rowcount: int = 0

    def __enter__(self) -> WirePGCursor:
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        pass

    def execute(self, sql: str, params: Any = None) -> WirePGCursor:
        query = format_pg_sql(sql, params)
        self._rows, self.rowcount = self._conn.simple_query(query)
        return self

    def fetchall(self) -> list[tuple[Any, ...]]:
        return list(self._rows)

    def fetchone(self) -> tuple[Any, ...] | None:
        return self._rows[0] if self._rows else None

    def close(self) -> None:
        pass


class WirePGConnection:
    """Pure-Python PostgreSQL v3 wire protocol connection with SCRAM-SHA-256 support."""

    def __init__(self, host: str, port: int, user: str, password: str, dbname: str, timeout: float = 5.0) -> None:
        self.host = host
        self.port = port
        self.user = user
        self.password = password
        self.dbname = dbname
        self.closed = False
        self._lock = threading.Lock()
        self._sock = socket.create_connection((host, port), timeout=timeout)
        self._sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self._authenticate()

    def _recv_exact(self, n: int) -> bytes:
        buf = bytearray()
        while len(buf) < n:
            chunk = self._sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("PostgreSQL socket closed unexpectedly")
            buf.extend(chunk)
        return bytes(buf)

    def _read_msg(self) -> tuple[str, bytes]:
        hdr = self._recv_exact(5)
        mtype = chr(hdr[0])
        mlen = struct.unpack("!I", hdr[1:5])[0]
        body = self._recv_exact(mlen - 4) if mlen > 4 else b""
        return mtype, body

    def _send_msg(self, mtype: bytes, payload: bytes) -> None:
        self._sock.sendall(mtype + struct.pack("!I", len(payload) + 4) + payload)

    def _authenticate(self) -> None:
        params = (
            b"user\x00" + self.user.encode("utf-8") + b"\x00"
            b"database\x00" + self.dbname.encode("utf-8") + b"\x00"
            b"client_encoding\x00UTF8\x00\x00"
        )
        startup = struct.pack("!II", len(params) + 8, 196608) + params
        self._sock.sendall(startup)

        while True:
            mtype, body = self._read_msg()
            if mtype == "R":
                auth_code = struct.unpack("!I", body[:4])[0]
                if auth_code == 0:
                    continue
                if auth_code == 3:
                    self._send_msg(b"p", self.password.encode("utf-8") + b"\x00")
                elif auth_code == 5:
                    salt = body[4:8]
                    h1 = (
                        hashlib.md5(self.password.encode("utf-8") + self.user.encode("utf-8"))
                        .hexdigest()
                        .encode("ascii")
                    )
                    h2 = "md5" + hashlib.md5(h1 + salt).hexdigest()
                    self._send_msg(b"p", h2.encode("ascii") + b"\x00")
                elif auth_code == 10:
                    self._scram_sha256()
                else:
                    raise RuntimeError(f"Unsupported PostgreSQL auth code: {auth_code}")
            elif mtype == "E":
                raise RuntimeError(f"PostgreSQL auth error: {self._parse_error(body)}")
            elif mtype == "Z":
                break

    def _scram_sha256(self) -> None:
        c_nonce = base64.b64encode(secrets.token_bytes(18)).decode("ascii")
        c_first_bare = f"n=,r={c_nonce}"
        gs2_Initial = f"n,,{c_first_bare}".encode()
        mech = b"SCRAM-SHA-256\x00" + struct.pack("!I", len(gs2_Initial)) + gs2_Initial
        self._send_msg(b"p", mech)

        mtype, body = self._read_msg()
        if mtype != "R" or struct.unpack("!I", body[:4])[0] != 11:
            raise RuntimeError(f"Expected SASLContinue, got {mtype}")
        s_first = body[4:].decode("utf-8")
        parts = dict(item.split("=", 1) for item in s_first.split(",") if "=" in item)
        s_nonce = parts["r"]
        salt = base64.b64decode(parts["s"])
        iterations = int(parts["i"])

        salted_pwd = hashlib.pbkdf2_hmac("sha256", self.password.encode("utf-8"), salt, iterations)
        c_key = hmac.new(salted_pwd, b"Client Key", hashlib.sha256).digest()
        stored_key = hashlib.sha256(c_key).digest()
        c_final_no_proof = f"c=biws,r={s_nonce}"
        auth_msg = f"{c_first_bare},{s_first},{c_final_no_proof}".encode()
        c_sig = hmac.new(stored_key, auth_msg, hashlib.sha256).digest()
        c_proof = bytes(a ^ b for a, b in zip(c_key, c_sig))
        c_final = f"{c_final_no_proof},p={base64.b64encode(c_proof).decode('ascii')}".encode()
        self._send_msg(b"p", c_final)

        mtype2, body2 = self._read_msg()
        if mtype2 == "E":
            raise RuntimeError(f"SCRAM error: {self._parse_error(body2)}")

    @staticmethod
    def _parse_error(body: bytes) -> str:
        msgs = []
        idx = 0
        while idx < len(body) and body[idx] != 0:
            code = chr(body[idx])
            end = body.find(b"\x00", idx + 1)
            if end == -1:
                break
            val = body[idx + 1 : end].decode("utf-8", errors="replace")
            if code in ("M", "D", "C"):
                msgs.append(val)
            idx = end + 1
        return " | ".join(msgs)

    def simple_query(self, query: str) -> tuple[list[tuple[Any, ...]], int]:
        with self._lock:
            if self.closed:
                raise ConnectionError("PostgreSQL connection is closed")
            payload = query.encode("utf-8") + b"\x00"
            rows: list[tuple[Any, ...]] = []
            col_oids: list[int] = []
            rowcount = 0
            err_text: str | None = None

            try:
                self._send_msg(b"Q", payload)
                while True:
                    mtype, body = self._read_msg()
                    if mtype == "T":
                        ncols = struct.unpack("!H", body[:2])[0]
                        col_oids = []
                        pos = 2
                        for _ in range(ncols):
                            end = body.find(b"\x00", pos)
                            pos = end + 1
                            _tbl, _att, oid, _sz, _mod, _fmt = struct.unpack("!IhIhiH", body[pos : pos + 18])
                            col_oids.append(oid)
                            pos += 18
                    elif mtype == "D":
                        ncols = struct.unpack("!H", body[:2])[0]
                        pos = 2
                        row_vals: list[Any] = []
                        for c_idx in range(ncols):
                            clen = struct.unpack("!i", body[pos : pos + 4])[0]
                            pos += 4
                            if clen == -1:
                                row_vals.append(None)
                            else:
                                raw = body[pos : pos + clen].decode("utf-8", errors="replace")
                                pos += clen
                                oid = col_oids[c_idx] if c_idx < len(col_oids) else 25
                                if oid in (20, 21, 23):
                                    row_vals.append(int(raw))
                                elif oid in (700, 701, 1700):
                                    row_vals.append(float(raw))
                                elif oid == 16:
                                    row_vals.append(raw in ("t", "true", "TRUE", "1"))
                                else:
                                    row_vals.append(raw)
                        rows.append(tuple(row_vals))
                    elif mtype == "C":
                        tag = body.rstrip(b"\x00").decode("utf-8", errors="replace")
                        parts = tag.split()
                        if parts and parts[-1].isdigit():
                            rowcount = int(parts[-1])
                    elif mtype == "E":
                        err_text = self._parse_error(body)
                    elif mtype == "Z":
                        break
            except (OSError, ConnectionError, struct.error):
                # Wire stream may be desynchronized; mark closed so pooled callers reconnect cleanly.
                self.closed = True
                try:
                    self._sock.close()
                except Exception as close_exc:
                    log.debug("PG socket close after error failed for %s:%s/%s: %s", self.host, self.port, self.dbname, close_exc)
                raise

            if err_text is not None:
                raise RuntimeError(err_text)
            return rows, rowcount

    def cursor(self) -> WirePGCursor:
        return WirePGCursor(self)

    def commit(self) -> None:
        pass

    def rollback(self) -> None:
        pass

    def close(self) -> None:
        with self._lock:
            if self.closed:
                return
            self.closed = True
            try:
                self._send_msg(b"X", b"")
            except Exception as exc:
                log.debug("PG terminate send failed for %s:%s/%s: %s", self.host, self.port, self.dbname, exc)
            finally:
                try:
                    self._sock.close()
                except Exception as exc:
                    log.debug("PG socket close failed for %s:%s/%s: %s", self.host, self.port, self.dbname, exc)


_POOL_LOCK = threading.Lock()
_SHARED_CONNS: dict[str, WirePGConnection] = {}
_FAILED_AT: dict[str, float] = {}


def get_pooled_pg(dbname: str = "hermes_memory", timeout: float = 2.5) -> WirePGConnection | None:
    """Return a live pooled PostgreSQL connection for *dbname*, reconnecting if stale."""
    with _POOL_LOCK:
        existing = _SHARED_CONNS.get(dbname)
        if existing and not existing.closed:
            if not existing._lock.acquire(blocking=False):
                # In-flight query owns the wire lock; avoid interrupting or closing it.
                return existing
            existing._lock.release()
            try:
                existing.simple_query("SELECT 1")
                return existing
            except Exception as exc:
                log.debug("PG pooled health check failed for %s: %s", dbname, exc)
                existing.close()
                _SHARED_CONNS.pop(dbname, None)
        elif existing is not None:
            _SHARED_CONNS.pop(dbname, None)

        now = time.monotonic()
        if now - _FAILED_AT.get(dbname, 0.0) < 15.0:
            return None

        cfg = resolve_pg_config(dbname)
        for host in cfg["hosts"]:
            try:
                conn = WirePGConnection(
                    host=host,
                    port=cfg["port"],
                    user=cfg["user"],
                    password=cfg["password"],
                    dbname=dbname,
                    timeout=timeout,
                )
                _SHARED_CONNS[dbname] = conn
                _FAILED_AT.pop(dbname, None)
                return conn
            except Exception as exc:
                log.debug("PG connect to %s:%s/%s failed: %s", host, cfg["port"], dbname, exc)
                continue

        _FAILED_AT[dbname] = now
        return None


def __getattr__(name: str) -> Any:
    if name in (
        "close_shared_pg_pool",
        "ensure_shared_pg_pool",
        "get_shared_pg_pool",
        "pg_execute",
        "pg_fetch",
        "resolve_postgres_dsn",
    ):
        from . import pg_async_pool

        return getattr(pg_async_pool, name)
    raise AttributeError(name)
