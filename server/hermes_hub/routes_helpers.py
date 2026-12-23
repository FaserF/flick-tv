"""Cohesive helper functions for dashboard API routes (models catalog, SSE deltas, chat streaming)."""

from __future__ import annotations

import asyncio
import json
import logging
import uuid
from typing import Any

from aiohttp import web

from .hermes_profiles import (
    fetch_specialist_sessions_async,
    get_specialist_sessions,
)
from .upstream import UpstreamError, upstream
from .users import (
    bind_session_owner,
    detect_topic_id,
    filter_sessions_for_user,
    get_local_sessions,
    get_user_profile,
)

log = logging.getLogger("hub.routes")


def _extract_sse_deltas(chunk: bytes) -> str:
    """Extract assistant delta text from raw SSE chunk bytes for local session history persistence."""
    out = []
    text = chunk.decode("utf-8", errors="ignore")
    cur_evt = "message"
    for line in text.splitlines():
        line_s = line.strip()
        if line_s.startswith("event:"):
            cur_evt = line_s[6:].strip()
        elif line_s.startswith("data:"):
            d_str = line_s[5:].strip()
            if (
                not d_str
                or d_str == "[DONE]"
                or cur_evt in ("assistant.completed", "run.completed", "run.started", "message.started", "done")
            ):
                continue
            try:
                obj = json.loads(d_str)
                if isinstance(obj, dict) and obj.get("delta"):
                    out.append(str(obj["delta"]))
            except Exception:
                continue
    return "".join(out)


async def build_models_payload() -> dict[str, Any]:
    """Build normalized OmniRoute cascades and direct models payload."""
    raw_models, raw_combos = await asyncio.gather(
        upstream.omniroute_models(), upstream.omniroute_combos(), return_exceptions=True
    )
    models = raw_models if isinstance(raw_models, list) else []
    combos = raw_combos if isinstance(raw_combos, list) else []
    cascades, direct_models, seen = [], [], set()

    for c in combos:
        cid = c.get("name") or c.get("id", "")
        if not cid or c.get("isHidden", False) or cid in seen:
            continue
        seen.add(cid)
        cascades.append(
            {
                "id": cid,
                "name": cid,
                "is_cascade": True,
                "is_default": cid in ("personal-gemini-fast-cascade", "fast-cascade"),
            }
        )

    for m in models:
        mid = m.get("id", "")
        if not mid or any(mid.startswith(p) for p in ("stt-", "tts-", "image-", "audio-transcribe-", "cf/@cf/")):
            continue
        is_casc = "cascade" in mid or mid.startswith("auto/")
        if is_casc and mid not in seen:
            seen.add(mid)
            cascades.append(
                {
                    "id": mid,
                    "name": m.get("name") or mid,
                    "is_cascade": True,
                    "is_default": mid in ("personal-gemini-fast-cascade", "fast-cascade"),
                }
            )
        elif not is_casc and not ("/" in mid or "@" in mid):
            direct_models.append({"id": mid, "name": m.get("name") or mid, "is_cascade": False, "is_default": False})

    priority_order = (
        "personal-gemini-fast-cascade",
        "gemini-fast-llm",
        "custom-fabian-ai",
        "gemini-assistant-cascade",
        "domain-rag-cascade",
        "fast-cascade",
        "chat-cascade",
        "coding-cascade",
    )
    cascades.sort(key=lambda x: tuple(x["id"] != p for p in priority_order) + (x["id"],))
    direct_models.sort(key=lambda x: x["id"])
    if not cascades:
        for d in ("fast-cascade", "chat-cascade", "coding-cascade"):
            cascades.append({"id": d, "name": d, "is_cascade": True, "is_default": d == "fast-cascade"})

    return {
        "default": cascades[0]["id"] if cascades else "personal-gemini-fast-cascade",
        "cascades": cascades,
        "models": direct_models,
        "all": cascades + direct_models,
    }


async def merge_hermes_sessions_for_user(
    uid: str, remote_items: list[dict[str, Any]], topic_filter: str | None
) -> list[dict[str, Any]]:
    """Merge local, upstream, and specialist profile sessions sorted by recency."""
    local_items = get_local_sessions(uid)
    combined_dict = {str(s["id"]): s for s in local_items}
    for r in remote_items:
        rid = str(r.get("id"))
        if rid not in combined_dict:
            if not r.get("topic_id"):
                r["topic_id"] = detect_topic_id(f"{r.get('title', '')} {r.get('preview', '')}")
            combined_dict[rid] = r

    try:
        specialist_list = await fetch_specialist_sessions_async()
        if not specialist_list:
            specialist_list = await asyncio.to_thread(get_specialist_sessions)
        for sp in specialist_list:
            sp_id = str(sp.get("id"))
            if sp_id not in combined_dict:
                combined_dict[sp_id] = sp
            else:
                for k in ("title", "preview", "topic_id", "profile"):
                    if (not combined_dict[sp_id].get(k) or combined_dict[sp_id].get(k) == "None") and sp.get(k):
                        combined_dict[sp_id][k] = sp.get(k)
    except Exception as exc:
        log.debug("Specialist profile session harvest error: %s", exc)

    filtered = filter_sessions_for_user(list(combined_dict.values()), uid)
    if topic_filter:
        filtered = [s for s in filtered if str(s.get("topic_id") or "") == str(topic_filter)]
    filtered.sort(
        key=lambda s: float(s["last_active"]) if str(s.get("last_active") or "").replace(".", "", 1).isdigit() else 0.0,
        reverse=True,
    )
    return filtered


