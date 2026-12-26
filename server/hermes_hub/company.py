"""Company hierarchy, organigram structure, and dynamic staff management for FaserF."""

import asyncio
import glob
import json
import logging
import os
import re

from aiohttp import web

log = logging.getLogger("hub.company")
company_routes = web.RouteTableDef()

_DATA_DIR = os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "/data"
_HERMES_DATA_DIR = os.getenv("HERMES_DATA_DIR") or "/hermes-data"

KNOWLEDGE_PATHS = [
    os.path.join(os.path.dirname(os.path.dirname(__file__)), "personal", "hermes", "memories/staff/registry.json"),
    os.path.join(_DATA_DIR, "memories/staff/registry.json"),
    os.path.join(_DATA_DIR, "staff/registry.json"),
    os.path.join(_HERMES_DATA_DIR, "knowledge/memories/staff/registry.json"),
    "/opt/data/memories/staff/registry.json",
    os.path.join(os.path.dirname(__file__), "static", "memories/staff/registry.json"),
]

STAFF_DIRS = [
    os.path.join(os.path.dirname(os.path.dirname(__file__)), "personal", "hermes", "staff_memories"),
    os.path.join(_DATA_DIR, "staff"),
    os.path.join(_HERMES_DATA_DIR, "knowledge/staff"),
    "/opt/data/memories/staff",
    os.path.join(_HERMES_DATA_DIR, "memories/staff"),
]

PROPOSALS_PATHS = [
    os.path.join(_DATA_DIR, "hiring_proposals.json"),
    "/opt/data/hiring_proposals.json",
]


def load_raw_registry() -> list[dict]:
    # 1. Read explicit registry json
    for p in KNOWLEDGE_PATHS:
        if os.path.isfile(p):
            try:
                with open(p, encoding="utf-8") as f:
                    reg = json.load(f)
                    if isinstance(reg, list) and reg:
                        return reg
            except Exception as exc:
                log.warning("Failed reading staff registry from %s: %s", p, exc)

    # 2. Dynamic discovery fallback: Scan memory files directly
    discovered = []
    seen_ids = set()
    for sdir in STAFF_DIRS:
        if not os.path.isdir(sdir):
            continue
        for md_file in glob.glob(os.path.join(sdir, "*.md")):
            sid = os.path.splitext(os.path.basename(md_file))[0]
            if sid in seen_ids or sid.startswith("."):
                continue
            seen_ids.add(sid)
            discovered.append(
                {
                    "id": sid,
                    "title": sid.replace("-", " ").title() + " Specialist",
                    "description": f"Autonomously discovered specialist agent managing {sid}.",
                    "model": "fast-cascade",
                    "mcp_servers": ["mcphub", "jarvis"],
                    "memory_path": md_file,
                }
            )
    return discovered


def read_staff_memory(staff_id: str) -> dict:
    for sdir in STAFF_DIRS:
        fpath = os.path.join(sdir, f"{staff_id}.md")
        if os.path.isfile(fpath):
            try:
                with open(fpath, encoding="utf-8") as f:
                    content = f.read()
                mtime = os.path.getmtime(fpath)
                return {
                    "content": content,
                    "mtime": mtime,
                    "size_chars": len(content),
                }
            except Exception as exc:
                log.warning("Failed reading memory for %s: %s", staff_id, exc)
    return {"content": "", "mtime": 0, "size_chars": 0}


def infer_department_metadata(item: dict, mem_content: str) -> dict:
    """Dynamically determine department, avatar and relationships without hardcoding."""
    # 1. Check if department is already defined in item
    dept = item.get("department")
    avatar = item.get("avatar")
    color = item.get("color")
    collaborates = item.get("collaborates") or []

    # 2. Extract from markdown content header if available
    if not dept and mem_content:
        dept_match = re.search(r"(?i)^[#-]\s*(?:Department|Abteilung)\s*:\s*(.*)", mem_content, re.MULTILINE)
        if dept_match:
            dept = dept_match.group(1).strip()

    # 3. Dynamic inference by keywords in id or title
    sid = item.get("id", "").lower()
    title = item.get("title", "").lower()
    combined = f"{sid} {title}"

    if not dept:
        if any(w in combined for w in ["infra", "komodo", "docker", "sre", "cloud", "server", "linux"]):
            dept = "Infrastructure & Security"
            avatar = avatar or "🖥️"
            color = color or "cyan"
        elif any(w in combined for w in ["code", "architect", "github", "software", "dev", "frontend", "backend"]):
            dept = "Engineering & Development"
            avatar = avatar or "💻"
            color = color or "indigo"
        elif any(w in combined for w in ["smart", "home", "media", "iot", "ha", "living", "jellyfin"]):
            dept = "Smart Living & IoT"
            avatar = avatar or "🏠"
            color = color or "emerald"
        elif any(w in combined for w in ["office", "comm", "mail", "teams", "calendar", "paperless", "identity"]):
            dept = "Executive Office & Identity"
            avatar = avatar or "📋"
            color = color or "purple"
        elif any(w in combined for w in ["qa", "test", "inspect", "playwright", "telemetry", "e2e"]):
            dept = "Quality Assurance & Telemetry"
            avatar = avatar or "🔍"
            color = color or "amber"
        elif any(w in combined for w in ["janitor", "governance", "healing", "lifecycle", "watchdog", "recruit"]):
            dept = "Governance & SRE"
            avatar = avatar or "🛡️"
            color = color or "rose"
        elif any(w in combined for w in ["finance", "legal", "bank", "trade", "contract", "procure"]):
            dept = "Finance & Operations"
            avatar = avatar or "💼"
            color = color or "blue"
        elif any(w in combined for w in ["device", "hardware", "worker", "gpu", "rtx", "dell", "mobile", "pc"]):
            dept = "Hardware & Compute Workers"
            avatar = avatar or "🎮"
            color = color or "teal"
        else:
            dept = "Special Operations"
            avatar = avatar or "🤖"
            color = color or "cyan"

    if not avatar:
        avatar = "🤖"
    if not color:
        color = "cyan"

    return {
        "department": dept,
        "reports_to": item.get("reports_to", "hermes"),
        "collaborates": collaborates,
        "avatar": avatar,
        "color": color,
    }


