"""Helper functions for extra webhook handlers (Komodo, PR review, OpenWrt, YouTube, GitGuardian)."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import time
from typing import Any

log = logging.getLogger("hub.webhooks.extra")

_ACTIVE_PR_REVIEWS: set[str] = set()


def register_paperless_open_loop(data: dict, base_text: str = "") -> str:
    """Register a Paperless-ngx document in the Cognitive Open-Loop Ledger and append loop info."""
    title = str(data.get("title") or data.get("original_filename") or "Neues Dokument")
    correspondent = str(data.get("correspondent") or "")
    tags = str(data.get("tags") or "")
    doc_id = data.get("document_id")
    try:
        from personal.hermes.scripts.world_state_engine import register_open_loop

        lp = register_open_loop(
            category="finance_invoice",
            title=f"Paperless: {title[:90]}",
            summary=f"Neues Dokument in Paperless-ngx ({correspondent or 'Unbekannt'}, Tags: {tags or '-'}). Prüfen auf Rechnung/Frist.",
            autonomy_tier="tier_c",
            payload={"document_id": doc_id, "title": title, "correspondent": correspondent, "tags": tags},
        )
        lid = lp["loop_id"]
        if base_text:
            return f"{base_text}\n🧠 Open-Loop: <code>{lid}</code> (<code>/loops</code>)"
        return lid
    except Exception:
        return base_text


def format_gitguardian_alert(data: dict[str, Any]) -> tuple[str, Any, Any]:
    """Format GitGuardian webhook payload into Telegram HTML alert."""
    action = data.get("action") or data.get("event") or "incident"
    inc = data.get("incident") or data.get("target") or data
    if isinstance(inc, list) and inc:
        inc = inc[0]
    det = (
        inc.get("detector", {}).get("name")
        if isinstance(inc.get("detector"), dict)
        else inc.get("detector_name") or "Secret Leak"
    )
    sev = inc.get("severity") or inc.get("validity") or "high"
    url = inc.get("gitguardian_url") or inc.get("url") or "https://dashboard.gitguardian.com"
    count = inc.get("occurrences_count") or len(inc.get("occurrences", [])) or 1
    src = (
        (inc.get("source", {}).get("url") or inc.get("source", {}).get("name") or "Unknown Repo")
        if isinstance(inc.get("source"), dict)
        else "Unknown Repo"
    )
    text = (
        f"🛡️ <b>GitGuardian Incident Detected</b>\n\n<b>Typ:</b> <code>{html.escape(str(det))}</code> | <b>Status:</b> {html.escape(str(action))}\n"
        f"<b>Schweregrad:</b> <code>{html.escape(str(sev).upper())}</code> | <b>Vorkommen:</b> {count}\n<b>Quelle:</b> {html.escape(str(src))}\n\n"
        f'🔗 <a href="{html.escape(str(url))}">GitGuardian Dashboard öffnen</a>'
    )
    return text, action, det


async def _komodo_call(endpoint: str, action_type: str, params: dict) -> dict:
    """Invoke Komodo Core API (`http://127.0.0.1:9120` or `localhost`)."""
    from .upstream import upstream

    key = os.getenv("KOMODO_API_KEY", "").strip()
    sec = os.getenv("KOMODO_API_SECRET", "").strip()
    if not key or not sec:
        return {"ok": False, "reason": "komodo_credentials_missing"}
    headers = {"Content-Type": "application/json", "X-Api-Key": key, "X-Api-Secret": sec}
    for base in ("http://host.docker.internal:9120", "http://127.0.0.1:9120", "http://127.0.0.1:8090"):
        try:
            async with upstream.http.post(
                f"{base}/{endpoint.lstrip('/')}",
                json={"type": action_type, "params": params},
                headers=headers,
            ) as resp:
                if resp.status < 400:
                    return {"ok": True, "data": await resp.json(content_type=None)}
        except Exception:
            continue
    return {"ok": False, "reason": "komodo_unreachable"}


async def _run_on_demand_pr_review(repo: str, pr_num: int, pr_url: str, action: str, command: str = "review") -> None:
    """Wake `pr-agent` on-demand, run AI PR review as faserf-hermes-agent[bot], then shut `pr-agent` down."""
    lock_key = f"{repo}#{pr_num}"
    if lock_key in _ACTIVE_PR_REVIEWS:
        log.info("PR review already active for %s. Skipping duplicate trigger.", lock_key)
        return
    _ACTIVE_PR_REVIEWS.add(lock_key)

    stack_id = os.getenv("PR_AGENT_STACK_ID", "6adc0ec0768c68b25fa7aad6")
    try:
        try:
            from .on_demand import start_stack, touch_stack_activity

            await start_stack("pr-agent")
            touch_stack_activity("pr-agent")
        except Exception:
            await _komodo_call("execute", "DeployStack", {"stack": stack_id})

        import sys
        from pathlib import Path

        root_scripts = str(Path(__file__).resolve().parent.parent / "scripts")
        if root_scripts not in sys.path:
            sys.path.insert(0, root_scripts)
        scripts_dir = str(Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts")
        if scripts_dir not in sys.path:
            sys.path.insert(0, scripts_dir)

        token = ""
        try:
            import github_app_auth

            token = github_app_auth.get_installation_token()
        except (Exception, SystemExit) as exc:
            log.debug("GitHub App auth lookup fallback: %s", exc)
        if not token:
            token = (os.getenv("GITHUB_TOKEN") or os.getenv("GH_TOKEN") or "").strip()

        if token and repo and pr_num > 0:
            import ai_pr_reviewer

            await ai_pr_reviewer.review_pr(repo, pr_num, token=token, force=False)
    except Exception as exc:
        log.warning("On-demand PR review failed for %s#%s: %s", repo, pr_num, exc)
    finally:
        _ACTIVE_PR_REVIEWS.discard(lock_key)
        await asyncio.sleep(5)
        await _komodo_call("execute", "DestroyStack", {"stack": stack_id})


def persist_and_format_openwrt_event(data: dict[str, Any]) -> tuple[str, str, bool]:
    """Persist OpenWrt hotplug/DHCP event to JSONL and format Telegram notification."""
    event = str(data.get("event") or data.get("action") or "notice").strip()
    title = str(data.get("title") or f"OpenWrt {event}").strip()
    details = data.get("details") if isinstance(data.get("details"), dict) else {}
    hostname = str(data.get("hostname") or details.get("hostname") or "")
    mac = str(data.get("mac") or details.get("mac") or "")
    ip_addr = str(data.get("ip") or details.get("ip") or "")
    interface = str(data.get("interface") or details.get("interface") or "")

    record = {
        "timestamp": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "event": event,
        "title": title,
        "hostname": hostname,
        "mac": mac,
        "ip": ip_addr,
        "interface": interface,
        "details": details or data,
    }
    for path in (
        os.getenv("OPENWRT_EVENTS_JSONL", ""),
        os.path.join(os.getenv("HERMES_DATA_DIR", "/hermes-data"), "knowledge/openwrt_events.jsonl"),
        "/opt/data/knowledge/openwrt_events.jsonl",
        os.path.join(os.getenv("HUB_DATA_DIR", "/data"), "knowledge/openwrt_events.jsonl"),
    ):
        if not path:
            continue
        try:
            if os.path.isdir(os.path.dirname(path)):
                with open(path, "a", encoding="utf-8") as fh:
                    fh.write(json.dumps(record, ensure_ascii=False) + "\n")
                break
        except Exception as exc:
            log.debug("Could not write OpenWrt event to %s: %s", path, exc)

    text = f"📡 <b>OpenWrt Router [{html.escape(event)}]: {html.escape(title)}</b>\n\n"
    for label, val in (("Host", hostname), ("IP", ip_addr), ("MAC", mac), ("Interface", interface)):
        if val:
            text += f"<b>{label}:</b> <code>{html.escape(val)}</code>\n"
    if isinstance(details, dict) and details:
        text += "\n".join(
            f"<b>{html.escape(k)}:</b> <code>{html.escape(str(v))}</code>"
            for k, v in details.items()
            if v and k not in ("hostname", "mac", "ip", "interface")
        )
    elif details:
        text += html.escape(str(details)[:800])

    notify = data.get("notify", True) is not False
    if event in ("dhcp_new_client", "dhcp_lease", "client_connect", "arp_update", "wifi_connect", "wifi_disconnect"):
        notify = False
    return event, text.strip(), notify


def parse_youtube_webhook_payload(raw_body: str) -> tuple[str | None, dict[str, str] | None]:
    """Parse YouTube WebSub JSON or Atom XML payload. Returns (error_or_empty_status, parsed_dict)."""
    if raw_body.lstrip().startswith("{"):
        try:
            data = json.loads(raw_body)
            video_id = str(data.get("videoId") or data.get("video_id") or "")
            return None, {
                "video_id": video_id,
                "title": str(data.get("title") or "Neues YouTube Video"),
                "channel_name": str(data.get("channelTitle") or data.get("channel") or "YouTube"),
                "channel_id": str(data.get("channelId") or ""),
                "link": str(data.get("url") or (f"https://www.youtube.com/watch?v={video_id}" if video_id else "")),
            }
        except Exception:
            return "invalid_json", None

    import xml.etree.ElementTree as ET

    try:
        root = ET.fromstring(raw_body)
        ns = {"atom": "http://www.w3.org/2005/Atom", "yt": "http://www.youtube.com/xml/schemas/2015"}
        entry = root.find("atom:entry", ns)
        if entry is None:
            return "empty", None
        video_id = entry.findtext("yt:videoId", default="", namespaces=ns)
        channel_id = entry.findtext("yt:channelId", default="", namespaces=ns)
        title = entry.findtext("atom:title", default="Neues YouTube Video", namespaces=ns)
        author_el = entry.find("atom:author", ns)
        channel_name = (
            author_el.findtext("atom:name", default="YouTube", namespaces=ns) if author_el is not None else "YouTube"
        )
        link_el = entry.find("atom:link", ns)
        link = (link_el.attrib.get("href") if link_el is not None else "") or (
            f"https://www.youtube.com/watch?v={video_id}" if video_id else ""
        )
        return None, {
            "video_id": video_id,
            "title": title,
            "channel_name": channel_name,
            "channel_id": channel_id,
            "link": link,
        }
    except Exception as exc:
        log.warning("YouTube WebSub XML parse error: %s", exc)
        return "invalid_xml", None


def format_komodo_webhook_event(data: dict[str, Any]) -> tuple[str, str, str, bool]:
    """Normalize a Komodo Core alert/deployment webhook into Du-Form HTML and triage tier."""
    event = str(data.get("event") or data.get("type") or "stack_event").strip()
    stack = str(
        data.get("stack")
        or data.get("target")
        or data.get("name")
        or (data.get("data") or {}).get("name")
        or "komodo"
    ).strip()
    status = str(data.get("status") or data.get("state") or data.get("level") or "info").strip()
    message = str(data.get("message") or data.get("detail") or data.get("error") or "").strip()
    low = f"{event} {status} {message}".lower()
    is_critical = any(k in low for k in ("fail", "error", "crash", "unhealthy", "down", "oom", "critical"))
    tier = "urgent" if is_critical else "normal"
    icon = "🚨" if is_critical else "🐳"
    text = (
        f"{icon} <b>Komodo [{html.escape(stack)}]</b> · <code>{html.escape(event)}</code>\n"
        f"<b>Status:</b> {html.escape(status)}"
        + (f"\n{html.escape(message[:600])}" if message else "")
    )
    notify = data.get("notify", True) is not False
    return stack, tier, text, notify
