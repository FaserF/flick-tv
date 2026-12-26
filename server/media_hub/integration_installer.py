"""Auto-installer/updater for FaserF/ha-smarthome-launcher custom integration in Home Assistant."""

from __future__ import annotations

import asyncio
import io
import json
import logging
import shutil
import zipfile
from pathlib import Path

import httpx

from .ha_addon_base.github_api import async_httpx_addon_github_get

_LOGGER = logging.getLogger("media_hub.integration_installer")

_REPO = "FaserF/ha-smarthome-launcher"
_DOMAIN = "smarthome_launcher"
_CANDIDATE_ROOTS = (Path("/config"), Path("/homeassistant"))


def _resolve_custom_components_dir() -> Path | None:
    for root in _CANDIDATE_ROOTS:
        if root.is_dir():
            target = root / "custom_components"
            try:
                target.mkdir(parents=True, exist_ok=True)
                return target
            except OSError:
                continue
    return None


def _read_local_version(dest_dir: Path) -> str:
    manifest = dest_dir / "manifest.json"
    if not manifest.is_file():
        return ""
    try:
        data = json.loads(manifest.read_text(encoding="utf-8"))
        return str(data.get("version") or "").strip()
    except (OSError, ValueError):
        return ""


async def ensure_ha_mediahub_integration(*, enabled: bool = True, github_token: str | None = None) -> dict[str, str]:
    """Install or update FaserF/ha-smarthome-launcher into /config/custom_components/smarthome_launcher."""
    if not enabled:
        return {"status": "disabled"}

    cc_dir = await asyncio.to_thread(_resolve_custom_components_dir)
    if cc_dir is None:
        return {"status": "skipped", "reason": "No writable /config or /homeassistant directory"}

    dest_dir = cc_dir / _DOMAIN
    local_ver = await asyncio.to_thread(_read_local_version, dest_dir)
    headers: dict[str, str] = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "SmartHomeLauncher-MediaHub/2.0",
    }

    try:
        async with httpx.AsyncClient(timeout=20.0, follow_redirects=True) as client:
            status_code, body, _hdrs, _src = await async_httpx_addon_github_get(
                client,
                f"/repos/{_REPO}/releases/latest",
                github_token=github_token,
                user_agent="SmartHomeLauncher-MediaHub/2.0",
            )
            if status_code == 200 and body:
                rel_json = json.loads(body.decode("utf-8"))
                tag = str(rel_json.get("tag_name") or "").lstrip("v").strip()
                zip_url = str(rel_json.get("zipball_url") or "")
            else:
                tag = ""
                zip_url = f"https://github.com/{_REPO}/archive/refs/heads/main.zip"

            if local_ver and tag and local_ver == tag:
                return {"status": "up_to_date", "version": local_ver}

            if not zip_url:
                zip_url = f"https://github.com/{_REPO}/archive/refs/heads/main.zip"
            dl_headers = dict(headers)
            if github_token:
                dl_headers["Authorization"] = f"Bearer {github_token}"
            dl = await client.get(zip_url, headers=dl_headers)
            dl.raise_for_status()

        def _extract_archive(content: bytes) -> tuple[bool, str]:
            marker = f"/custom_components/{_DOMAIN}/"
            with zipfile.ZipFile(io.BytesIO(content), "r") as zf:
                members = [n for n in zf.namelist() if marker in n and not n.endswith("/")]
                if not members:
                    return False, f"Archive missing custom_components/{_DOMAIN}"
                tmp_dir = cc_dir / f".{_DOMAIN}_tmp"
                if tmp_dir.exists():
                    shutil.rmtree(tmp_dir)
                tmp_dir.mkdir(parents=True, exist_ok=True)
                tmp_root = tmp_dir.resolve()
                for member in members:
                    rel_path = member.split(marker, 1)[1]
                    out_path = (tmp_dir / rel_path).resolve()
                    try:
                        out_path.relative_to(tmp_root)
                    except ValueError:
                        _LOGGER.warning("Blocked unsafe zip member in %s archive: %s", _DOMAIN, member)
                        continue
                    out_path.parent.mkdir(parents=True, exist_ok=True)
                    out_path.write_bytes(zf.read(member))

                if dest_dir.exists():
                    shutil.rmtree(dest_dir)
                tmp_dir.rename(dest_dir)
            return True, _read_local_version(dest_dir)

        extracted, info = await asyncio.to_thread(_extract_archive, dl.content)
        if not extracted:
            return {"status": "skipped", "reason": info}
        _LOGGER.info("Installed/updated %s integration (v%s) at %s", _DOMAIN, info or "main", dest_dir)
        return {"status": "installed", "version": info or tag or "main"}
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("%s auto-install skipped: %s", _DOMAIN, exc)
        return {"status": "error", "detail": str(exc)}