async def stream_hermes_with_omniroute_fallback(
    resp: web.StreamResponse,
    *,
    sid: str,
    uid: str,
    message: str,
    model: str | None,
    raw_model: str,
    target_profile: str | None,
    sys_context: str,
    voice_instruction: str,
    is_voice: bool,
    use_fast_voice_stream: bool,
    image_b64: str,
) -> tuple[bool, list[str]]:
    """Stream response from Hermes upstream with seamless OmniRoute fallback."""
    streamed_successfully = False
    assistant_buf: list[str] = []
    try:
        if use_fast_voice_stream:
            raise UpstreamError("fast_voice_stream")
        try:
            async for chunk in upstream.hermes_stream(sid, message, model=model, profile=target_profile):
                await resp.write(chunk)
                await resp.drain()
                assistant_buf.append(_extract_sse_deltas(chunk))
                streamed_successfully = True
        except UpstreamError as exc:
            if "404" in str(exc) or "session_not_found" in str(exc):
                profile = get_user_profile(uid)
                sess_payload: dict[str, Any] = {
                    "id": sid,
                    "title": f"Assist {sid[:14]} {uuid.uuid4().hex[:4]}",
                    "source": "api_server",
                }
                if model:
                    sess_payload["model"] = model
                if is_voice:
                    sess_payload["system_prompt"] = (
                        f"You are Hermes voice assistant assisting {profile['first_name']}.{voice_instruction}"
                    )
                elif profile["role"] != "owner":
                    sess_payload["system_prompt"] = f"You are Hermes assisting {profile['first_name']}."
                await upstream.hermes("POST", "/api/sessions", sess_payload)
                bind_session_owner(sid, uid)
                async for chunk in upstream.hermes_stream(sid, message, model=model, profile=target_profile):
                    await resp.write(chunk)
                    await resp.drain()
                    assistant_buf.append(_extract_sse_deltas(chunk))
                    streamed_successfully = True
            else:
                raise
    except UpstreamError as exc:
        if str(exc) != "fast_voice_stream":
            log.warning("Hermes upstream unavailable (%s), seamlessly falling back to OmniRoute stream", exc)
        try:
            profile = get_user_profile(uid)
            sys_prompt = (
                f"You are Hermes Copilot assisting {profile['first_name']} directly inside the Windows Desktop / Mobile App. "
                f"Answer directly, helpfully, and concisely in German unless the user writes in English. "
                f"IMPORTANT: Never say that you delegated a task to a subagent or that results will follow later—always analyze the prompt or attached screenshot and answer immediately right here.{(' ' + sys_context) if sys_context else ''}{voice_instruction}"
            )
            prev_msgs = next((s.get("messages", []) for s in get_local_sessions(uid) if str(s.get("id")) == sid), [])
            fallback_model = (
                "chat-cascade"
                if image_b64
                else (
                    raw_model
                    if raw_model
                    and raw_model not in ("auto", "default", "fast-cascade", "personal-gemini-fast-cascade")
                    else "chat-cascade"
                )
            )
            async for chunk in upstream.omniroute_stream(
                prompt=message,
                model=fallback_model,
                system_prompt=sys_prompt,
                history=prev_msgs,
                image_b64=image_b64 or None,
            ):
                await resp.write(chunk)
                await resp.drain()
                assistant_buf.append(_extract_sse_deltas(chunk))
                streamed_successfully = True
        except ConnectionResetError, asyncio.CancelledError:
            log.info("Client disconnected during fallback streaming")
        except Exception as fallback_exc:
            log.warning("OmniRoute fallback also failed: %s", fallback_exc)
            try:
                await resp.write(f'event: run.failed\ndata: {{"error": "{str(fallback_exc)[:200]}"}}\n\n'.encode())
            except (ConnectionResetError, asyncio.CancelledError) as write_exc:
                log.debug("Failed writing fallback error frame: %s", write_exc)
    except ConnectionResetError, asyncio.CancelledError:
        log.info("Client disconnected during Hermes chat SSE stream")
    return streamed_successfully, assistant_buf