def calculate_employee_live_state(sid: str, last_active: float, meta: dict, active_agents: set) -> tuple[str, str]:
    import time

    now = time.time()
    if sid in active_agents or meta.get("busy"):
        return "busy", "Busy"
    if "devices" in sid or "dell" in sid:
        if not meta.get("dell_active", False):
            return "absent", "Standby (WoL)"
    if last_active > 0:
        idle_duration = now - last_active
        if idle_duration < 180:
            return "busy", "Busy (Recently active)"
        elif idle_duration > 1800:
            return "idle_long", "Idle"
        else:
            return "available", "Available"
    return "available", "Available"


def build_company_organigram() -> dict:
    registry = load_raw_registry()
    employees = []

    for item in registry:
        sid = item.get("id", "")
        mem = read_staff_memory(sid)
        meta = infer_department_metadata(item, mem["content"])

        employees.append(
            {
                "id": sid,
                "title": item.get("title", sid),
                "description": item.get("description", ""),
                "department": meta["department"],
                "reports_to": meta["reports_to"],
                "collaborates": meta["collaborates"],
                "avatar": meta["avatar"],
                "color": meta["color"],
                "model": item.get("model", "fast-cascade"),
                "mcp_servers": item.get("mcp_servers", []),
                "memory_chars": mem["size_chars"],
                "last_active": mem["mtime"],
                "memory_preview": mem["content"][:400] if mem["content"] else "",
                "live_state": calculate_employee_live_state(sid, mem["mtime"], meta, set())[0],
                "live_label": calculate_employee_live_state(sid, mem["mtime"], meta, set())[1],
            }
        )

    founder = {
        "id": os.getenv("COMPANY_OWNER_ID", "owner"),
        "name": os.getenv("COMPANY_OWNER_NAME", "Smart Home Launcher Contributors"),
        "title": "Owner & System Architect",
        "role": "Chief Decision Maker & Principal",
        "type": "human",
        "avatar": "👑",
        "status": "Online (Principal)",
        "location": os.getenv("COMPANY_OWNER_LOCATION", "Remote"),
        "direct_reports": ["hermes"],
    }

    ceo = {
        "id": "hermes",
        "name": "Hermes",
        "title": "Chief Executive Agent / Managing Director",
        "role": "General Intake, Router, Conductor & Executive Orchestrator",
        "type": "ai_lead",
        "avatar": "⚡",
        "status": "Active 24/7",
        "model": "Kilo / Hermes Hybrid Cascade",
        "reports_to": os.getenv("COMPANY_OWNER_ID", "owner"),
        "manages_count": len(employees),
    }

    departments = sorted(list({e["department"] for e in employees}))

    return {
        "company_name": "FaserF",
        "tagline": "Autonomous Multi-Agent AI Operations & Infrastructure",
        "founder": founder,
        "ceo": ceo,
        "departments": departments,
        "employees": employees,
        "stats": {
            "total_specialists": len(employees),
            "total_departments": len(departments),
            "active_framework": "Hermes Agent Stack (24/7)",
            "governance": "Telegram 1-Click Human-in-the-Loop Gate",
        },
    }


@company_routes.get("/api/company/organigram")
async def get_organigram_endpoint(_request: web.Request) -> web.Response:
    try:
        data = build_company_organigram()
        return web.json_response(data)
    except Exception as exc:
        log.exception("Error building organigram: %s", exc)
        return web.json_response({"error": str(exc)}, status=500)


@company_routes.get("/api/company/team")
async def get_team_endpoint(_request: web.Request) -> web.Response:
    organigram = build_company_organigram()
    return web.json_response({"team": organigram.get("employees", [])})


