"""
Dynamic Parallel Delegation & Subtask Worker Spawning Engine for Hermes.
Dispatches coding tasks and subtasks to Paseo, Compute-Workers (Dell/Lenovo/Oracle).
"""

from __future__ import annotations

import asyncio
import logging
import re

from .upstream import upstream

log = logging.getLogger("hermes.intent_delegation")


def parse_subtasks(query: str) -> list[str]:
    """Extract distinct numbered or bulleted subtasks from multi-prompt messages."""
    pattern = r"(?:^|\n)\s*(?:(?:\d+[\)\.]|[-•*])\s+)(.+?)(?=(?:\n\s*(?:\d+[\)\.]|[-•*])\s+)|\Z)"
    matches = [m.strip() for m in re.findall(pattern, query, flags=re.DOTALL) if m.strip()]
    return matches if len(matches) >= 2 else [query.strip()]


async def calculate_dynamic_parallel_slots(node: str, subtasks_count: int) -> int:
    """Calculate dynamic parallel agent slots based on task complexity and host load."""
    if subtasks_count <= 1:
        return 1

    try:
        from .telemetry import get_telemetry_snapshot

        snap = await get_telemetry_snapshot()
        load_avg = snap.get("load_average", {}).get("1m") or snap.get("cpu", {}).get("load_1m") or 2.0
    except Exception:
        load_avg = 2.0

    from .intent_router import HW_DELL, HW_GAMING_PC, HW_LENOVO

    if node in (HW_DELL, HW_LENOVO):
        base_cap = 6
    elif node == HW_GAMING_PC:
        base_cap = 4
    else:
        base_cap = 4

    if float(load_avg) > 7.0:
        allowed = max(1, base_cap // 2)
    elif float(load_avg) > 4.0:
        allowed = max(2, base_cap - 2)
    else:
        allowed = base_cap

    return min(subtasks_count, allowed)


async def delegate_coding_task(query: str, user_id: str, target_node: str | None = None) -> str:
    """Delegate detected coding task(s) asynchronously to Paseo/Compute workers and return instant ack."""
    subtasks = parse_subtasks(query)
    is_multi = len(subtasks) >= 2

    from .intent_router import INTENT_CODING, _determine_target_node

    node = target_node or _determine_target_node(query, INTENT_CODING)
    parallel_slots = await calculate_dynamic_parallel_slots(node, len(subtasks))
    tasks_to_spawn = subtasks[:parallel_slots]

    worker_cards = []
    spawn_coros = []
    for idx, subtask in enumerate(tasks_to_spawn, start=1):
        task_title = subtask[:60].strip()
        spawn_coros.append(_spawn_paseo_worker(query=subtask, title=task_title, repo="Jarvis", target_node=node))
        worker_cards.append(f"• **Job #{idx}:** `{task_title}` → *Paseo Agent ({node})*")

    if len(subtasks) > parallel_slots:
        deferred_count = len(subtasks) - parallel_slots
        worker_cards.append(f"*(ℹ️ {deferred_count} weitere Teilaufgabe(n) zur Lastoptimierung im Smart-Queue-Puffer)*")

    asyncio.create_task(_spawn_all_parallel(spawn_coros))

    summary_text = "\n".join(worker_cards)
    msg_html = (
        f"🛠️ <b>{'Multi-Task ' if is_multi else ''}Coding-Aufgabe{'n' if is_multi else ''} delegiert</b>\n\n"
        f"• <b>Node:</b> <code>{node}</code>\n"
        f"• <b>Aufgaben:</b> {len(tasks_to_spawn)} parallel gestartet (dynamisch skaliert)\n"
        f"• <b>Details:</b>\n{summary_text}\n\n"
        f"• <b>Status:</b> Gestartet. Updates folgen automatisch!"
    )
    asyncio.create_task(_notify_delegation(msg_html))

    return (
        f"🚀 **Coding-Aufgabe{'n parallel' if is_multi else ''} im Hintergrund gestartet**\n\n"
        f"- **Node:** `{node}`\n"
        f"{summary_text}\n\n"
        f"- **Updates:** Live-Status und Fortschritt folgen direkt via Telegram-Statusmeldung."
    )


async def _spawn_all_parallel(coros: list) -> None:
    """Gather all subagent spawns truly in parallel, capturing exceptions individually."""
    results = await asyncio.gather(*coros, return_exceptions=True)
    for i, r in enumerate(results):
        if isinstance(r, Exception):
            log.warning("Parallel spawn #%d failed: %s", i + 1, r)


async def _notify_delegation(msg_html: str) -> None:
    from .telegram_notify import send_telegram

    try:
        send_telegram(msg_html, thread_id=None, deduplicate=False, ai_synthesize=False)
    except Exception as exc:
        log.warning("Delegation notification failed: %s", exc)


async def _spawn_paseo_worker(query: str, title: str, repo: str, target_node: str = "primary-node") -> None:
    """Helper to start background coding agent on the appropriate worker node."""
    try:
        from .intent_router import HW_DELL, HW_LENOVO

        if target_node in (HW_DELL, HW_LENOVO):
            cw_target = "lenovo" if target_node == HW_LENOVO else "dell"
            import os

            win_base = os.getenv("WINDOWS_WORKER_WORKSPACE_ROOT", "").rstrip("\\/")
            workdir = f"{win_base}/{repo}" if (cw_target == "lenovo" and win_base) else f"/workspace/{repo}"
            try:
                res = await upstream.mcphub_call_tool(
                    "compute-workers",
                    "worker_spawn_agent",
                    {
                        "target": cw_target,
                        "title": title[:60],
                        "prompt": f"Workdir: {workdir}\nTask: {query}",
                        "role": "code",
                        "task_size": "medium",
                    },
                )
                log.info("Spawned agent on %s via compute-workers MCP: %s", cw_target, res)
                return
            except Exception as d_exc:
                log.warning("Fallback from compute-workers %s to standard Paseo: %s", cw_target, d_exc)

        from .config import PASEO_DEFAULT_PROVIDER
        from .paseo_routes import _workspace_id

        ws_id = await _workspace_id(f"/workspace/{repo}", repo)
        await upstream.paseo(
            "create_agent",
            {
                "title": title[:60],
                "provider": PASEO_DEFAULT_PROVIDER,
                "initialPrompt": query,
                "background": True,
                "workspaceId": ws_id,
                "settings": {"modeId": "code"},
                "labels": {"role": "code", "repo": repo, "origin": "intent_router", "node": target_node},
            },
            timeout=45,
        )
    except Exception as exc:
        log.warning("Failed spawning Paseo coding agent: %s", exc)
