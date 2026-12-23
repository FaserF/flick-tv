"""Conductor runner catalog, coworker route mapping, placement, and DAG decomposition."""

from __future__ import annotations

from .smart_queue import DAGEngine, TaskPriority

COWORKER_ROUTES: dict[str, list[str]] = {
    "infra-ops": ["komodo", "shielddns", "cloudflare"],
    "code-architect": ["compute-workers", "github", "openwiki"],
    "smarthome-media": ["home-assistant", "media-arr", "jellyfin"],
    "qa-inspector": ["playwright"],
    "devices-worker": ["gaming-pc", "android-adb", "mobile-link"],
}

RUNNERS = [
    {
        "id": "primary-node",
        "url": "http://paseo:6767",
        "name": "Oracle VM (ARM64 Edge)",
        "clis": [{"profile": "opencode"}, {"profile": "kilo"}, {"profile": "hermes"}],
    },
    {
        "id": "build-worker",
        "url": "http://127.0.0.1:8090",
        "name": "Dell Precision Worker (32GB RAM)",
        "clis": [
            {"profile": "opencode"},
            {"profile": "kilo"},
            {"profile": "docker"},
            {"profile": "playwright"},
        ],
    },
    {
        "id": "gaming-pc",
        "url": "http://127.0.0.1:8090",
        "name": "Gaming PC Worker (RTX 3060 12GB VRAM / i5-12400F)",
        "clis": [
            {"profile": "opencode"},
            {"profile": "antigravity"},
            {"profile": "kilo"},
            {"profile": "hermes"},
            {"profile": "playwright"},
        ],
    },
    {
        "id": "ha-paseo",
        "url": "http://127.0.0.1:8090",
        "name": "Home Assistant OS Worker",
        "clis": [{"profile": "paseo"}, {"profile": "ha-config"}],
    },
    {
        "id": "notebook-worker",
        "url": "http://127.0.0.1:8090",
        "name": "Dell Latitude 7490 Windows 11 Notebook Worker (i5-8350U / 8GB RAM)",
        "clis": [{"profile": "opencode"}, {"profile": "antigravity"}, {"profile": "paseo"}, {"profile": "hermes"}],
    },
    {
        "id": "jules-cloud",
        "url": "http://mcphub:3000/mcp/google-jules",
        "name": "Google Jules Fleet (10 Cloud Accounts)",
        "clis": [
            {"profile": "jules"},
            {"profile": "github-workflow"},
            {"profile": "cloud-agent"},
        ],
    },
]


def select_target_runner(prompt: str) -> str:
    """Select the optimal Conductor runner via capability matrix & workload hints."""
    prompt_lower = prompt.lower()
    if any(
        k in prompt_lower
        for k in ("docker build", "playwright", "test suite", "compile", "heavy", "benchmark", "pytest", "dind")
    ):
        return "build-worker"
    if any(
        k in prompt_lower
        for k in (
            "rtx",
            "3060",
            "qlora",
            "vram",
            "win32",
            "uia",
            "windows automation",
            "gaming-pc",
            "gaming pc",
            "desktop-node",
        )
    ):
        return "gaming-pc"
    if any(
        k in prompt_lower
        for k in ("lenovo", "thinkpad", "latitude", "laptop-worker", "notebook-worker", "lenovo-laptop", "notebook")
    ):
        return "notebook-worker"
    if any(k in prompt_lower for k in ("home assistant", "ha-config", "automation", "lovelace", "blueprint")):
        return "ha-paseo"
    if any(
        k in prompt_lower
        for k in ("greenfield", "scaffold", "cross-file", "cloud-fleet", "github repo", "pull request")
    ):
        return "build-worker"
    return "primary-node"


def decompose_prompt_to_dag(prompt: str) -> DAGEngine:
    """Decompose a multi-part request into a Directed Acyclic Graph routed across specialized coworkers."""
    engine = DAGEngine(max_concurrency=5)
    p_lower = prompt.lower()
    prev_ids: list[str] = []

    if any(k in p_lower for k in ("komodo", "docker", "container", "dns", "cloudflare", "deploy", "infra")):
        n = engine.add_node(
            "infra_ops_stage",
            "infra-ops",
            {"prompt": prompt, "mcps": COWORKER_ROUTES["infra-ops"]},
            priority=TaskPriority.HIGH,
        )
        prev_ids.append(n.task_id)
    if any(
        k in p_lower
        for k in (
            "code",
            "refactor",
            "bug",
            "pr",
            "github",
            "jules",
            "openhands",
            "swe",
            "issue",
            "pytest",
            "compile",
            "build",
        )
    ):
        n = engine.add_node(
            "code_architect_stage",
            "code-architect",
            {"prompt": prompt, "mcps": COWORKER_ROUTES["code-architect"]},
            depends_on=list(prev_ids),
            priority=TaskPriority.NORMAL,
        )
        prev_ids = [n.task_id]
    if any(k in p_lower for k in ("home assistant", "ha", "light", "media", "jellyfin", "sonarr", "radarr")):
        n = engine.add_node(
            "smarthome_media_stage",
            "smarthome-media",
            {"prompt": prompt, "mcps": COWORKER_ROUTES["smarthome-media"]},
            depends_on=list(prev_ids),
            priority=TaskPriority.NORMAL,
        )
        prev_ids.append(n.task_id)
    if any(k in p_lower for k in ("gaming-pc", "rtx", "3060", "android", "pixel", "mobile", "adb")):
        n = engine.add_node(
            "devices_worker_stage",
            "devices-worker",
            {"prompt": prompt, "mcps": COWORKER_ROUTES["devices-worker"]},
            depends_on=list(prev_ids),
            priority=TaskPriority.NORMAL,
        )
        prev_ids.append(n.task_id)
    if any(k in p_lower for k in ("playwright", "ui", "frontend", "verify", "qa", "screenshot", "e2e")):
        n = engine.add_node(
            "qa_inspector_stage",
            "qa-inspector",
            {"prompt": prompt, "mcps": COWORKER_ROUTES["qa-inspector"]},
            depends_on=list(prev_ids),
            priority=TaskPriority.LOW,
        )
        prev_ids = [n.task_id]

    if not engine.nodes:
        engine.add_node(
            "primary_execution", "code-architect", {"prompt": prompt, "mcps": COWORKER_ROUTES["code-architect"]}
        )
    return engine
