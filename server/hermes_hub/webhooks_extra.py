"""WhatsApp and GitGuardian webhook handlers for Hermes Agent Hub."""

from __future__ import annotations

import asyncio
import hmac
import html
import json
import logging
import os
import time

import aiohttp
from aiohttp import web

from .security import sanitize_prompt_input
from .telegram_notify import send_telegram as _send_telegram
from .webhooks import (
    TOPIC_CODE,
    TOPIC_INFRA,
    TOPIC_MEDIA,
    _check_webhook_guard,
    _read_json_dict,
)
from .webhooks_extra_helpers import (  # noqa: F401
    _ACTIVE_PR_REVIEWS,
    _komodo_call,
    _run_on_demand_pr_review,
    format_gitguardian_alert,
    format_komodo_webhook_event,
    parse_youtube_webhook_payload,
    persist_and_format_openwrt_event,
    register_paperless_open_loop,
)

log = logging.getLogger("hub.webhooks.extra")

extra_webhook_routes = web.RouteTableDef()
_GH_EVENT_DEDUP: dict[str, float] = {}
_GH_EVENT_DEDUP_TTL_SEC = 180.0


def _is_bot_sender(payload: dict) -> bool:
    sender = payload.get("sender") or {}
    login = str(sender.get("login") or "").lower()
    stype = str(sender.get("type") or "").lower()
    return stype == "bot" or login.endswith("[bot]") or login.startswith("app/")


def _should_dedup_gh_event(key: str, ttl_sec: float = _GH_EVENT_DEDUP_TTL_SEC) -> bool:
    now = time.monotonic()
    expired = [k for k, ts in _GH_EVENT_DEDUP.items() if now - ts > ttl_sec]
    for k in expired:
        _GH_EVENT_DEDUP.pop(k, None)
    if key in _GH_EVENT_DEDUP:
        return True
    _GH_EVENT_DEDUP[key] = now
    return False


async def _forward_whatsapp_to_hermes(prompt: str, sender_name: str) -> dict:
    from .upstream import UpstreamError, upstream

    try:
        return await upstream.hermes("POST", "/api/sessions/default/chat", {"message": prompt, "source": "whatsapp"})
    except UpstreamError:
        sess = await upstream.hermes(
            "POST", "/api/sessions", {"title": f"WhatsApp: {sender_name}", "source": "whatsapp"}
        )
        sid = sess.get("id") or sess.get("session_id") or "default"
        return await upstream.hermes("POST", f"/api/sessions/{sid}/chat", {"message": prompt, "source": "whatsapp"})


@extra_webhook_routes.post("/api/webhook/cloudplow")
async def cloudplow_webhook(request: web.Request) -> web.Response:
    """Trigger immediate Cloudplow evacuation (local NVMe -> Google Drive)."""
    if err := _check_webhook_guard(request, "cloudplow"):
        return err
    trigger_file = "/data/cloudplow.trigger"
    try:
        def _append_cloudplow() -> None:
            with open(trigger_file, "a", encoding="utf-8") as f:
                f.write(f"{time.time()}\n")

        await asyncio.to_thread(_append_cloudplow)
        log.info("Cloudplow immediate evacuation triggered via /api/webhook/cloudplow")
        return web.json_response({"ok": True, "service": "cloudplow-instant-trigger", "timestamp": time.time()})
    except Exception as exc:
        log.warning("Could not write cloudplow trigger: %s", exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=500)


