"""Conductor runner catalog, coworker route mapping, placement, and DAG decomposition."""

from __future__ import annotations

from server.bootstrap_config import get_configured_fleet_nodes

from .smart_queue import DAGEngine, TaskPriority

COWORKER_ROUTES: dict[str, list[str]] = {
    "infra-ops": ["komodo", "dns", "cloudflare"],
    "code-architect": ["compute-workers", "github", "docs"],
    "smarthome-media": ["home-assistant", "media-arr", "jellyfin"],
    "qa-inspector": ["playwright"],
    "devices-worker": ["workstation", "android-adb", "mobile-link"],
}

_DEFAULT_RUNNERS = [
    {
        "id": "primary-node",
        "url": "http://paseo:6767",
        "name": "Primary Hub Node",
        "clis": [{"profile": "opencode"}, {"profile": "hermes"}],
    },
]

# Configured runners come from server-config.yaml (fleet.nodes), falling back to the primary node.
RUNNERS: list[dict[str, object]] = get_configured_fleet_nodes() or list(_DEFAULT_RUNNERS)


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
            "agy",
            "paseo",
            "a2a",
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