def _read_proposals_sync() -> list[dict]:
    for p in PROPOSALS_PATHS:
        if os.path.isfile(p):
            try:
                with open(p, encoding="utf-8") as f:
                    return json.load(f)
            except Exception as exc:
                log.warning("Failed reading hiring proposals: %s", exc)
    return []


def _approve_proposal_sync(pid: str) -> None:
    proposals = []
    found_p = None
    target_prop_path = None
    for p in PROPOSALS_PATHS:
        if os.path.isfile(p):
            try:
                with open(p, encoding="utf-8") as f:
                    proposals = json.load(f)
                    target_prop_path = p
                    break
            except Exception as exc:
                log.debug("Failed reading proposals from %s: %s", p, exc)

    if proposals:
        for p in proposals:
            if p.get("id") == pid:
                found_p = p
                break

    if found_p:
        reg = load_raw_registry()
        if not any(e.get("id") == pid for e in reg):
            reg.append(
                {
                    "id": pid,
                    "title": found_p.get("title", pid),
                    "description": found_p.get("reason", ""),
                    "department": found_p.get("department", "Special Operations"),
                    "model": found_p.get("suggested_model", "fast-cascade"),
                    "mcp_servers": found_p.get("suggested_mcp", ["mcphub", "jarvis"]),
                    "memory_path": f"/opt/data/memories/staff/{pid}.md",
                }
            )
            for reg_path in KNOWLEDGE_PATHS:
                if os.path.isfile(reg_path) or reg_path == "/data/memories/staff/registry.json":
                    try:
                        os.makedirs(os.path.dirname(reg_path), exist_ok=True)
                        with open(reg_path, "w", encoding="utf-8") as f:
                            json.dump(reg, f, indent=2, ensure_ascii=False)
                    except Exception as exc:
                        log.warning("Could not write registry to %s: %s", reg_path, exc)

        for sdir in STAFF_DIRS:
            if os.path.isdir(sdir):
                mem_file = os.path.join(sdir, f"{pid}.md")
                if not os.path.exists(mem_file):
                    try:
                        with open(mem_file, "w", encoding="utf-8") as f:
                            f.write(
                                f"# {found_p.get('title', pid)} Memory\n"
                                f"- Department: {found_p.get('department', 'Special Operations')}\n"
                                f"- Role: {found_p.get('reason', '')}\n"
                                f"- Tools: {', '.join(found_p.get('suggested_mcp', []))}\n"
                            )
                    except Exception as exc:
                        log.warning("Could not write initial memory %s: %s", mem_file, exc)

        remaining = [p for p in proposals if p.get("id") != pid]
        if target_prop_path:
            try:
                with open(target_prop_path, "w", encoding="utf-8") as f:
                    json.dump(remaining, f, indent=2, ensure_ascii=False)
            except Exception as exc:
                log.debug("Could not persist remaining proposals to %s: %s", target_prop_path, exc)


def _reject_proposal_sync(pid: str) -> tuple[bool, str | None]:
    for p in PROPOSALS_PATHS:
        if os.path.isfile(p):
            try:
                with open(p, encoding="utf-8") as f:
                    proposals = json.load(f)
                remaining = [item for item in proposals if item.get("id") != pid]
                with open(p, "w", encoding="utf-8") as f:
                    json.dump(remaining, f, indent=2, ensure_ascii=False)
                return True, None
            except Exception as exc:
                log.warning("Failed rejecting proposal %s: %s", pid, exc)
                return False, str(exc)
    return True, None


@company_routes.get("/api/company/proposals")
async def get_hiring_proposals(_request: web.Request) -> web.Response:
    proposals = await asyncio.to_thread(_read_proposals_sync)
    return web.json_response({"proposals": proposals})


@company_routes.post("/api/company/proposals/{pid}/approve")
async def approve_hiring_proposal(request: web.Request) -> web.Response:
    raw_pid = request.match_info.get("pid", "")
    pid = os.path.basename(raw_pid).strip()
    if not pid or pid != raw_pid or "/" in raw_pid or "\\" in raw_pid:
        return web.json_response({"error": "Invalid proposal ID"}, status=400)
    await asyncio.to_thread(_approve_proposal_sync, pid)
    return web.json_response(
        {
            "ok": True,
            "message": f"Proposal {pid} approved. Employee autonomously onboarded into registry.",
        }
    )


@company_routes.post("/api/company/proposals/{pid}/reject")
async def reject_hiring_proposal(request: web.Request) -> web.Response:
    raw_pid = request.match_info.get("pid", "")
    pid = os.path.basename(raw_pid).strip()
    if not pid or pid != raw_pid or "/" in raw_pid or "\\" in raw_pid:
        return web.json_response({"error": "Invalid proposal ID"}, status=400)
    ok, err = await asyncio.to_thread(_reject_proposal_sync, pid)
    if not ok:
        return web.json_response({"error": err or "failed"}, status=500)
    return web.json_response({"ok": True, "rejected": pid})