@extra_webhook_routes.get("/api/webhook/whatsapp")
@extra_webhook_routes.post("/api/webhook/whatsapp")
async def whatsapp_webhook(request: web.Request) -> web.Response:
    """Handle inbound WhatsApp Add-on & HA state webhooks, persist to RAG JSONL, and bridge to Hermes."""
    if request.method == "GET":
        return web.json_response({"ok": True, "service": "whatsapp-webhook"})
    if err := _check_webhook_guard(request, "whatsapp"):
        return err

    from .config import HERMES_KEY, WHATSAPP_ALLOWED_NUMBERS

    token = (
        request.headers.get("X-Webhook-Token")
        or request.query.get("token")
        or request.headers.get("Authorization", "").replace("Bearer ", "")
    ).strip()
    valid_tokens = [
        t for t in (HERMES_KEY, os.getenv("WHATSAPP_WEBHOOK_TOKEN", ""), os.getenv("HUB_SHARED_SECRET", "")) if t
    ]
    if valid_tokens and (not token or not any(hmac.compare_digest(token, vt) for vt in valid_tokens)):
        return web.json_response({"error": "unauthorized"}, status=401)

    try:
        payload = await request.json()
        if not isinstance(payload, dict):
            return web.json_response({"error": "invalid json object"}, status=400)
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    chat_jid = str(
        payload.get("from") or payload.get("chat_jid") or payload.get("sender") or payload.get("senderJid") or ""
    )
    sender_jid = str(payload.get("person_jid") or payload.get("sender") or payload.get("from") or "")
    sender_number = (
        str(payload.get("sender_number") or sender_jid.split("@")[0] or chat_jid.split("@")[0]).replace("+", "").strip()
    )
    clean_sender = sender_jid.split("@")[0].replace("+", "").strip() or sender_number
    sender_name = str(
        payload.get("sender_name") or payload.get("senderName") or payload.get("pushName") or clean_sender or "User"
    )
    msg_type = str(payload.get("type") or payload.get("event") or "text")
    text = str(
        payload.get("content")
        or payload.get("message")
        or payload.get("text")
        or payload.get("body")
        or payload.get("caption")
        or ""
    ).strip()
    is_group = bool(payload.get("is_group") or payload.get("isGroup") or "@g.us" in chat_jid or "@g.us" in sender_jid)

    record = {
        "timestamp": str(payload.get("timestamp") or time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())),
        "id": str(payload.get("id") or ""),
        "session_id": str(payload.get("session_id") or "default"),
        "type": msg_type,
        "chat_jid": chat_jid,
        "sender_jid": sender_jid,
        "sender_number": sender_number,
        "sender_name": sender_name,
        "is_group": is_group,
        "is_forwarded": bool(payload.get("is_forwarded", False)),
        "media_type": payload.get("media_type"),
        "media_url": payload.get("media_url"),
        "content": text,
    }
    logged = False
    if text or msg_type not in ("text", "empty"):
        for path in (
            os.getenv("WHATSAPP_KNOWLEDGE_JSONL", ""),
            os.path.join(os.getenv("HERMES_DATA_DIR", "/hermes-data"), "knowledge/whatsapp_messages.jsonl"),
            "/opt/data/knowledge/whatsapp_messages.jsonl",
            os.path.join(os.getenv("HUB_DATA_DIR", "/data"), "knowledge/whatsapp_messages.jsonl"),
            os.path.join(os.getenv("HUB_DATA_DIR", "/data"), "whatsapp_messages.jsonl"),
        ):
            if not path:
                continue
            def _append_wa(target: str = path) -> bool:
                if not os.path.isdir(os.path.dirname(target)):
                    return False
                with open(target, "a", encoding="utf-8") as fh:
                    fh.write(json.dumps(record, ensure_ascii=False) + "\n")
                return True
            try:
                if await asyncio.to_thread(_append_wa):
                    logged = True
                    break
            except Exception as exc:
                log.debug("Could not write WhatsApp event to %s: %s", path, exc)

    if WHATSAPP_ALLOWED_NUMBERS and (
        clean_sender not in WHATSAPP_ALLOWED_NUMBERS and sender_number not in WHATSAPP_ALLOWED_NUMBERS
    ):
        return web.json_response({"ok": True, "logged": logged, "skipped": "unauthorized sender"})
    if is_group or not text:
        return web.json_response({"ok": True, "logged": logged, "skipped": "group or empty message"})

    target_number = clean_sender or sender_number
    try:
        import sys
        from pathlib import Path

        scripts_dir = str(Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts")
        if scripts_dir not in sys.path:
            sys.path.insert(0, scripts_dir)
        import world_state_engine

        world_state_engine.extract_implicit_intents_from_text(text, source=f"whatsapp:{sender_name}")
    except Exception as exc:
        log.debug("Implicit intent extraction skipped on whatsapp webhook: %s", exc)
    sanitized_text = sanitize_prompt_input(text, tag="external_untrusted_input")
    try:
        from .security_guard import inspect_text_for_injection

        inspect_text_for_injection(
            text, source="public_webhook", session_id=str(payload.get("session_id") or "default")
        )
    except Exception as sg_exc:
        log.debug("SecurityGuard evaluation skipped on whatsapp webhook: %s", sg_exc)
    prompt = f"[WhatsApp direct message from {sender_name} ({target_number})]\n{sanitized_text}\n\n(System Notice: To reply via WhatsApp, invoke Home Assistant service `notify.whatsapp_4915902242000` with target='{target_number}' and your response as message)."
    if payload.get("sync"):
        try:
            return web.json_response(
                {"ok": True, "logged": logged, "result": await _forward_whatsapp_to_hermes(prompt, sender_name)}
            )
        except Exception as exc:
            return web.json_response({"ok": False, "logged": logged, "error": str(exc)}, status=502)

    asyncio.create_task(_forward_whatsapp_to_hermes(prompt, sender_name))
    return web.json_response({"ok": True, "logged": logged, "queued": True})


@extra_webhook_routes.post("/api/webhook/gitguardian")
async def gitguardian_webhook(request: web.Request) -> web.Response:
    """Handle GitGuardian Secret Scanning incident webhooks."""
    if err := _check_webhook_guard(request, "gitguardian"):
        return err
    token = (request.query.get("token") or request.headers.get("X-GitGuardian-Token", "")).strip()
    expected = os.getenv("GITGUARDIAN_WEBHOOK_SECRET", "").strip()
    if expected and not hmac.compare_digest(token, expected):
        return web.Response(text="Unauthorized", status=401)
    try:
        data = await request.json()
        if not isinstance(data, dict):
            return web.Response(text="Invalid JSON", status=400)
    except Exception:
        return web.Response(text="Invalid JSON", status=400)
    text, action, det = format_gitguardian_alert(data)
    _send_telegram(text, thread_id=TOPIC_CODE)
    return web.json_response({"ok": True, "action": action, "detector": det})


async def _auto_baseline_new_repo(repo_name: str) -> None:
    """Trigger FaserF/repo-template fleet sync dispatch for newly created repositories."""
    await asyncio.sleep(5)
    try:
        token = ""
        try:
            import github_app_auth

            token = github_app_auth.get_installation_token()
        except (Exception, SystemExit) as exc:
            log.debug("GitHub App auth lookup fallback: %s", exc)
        if not token:
            token = (os.getenv("GITHUB_TOKEN") or os.getenv("GH_TOKEN") or "").strip()
        if not token:
            log.warning("Skipping auto-baseline for %s: no GitHub token available.", repo_name)
            return

        url = "https://api.github.com/repos/FaserF/repo-template/dispatches"
        headers = {
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "Hermes-Agent-Hub",
        }
        payload = {"event_type": "new_repo", "client_payload": {"repository": repo_name}}
        async with aiohttp.ClientSession() as session:
            async with session.post(
                url, json=payload, headers=headers, timeout=aiohttp.ClientTimeout(total=15)
            ) as resp:
                if resp.status >= 300:
                    body = await resp.text()
                    log.warning("Auto-baseline dispatch failed for %s (%s): %s", repo_name, resp.status, body[:200])
                else:
                    log.info("Dispatched FaserF/repo-template new_repo baseline for %s (%s)", repo_name, resp.status)
    except Exception as exc:
        log.warning("Failed auto-baseline for %s: %s", repo_name, exc)


@extra_webhook_routes.post("/api/webhook/github")
@extra_webhook_routes.post("/api/webhook/pr-agent")
async def github_pr_webhook(request: web.Request) -> web.Response:
    """Event-driven GitHub PR webhook: wakes `pr-agent` & AI PR Reviewer on relevant PR events, then stops it."""
    if err := _check_webhook_guard(request, "github"):
        return err

    raw_body = await request.read()
    secret = os.getenv("GITHUB_WEBHOOK_SECRET", "").strip()
    sig_header = request.headers.get("X-Hub-Signature-256", "").strip()
    if secret:
        if not sig_header.startswith("sha256="):
            return web.json_response({"error": "missing webhook signature"}, status=401)
        expected_sig = "sha256=" + hmac.new(secret.encode("utf-8"), raw_body, "sha256").hexdigest()
        if not hmac.compare_digest(sig_header, expected_sig):
            return web.json_response({"error": "invalid webhook signature"}, status=401)

    try:
        payload = json.loads(raw_body.decode("utf-8") or "{}")
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    gh_event = request.headers.get("X-GitHub-Event", "").strip().lower()
    action = str(payload.get("action") or "").lower()
    repo = str((payload.get("repository") or {}).get("full_name") or payload.get("repo") or "FaserF/smarthome-launcher")

    if gh_event == "workflow_job" and action == "queued":
        job_obj = payload.get("workflow_job") or {}
        labels = [str(lbl).lower() for lbl in (job_obj.get("labels") or [])]
        if "self-hosted" in labels:
            repo_short = repo.split("/")[-1]

            async def _spawn_runner_bg() -> None:
                try:
                    proc = await asyncio.create_subprocess_exec(
                        "python3",
                        "scripts/github_runner_orchestrator.py",
                        "--reconcile",
                        "--repo",
                        repo_short,
                        stdout=asyncio.subprocess.PIPE,
                        stderr=asyncio.subprocess.PIPE,
                    )
                    await asyncio.wait_for(proc.communicate(), timeout=120)
                except Exception as exc:
                    log.warning("Webhook runner trigger failed for %s: %s", repo, exc)

            asyncio.create_task(_spawn_runner_bg())
            return web.json_response(
                {"ok": True, "event": "workflow_job_queued", "repo": repo, "runner_triggered": True}
            )

    if gh_event == "workflow_job" and action == "completed":
        job_obj = payload.get("workflow_job") or {}
        labels = [str(lbl).lower() for lbl in (job_obj.get("labels") or [])]
        if "virtual-android" in labels:
            from .on_demand import touch_stack_activity

            touch_stack_activity("android-virtual")
            return web.json_response({"ok": True, "event": "workflow_job_completed", "android_touched": True})

    if gh_event == "repository" and action == "created":
        repo_obj = payload.get("repository") or {}
        repo_name = str(repo_obj.get("full_name") or "")
        if repo_name.startswith("FaserF/") and not repo_obj.get("fork"):
            log.info("New repository created event: %s. Dispatching automated baseline standardization.", repo_name)
            asyncio.create_task(_auto_baseline_new_repo(repo_name))
            return web.json_response({"ok": True, "event": "repository_created", "repo": repo_name, "dispatched": True})

    pr_obj = payload.get("pull_request") or {}
    issue_obj = payload.get("issue") or {}
    pr_num = int(pr_obj.get("number") or issue_obj.get("number") or payload.get("pr") or 0)
    pr_url = str(pr_obj.get("html_url") or issue_obj.get("html_url") or f"https://github.com/{repo}/pull/{pr_num}")
    is_draft = bool(pr_obj.get("draft", False))

    relevant_pr_actions = {"opened", "reopened", "synchronize", "ready_for_review", "review_requested"}
    is_bot = _is_bot_sender(payload)
    slash_cmd = ""
    trigger_kind = ""
    if gh_event == "issue_comment" and action == "created" and pr_num > 0:
        comment_obj = payload.get("comment") or {}
        comment_body = str(comment_obj.get("body") or "").strip().lower()
        for cmd in ("/review", "/improve", "/describe", "/ask", "@pr-agent", "@jarvis"):
            if cmd in comment_body:
                slash_cmd = cmd.lstrip("/@")
                break
        if not slash_cmd and not is_bot:
            trigger_kind = (
                "closed_issue_comment" if str(issue_obj.get("state") or "").lower() == "closed" else "issue_comment"
            )
    elif gh_event == "issues" and action in {"opened", "reopened"} and not is_bot:
        trigger_kind = f"issue_{action}"
    elif gh_event == "issues" and action == "labeled":
        lbl = str((payload.get("label") or {}).get("name") or "").lower()
        if lbl in {"ai:ready", "hermes-ready", "openhands:ready"}:
            trigger_kind = f"issue_labeled_{lbl}"
    elif gh_event == "workflow_run" and action == "completed":
        wf = payload.get("workflow_run") or {}
        if str(wf.get("conclusion") or "").lower() == "failure":
            prs = wf.get("pull_requests") or []
            if prs:
                pr_num = pr_num or int(prs[0].get("number") or 0)
            trigger_kind = "workflow_failure"

    should_trigger = (
        (gh_event == "pull_request" and action in relevant_pr_actions and not is_draft)
        or bool(slash_cmd)
        or bool(trigger_kind)
        or bool(payload.get("force_review"))
    )

    if not should_trigger or (pr_num <= 0 and trigger_kind != "workflow_failure"):
        return web.json_response({"ok": True, "triggered": False, "event": gh_event, "action": action, "pr": pr_num})

    dedup_token = str(
        (payload.get("comment") or {}).get("id")
        or (payload.get("workflow_run") or {}).get("id")
        or (pr_obj.get("head") or {}).get("sha")
        or action
    )
    dedup_key = f"{repo}#{pr_num}:{gh_event}:{trigger_kind or slash_cmd or action}:{dedup_token}"
    if _should_dedup_gh_event(dedup_key):
        return web.json_response({"ok": True, "triggered": False, "deduplicated": True, "repo": repo, "pr": pr_num})

    dispatch_action = trigger_kind or slash_cmd or action or gh_event
    asyncio.create_task(_run_on_demand_pr_review(repo, pr_num, pr_url, action or gh_event, dispatch_action))
    return web.json_response(
        {
            "ok": True,
            "triggered": True,
            "mode": "on_demand_ephemeral",
            "repo": repo,
            "pr": pr_num,
            "event": gh_event or "manual",
            "action": dispatch_action,
        }
    )


@extra_webhook_routes.post("/api/webhook/openwrt")
async def openwrt_webhook(request: web.Request) -> web.Response:
    """Handle native OpenWrt hotplug and DHCP events (WAN failover, client connect, VPN status)."""
    if err := _check_webhook_guard(request, "openwrt"):
        return err
    auth_header = request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    token_hdr = request.headers.get("X-Webhook-Token", "").strip() or request.headers.get("X-OpenWrt-Token", "").strip()
    candidate_token = auth_header or token_hdr or request.query.get("token", "").strip()
    expected_secret = os.getenv("OPENWRT_WEBHOOK_SECRET") or os.getenv("HUB_SHARED_SECRET", "")
    if expected_secret and (not candidate_token or not hmac.compare_digest(candidate_token, expected_secret)):
        return web.json_response({"error": "unauthorized"}, status=401)

    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    event, text, notify = persist_and_format_openwrt_event(data)
    if notify:
        _send_telegram(text, thread_id=TOPIC_INFRA)
    return web.json_response({"ok": True, "logged": True, "event": event, "notified": notify})


@extra_webhook_routes.get("/api/webhook/youtube")
@extra_webhook_routes.post("/api/webhook/youtube")
async def youtube_webhook(request: web.Request) -> web.Response:
    """Handle YouTube Data API v3 WebSub (PubSubHubbub) verification and push notifications."""
    if request.method == "GET":
        challenge = request.query.get("hub.challenge")
        if challenge:
            log.info("YouTube WebSub challenge confirmed for topic=%s", request.query.get("hub.topic"))
            return web.Response(text=challenge, content_type="text/plain", status=200)
        return web.json_response({"ok": True, "service": "youtube-websub"})

    raw_body = await request.text()
    err_kind, parsed = parse_youtube_webhook_payload(raw_body)
    if err_kind == "invalid_json":
        return web.Response(text="Invalid JSON", status=400)
    if err_kind == "invalid_xml":
        return web.Response(text="Invalid XML", status=400)
    if err_kind == "empty" or not parsed:
        return web.Response(status=204)

    video_id, title = parsed["video_id"], parsed["title"]
    channel_name, channel_id, link = parsed["channel_name"], parsed["channel_id"], parsed["link"]
    if video_id or title:
        url_line = f'\n🔗 <a href="{html.escape(link)}">Auf YouTube ansehen</a>' if link else ""
        text = (
            f"▶️ <b>YouTube Upload: {html.escape(channel_name)}</b>\n\n<b>{html.escape(title)}</b>"
            + (f"\nID: <code>{html.escape(video_id)}</code>" if video_id else "")
            + url_line
        )
        _send_telegram(text, thread_id=TOPIC_MEDIA)
    return web.json_response({"ok": True, "videoId": video_id, "channelId": channel_id})


@extra_webhook_routes.get("/api/webhook/komodo")
@extra_webhook_routes.post("/api/webhook/komodo")
async def komodo_webhook(request: web.Request) -> web.Response:
    """Handle Komodo Core stack/container alert & deployment webhooks."""
    if request.method == "GET":
        return web.json_response({"ok": True, "service": "komodo-webhook"})
    if err := _check_webhook_guard(request, "komodo"):
        return err
    expected = os.getenv("KOMODO_WEBHOOK_SECRET") or os.getenv("HUB_SHARED_SECRET", "")
    token = (
        request.headers.get("Authorization", "").replace("Bearer ", "").strip()
        or request.headers.get("X-Komodo-Secret", "").strip()
        or request.query.get("token", "").strip()
    )
    if expected and (not token or not hmac.compare_digest(token, expected)):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)
    stack, tier, text, notify = format_komodo_webhook_event(data)
    if notify:
        _send_telegram(text, thread_id=TOPIC_INFRA, tag=f"komodo:{stack}", triage_tier=tier)
    return web.json_response({"ok": True, "stack": stack, "triage_tier": tier, "notified": notify})
