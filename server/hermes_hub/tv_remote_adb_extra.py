"""Extended ADB TV actions (system stats, touch/pointer, files, tweaks, processes, APK inspection)."""

from __future__ import annotations

import base64
import os
import re
import shlex
import tempfile
from collections.abc import Awaitable, Callable
from typing import Any

RunAdbFn = Callable[..., Awaitable[tuple[int, str, str]]]
RunAdbBytesFn = Callable[..., Awaitable[tuple[int, bytes, str]]]

_SAFE_DNS_RE = re.compile(r"^[a-zA-Z0-9.-]{3,120}$")
_CURSOR_STATE: dict[str, tuple[int, int]] = {}


def _safe_folder(folder_key: str) -> str:
    return "/sdcard/Movies" if folder_key.lower() == "movies" else "/sdcard/Download"


async def dispatch_extra_adb_action(
    serial: str,
    act: str,
    params: dict[str, Any],
    run_adb: RunAdbFn,
    run_adb_bytes: RunAdbBytesFn,
) -> dict[str, Any] | None:
    """Handle extended TvRemote ADB actions or return None if not matched."""
    if act == "tv_system_stats":
        cmd = (
            "df -k /data | tail -n 1; "
            "grep -E 'MemTotal|MemAvailable' /proc/meminfo; "
            "getprop ro.product.model; getprop ro.build.version.release"
        )
        rc, out, err = await run_adb(["-s", serial, "shell", cmd])
        lines = [ln.strip() for ln in out.splitlines() if ln.strip()]
        storage: dict[str, Any] = {}
        memory: dict[str, Any] = {}
        if lines:
            cols = lines[0].split()
            if len(cols) >= 4 and cols[1].isdigit() and cols[3].isdigit():
                tot_kb, free_kb = int(cols[1]), int(cols[3])
                storage = {
                    "total_kb": tot_kb,
                    "free_kb": free_kb,
                    "free_gb": round(free_kb / (1024 * 1024), 1),
                    "total_gb": round(tot_kb / (1024 * 1024), 1),
                    "used_percent": round(((tot_kb - free_kb) * 100) / tot_kb) if tot_kb else 0,
                }
        mem_vals: dict[str, int] = {}
        for ln in lines:
            if ln.startswith("MemTotal:") or ln.startswith("MemAvailable:"):
                k, v = ln.split(":", 1)
                num = next((int(t) for t in v.split() if t.isdigit()), 0)
                mem_vals[k] = num
        if "MemTotal" in mem_vals:
            tot = mem_vals["MemTotal"]
            avail = mem_vals.get("MemAvailable", 0)
            memory = {
                "total_kb": tot,
                "available_kb": avail,
                "used_kb": max(0, tot - avail),
                "used_percent": round(((tot - avail) * 100) / tot) if tot else 0,
            }
        return {
            "ok": rc == 0,
            "stats": {
                "storage": storage,
                "memory": memory,
                "cpu_percent": 0.0,
                "net_speed_kbps": 0.0,
                "model": lines[-2] if len(lines) >= 4 else serial,
                "android_version": lines[-1] if len(lines) >= 4 else "",
                "peripherals": {"count": 0, "devices": []},
            },
            "error": err if rc != 0 else "",
        }

    if act == "ui_tap_pct":
        xp = max(0.0, min(1.0, float(params.get("x_pct") or 0.5)))
        yp = max(0.0, min(1.0, float(params.get("y_pct") or 0.5)))
        _, sz_out, _ = await run_adb(["-s", serial, "shell", "wm", "size"])
        w, h = 1920, 1080
        m = re.search(r"(\d+)x(\d+)", sz_out or "")
        if m:
            w, h = int(m.group(1)), int(m.group(2))
        rc, _, err = await run_adb(["-s", serial, "shell", "input", "tap", str(int(w * xp)), str(int(h * yp))])
        return {"ok": rc == 0, "error": err if rc != 0 else ""}

    if act == "ui_swipe":
        x1 = max(0.0, min(1.0, float(params.get("x1_pct") if "x1_pct" in params else (params.get("x1") or 0.5))))
        y1 = max(0.0, min(1.0, float(params.get("y1_pct") if "y1_pct" in params else (params.get("y1") or 0.7))))
        x2 = max(0.0, min(1.0, float(params.get("x2_pct") if "x2_pct" in params else (params.get("x2") or 0.5))))
        y2 = max(0.0, min(1.0, float(params.get("y2_pct") if "y2_pct" in params else (params.get("y2") or 0.3))))
        dur = max(50, min(2000, int(params.get("duration_ms") or 260)))
        _, sz_out, _ = await run_adb(["-s", serial, "shell", "wm", "size"])
        w, h = 1920, 1080
        m = re.search(r"(\d+)x(\d+)", sz_out or "")
        if m:
            w, h = int(m.group(1)), int(m.group(2))
        rc, _, err = await run_adb(
            [
                "-s",
                serial,
                "shell",
                "input",
                "swipe",
                str(int(w * x1)),
                str(int(h * y1)),
                str(int(w * x2)),
                str(int(h * y2)),
                str(dur),
            ]
        )
        return {"ok": rc == 0, "error": err if rc != 0 else ""}

    if act == "tv_list_files":
        folder = _safe_folder(str(params.get("folder") or "download"))
        rc, out, err = await run_adb(["-s", serial, "shell", f"ls -la {folder} 2>/dev/null | head -n 80"])
        files = []
        for ln in out.splitlines():
            parts = ln.split()
            if len(parts) < 8 or parts[0].startswith("d") or ln.startswith("total"):
                continue
            name = parts[-1]
            size_b = int(parts[4]) if parts[4].isdigit() else 0
            files.append(
                {
                    "name": name,
                    "size_bytes": size_b,
                    "size_mb": round(size_b / (1024 * 1024), 2),
                    "is_apk": name.lower().endswith((".apk", ".xapk")),
                }
            )
        return {"ok": rc == 0, "result": {"folder": folder, "files": files, "count": len(files)}, "error": err}

    if act == "tv_delete_file":
        folder = _safe_folder(str(params.get("folder") or "download"))
        fn = str(params.get("filename") or "").strip()
        if not fn or "/" in fn or "\\" in fn or ".." in fn:
            return {"ok": False, "error": "invalid filename"}
        rc, _, err = await run_adb(["-s", serial, "shell", "rm", "-f", shlex.quote(f"{folder}/{fn}")])
        return {"ok": rc == 0, "filename": fn, "error": err if rc != 0 else ""}

    if act == "tv_install_apk":
        path = str(params.get("path") or "").strip()
        if not path.startswith(("/sdcard/Download/", "/sdcard/Movies/")) or ".." in path:
            return {"ok": False, "error": "invalid apk path"}
        flags = ["-r", "-d"] if params.get("allow_downgrade") else ["-r"]
        rc, out, err = await run_adb(["-s", serial, "shell", "pm", "install", *flags, shlex.quote(path)], timeout=30.0)
        return {"ok": rc == 0 and "Success" in out, "result": {"output": out.strip()}, "error": err}

    if act == "tv_tweak":
        tweak = str(params.get("tweak") or "").lower().strip()
        if tweak == "private_dns":
            host = str(params.get("hostname") or "hub.example.com").strip()
            mode = str(params.get("mode") or "hostname").strip()
            if mode not in ("hostname", "off", "opportunistic") or (
                mode == "hostname" and not _SAFE_DNS_RE.match(host)
            ):
                return {"ok": False, "error": "invalid dns parameters"}
            await run_adb(["-s", serial, "shell", "settings", "put", "global", "private_dns_specifier", host])
            rc, _, err = await run_adb(["-s", serial, "shell", "settings", "put", "global", "private_dns_mode", mode])
            _, chk, _ = await run_adb(["-s", serial, "shell", "settings", "get", "global", "private_dns_mode"])
            return {
                "ok": rc == 0,
                "validated": chk.strip() == mode,
                "tweak": tweak,
                "hostname": host,
                "mode": mode,
                "error": err,
            }
        if tweak == "animation_scale":
            scale = str(params.get("scale") or "0.5").strip()
            if scale not in ("0", "0.0", "0.5", "1", "1.0"):
                return {"ok": False, "error": "invalid scale"}
            for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
                await run_adb(["-s", serial, "shell", "settings", "put", "global", key, scale])
            return {"ok": True, "validated": True, "tweak": tweak, "scale": scale}
        if tweak == "clear_cache":
            rc, out, err = await run_adb(["-s", serial, "shell", "pm", "trim-caches", "999G"])
            return {"ok": rc == 0, "validated": rc == 0, "tweak": tweak, "output": out.strip(), "error": err}
        if tweak == "screen_off":
            rc, _, err = await run_adb(["-s", serial, "shell", "input", "keyevent", "KEYCODE_SLEEP"])
            return {"ok": rc == 0, "validated": rc == 0, "tweak": tweak, "error": err}
        if tweak == "reboot":
            rc, _, err = await run_adb(["-s", serial, "reboot"])
            return {"ok": rc == 0, "validated": rc == 0, "tweak": tweak, "error": err}
        if tweak == "screenshot":
            rc, img_bytes, err = await run_adb_bytes(["-s", serial, "exec-out", "screencap", "-p"], timeout=12.0)
            b64 = base64.b64encode(img_bytes).decode("ascii") if rc == 0 and img_bytes else ""
            return {"ok": rc == 0 and bool(b64), "tweak": tweak, "frame_b64": b64, "error": err}
        return {"ok": False, "error": f"Unknown tweak: {tweak}"}

    if act == "tv_advanced_processes":
        rc, out, err = await run_adb(["-s", serial, "shell", "ps -A -o PID,NAME,%CPU,RSS 2>/dev/null | head -n 60"])
        procs: list[dict[str, Any]] = []
        for ln in out.splitlines()[1:]:
            cols = ln.split()
            if len(cols) >= 4 and cols[0].isdigit():
                rss_kb = int(cols[3]) if cols[3].isdigit() else 0
                procs.append(
                    {
                        "pid": int(cols[0]),
                        "process": cols[1],
                        "process_name": cols[1],
                        "cpu": cols[2],
                        "ram_mb": round(rss_kb / 1024.0, 1),
                    }
                )
        return {"ok": rc == 0, "processes": procs, "count": len(procs), "error": err if rc != 0 else ""}

    if act == "tv_inspect_apk":
        path = str(params.get("path") or "").strip()
        if not path.startswith(("/sdcard/Download/", "/sdcard/Movies/")) or ".." in path:
            return {"ok": False, "error": "invalid apk path"}
        rc, out, err = await run_adb(
            [
                "-s",
                serial,
                "shell",
                f"stat -c '%s' {shlex.quote(path)} 2>/dev/null; pm path {shlex.quote(path)} 2>/dev/null || true",
            ]
        )
        fn = os.path.basename(path)
        size_b = 0
        first = out.splitlines()[0].strip() if out.splitlines() else ""
        if first.isdigit():
            size_b = int(first)
        return {
            "ok": rc == 0,
            "apk": {
                "path": path,
                "filename": fn,
                "package": params.get("package") or fn.removesuffix(".apk"),
                "label": fn.removesuffix(".apk"),
                "version_name": "sideload",
                "status": "ready",
                "size_bytes": size_b,
            },
            "error": err if rc != 0 else "",
        }

    if act == "mouse_move_delta":
        dx = int(round(float(params.get("dx") or 0)))
        dy = int(round(float(params.get("dy") or 0)))
        cx, cy = _CURSOR_STATE.get(serial, (960, 540))
        nx = max(0, min(1920, cx + dx * 4))
        ny = max(0, min(1080, cy + dy * 4))
        _CURSOR_STATE[serial] = (nx, ny)
        return {"ok": True, "x": nx, "y": ny}

    if act == "mouse_click":
        cx, cy = _CURSOR_STATE.get(serial, (960, 540))
        button = str(params.get("button") or "left").lower()
        if button == "right":
            rc, _, err = await run_adb(["-s", serial, "shell", "input", "keyevent", "KEYCODE_BACK"])
        else:
            rc, _, err = await run_adb(["-s", serial, "shell", "input", "tap", str(cx), str(cy)])
        return {"ok": rc == 0, "x": cx, "y": cy, "button": button, "error": err if rc != 0 else ""}

    if act == "cleanup_analyze":
        cmd = "du -sk /sdcard/Download /sdcard/Movies 2>/dev/null; ls /sdcard/Download/*.apk 2>/dev/null | wc -l"
        rc, out, err = await run_adb(["-s", serial, "shell", cmd])
        folders = []
        apk_count = 0
        lines = [ln.strip() for ln in out.splitlines() if ln.strip()]
        for ln in lines:
            parts = ln.split()
            if len(parts) == 2 and parts[0].isdigit():
                folders.append({"path": parts[1], "size_mb": round(int(parts[0]) / 1024.0, 2)})
            elif ln.isdigit():
                apk_count = int(ln)
        return {"ok": rc == 0, "cleanup": {"folders": folders, "apk_count": apk_count}, "error": err if rc != 0 else ""}

    if act == "tv_push_file":
        folder = _safe_folder(str(params.get("folder") or "download"))
        fn = os.path.basename(str(params.get("filename") or "").strip())
        content_b64 = str(params.get("content_b64") or "")
        if not fn or not content_b64 or "/" in fn or "\\" in fn or ".." in fn:
            return {"ok": False, "error": "filename and content_b64 required"}
        raw = base64.b64decode(content_b64, validate=True)
        if len(raw) > 25 * 1024 * 1024:
            return {"ok": False, "error": "file exceeds 25MB hub push limit"}
        with tempfile.NamedTemporaryFile(delete=False) as tmp:
            tmp.write(raw)
            tmp_path = tmp.name
        try:
            rc, out, err = await run_adb(["-s", serial, "push", tmp_path, f"{folder}/{fn}"], timeout=30.0)
            return {
                "ok": rc == 0,
                "filename": fn,
                "path": f"{folder}/{fn}",
                "bytes": len(raw),
                "output": out.strip(),
                "error": err,
            }
        finally:
            if os.path.exists(tmp_path):
                os.unlink(tmp_path)

    if act == "file_download":
        folder = _safe_folder(str(params.get("folder") or "download"))
        fn = os.path.basename(str(params.get("filename") or "").strip())
        if not fn or "/" in fn or "\\" in fn or ".." in fn:
            return {"ok": False, "error": "invalid filename"}
        rc, raw, err = await run_adb_bytes(["-s", serial, "exec-out", "cat", f"{folder}/{fn}"], timeout=20.0)
        if rc != 0:
            return {"ok": False, "error": err or "failed reading file"}
        if len(raw) > 10 * 1024 * 1024:
            return {"ok": False, "error": "file exceeds 10MB direct download limit"}
        return {"ok": True, "filename": fn, "bytes": len(raw), "content_b64": base64.b64encode(raw).decode("ascii")}

    return None
