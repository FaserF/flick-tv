"""Autonomous Mega-Task Prompt Optimizer & Clarification Generator for Hermes.

Analyzes complex multi-step user prompts (e.g. end-to-end bot testing, multi-repo refactoring),
evaluates complexity, generates '/grill-me' style clarifying questions with structured choices,
and reformulates messy user requests into canonical engineering & testing specifications with DAG subtasks.
"""

from __future__ import annotations

import re
from typing import Any

# Keywords indicating high complexity / mega-task scope
_TESTING_KEYWORDS = {
    "test",
    "testen",
    "testbot",
    "testgruppe",
    "testaccount",
    "trigger",
    "filter",
    "szenario",
    "aegisbot",
    "e2e",
    "qa",
    "durchtesten",
    "matrix",
}
_INFRA_KEYWORDS = {
    "docker",
    "komodo",
    "container",
    "dell worker",
    "dind",
    "infisical",
    "datenbank",
    "postgres",
    "redis",
    "deploy",
    "instance",
    "instanz",
}
_MULTI_STEP_KEYWORDS = {
    "autonom",
    "selbstständig",
    "komplett",
    "alle",
    "jedes feature",
    "beobachten",
    "einstellungen",
    "workflow",
    "mehrere",
    "dauerhaft",
    "im blick",
}


def evaluate_task_complexity(query: str) -> dict[str, Any]:
    """
    Score task complexity on a 1-10 scale and determine if it qualifies as a Mega-Task.
    Returns complexity score, category tags, detected ambiguities, and clarification options.
    """
    q_low = (query or "").lower()
    score = 1.0
    tags: list[str] = []

    # Check for testing & QA keywords
    test_matches = [w for w in _TESTING_KEYWORDS if w in q_low]
    if test_matches:
        score += min(3.5, len(test_matches) * 0.8)
        tags.append("testing_matrix")

    # Check for infrastructure & docker keywords
    infra_matches = [w for w in _INFRA_KEYWORDS if w in q_low]
    if infra_matches:
        score += min(3.0, len(infra_matches) * 0.7)
        tags.append("infrastructure_docker")

    # Check for multi-step / long-running autonomous flags
    multi_matches = [w for w in _MULTI_STEP_KEYWORDS if w in q_low]
    if multi_matches:
        score += min(2.5, len(multi_matches) * 0.6)
        tags.append("long_running_autonomous")

    # Length & structure bonus
    if len(query) > 300:
        score += 1.5
    elif len(query) > 150:
        score += 0.8

    score = min(10.0, round(score, 1))
    is_mega_task = score >= 6.5

    # Identify ambiguities needing clarification
    ambiguities: list[dict[str, Any]] = []
    if is_mega_task:
        if "token" in q_low or "account" in q_low or "secret" in q_low:
            if "infisical" not in q_low:
                ambiguities.append(
                    {
                        "id": "credential_source",
                        "question": "Woher sollen die Test-Credentials / Tokens bezogen werden?",
                        "options": [
                            "(Empfohlen) Sicher aus Infisical (Projekt Jarvis-Fleet / Pfad prod/test)",
                            "Manuelle einmalige Eingabe über verschlüsselten One-Time-Link",
                        ],
                    }
                )

        if "gruppe" in q_low or "group" in q_low:
            ambiguities.append(
                {
                    "id": "group_isolation",
                    "question": "Welche Isolationsstufe soll für Testgruppen verwendet werden?",
                    "options": [
                        "(Empfohlen) Komplett neu erstellte, isolierte Testgruppen & Channels",
                        "Bestehende Testgruppen wiederverwenden",
                        "Reines passives Shadow-Monitoring bestehender Gruppen",
                    ],
                }
            )

        if "dell" not in q_low and "worker" not in q_low:
            ambiguities.append(
                {
                    "id": "worker_target",
                    "question": "Auf welchem Worker soll die Testsuite / Docker-Umgebung laufen?",
                    "options": [
                        "(Empfohlen) Dell Precision Worker (32GB RAM, isoliertes DinD)",
                        "Oracle VM (Leichtgewichtige Container)",
                    ],
                }
            )

    return {
        "complexity_score": score,
        "is_mega_task": is_mega_task,
        "tags": tags,
        "requires_clarification": len(ambiguities) > 0,
        "clarification_questions": ambiguities,
    }


def reformulate_prompt(query: str, clarifications: dict[str, str] | None = None) -> dict[str, Any]:
    """
    Transform unstructured user instructions into a canonical, Antigravity-grade specification.
    """
    answers = clarifications or {}
    cred_source = answers.get("credential_source", "Infisical (prod/test)")
    isolation = answers.get("group_isolation", "Isolated Test Groups + Shadow Audit")
    worker = answers.get("worker_target", "Dell Precision Worker (DinD)")

    # Extract target project / subject if detectable
    project_match = re.search(r"([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)", query)
    target_project = project_match.group(1) if project_match else "Target System"

    title = f"Autonomous E2E Verification & Testing: {target_project}"

    spec = {
        "title": title,
        "target_project": target_project,
        "execution_worker": worker,
        "credential_source": cred_source,
        "isolation_mode": isolation,
        "original_prompt": query,
        "objectives": [
            f"Scaffold isolated test environment for {target_project} on {worker}.",
            "Provision dedicated test Telegram entities (test groups, bots, regular user account).",
            "Execute comprehensive feature matrix test suites across all settings, triggers, and filters.",
            "Conduct shadow-observation and comparative analysis with production rules.",
            "Run independent dual-agent reviewer audit (QA Inspector + Code Architect) on receipts and logs.",
            "Teardown test infrastructure and compile verified executive report.",
        ],
        "invariants": [
            "Zero secrets in unencrypted logs or git commits (Infisical single source of truth).",
            "No disruption to live production groups or channels.",
            "Respect Telegram floodwait limits during group and entity creation.",
            "Chunk test matrix into discrete sessions to eliminate turn-limit and context overflow risks.",
        ],
    }

    return spec


def generate_mega_task_dag(spec: dict[str, Any]) -> list[dict[str, Any]]:
    """
    Generate an executable, stateful DAG with independent phases and turn budgets.
    """
    project = spec.get("target_project", "Target")
    worker = spec.get("execution_worker", "build-worker")
    target_node = "build-worker" if "dell" in worker.lower() else "primary-node"

    subtasks = [
        {
            "id": "phase1_infra_provisioning",
            "phase": 1,
            "title": f"Phase 1: Environment & Secrets Setup ({project})",
            "capability": "linux_docker_high_ram",
            "target_node": target_node,
            "depends_on": [],
            "prompt": (
                f"Role: Infra & Ops Specialist (Lucas Vance).\n"
                f"1. Fetch required credentials for {project} from Infisical prod/test.\n"
                f"2. Deploy isolated test container stack via Komodo Core on {target_node}.\n"
                f"3. Verify container health and database connectivity."
            ),
        },
        {
            "id": "phase2_entity_scaffolding",
            "phase": 2,
            "title": "Phase 2: Telegram Testbed & Entity Scaffolding",
            "capability": "cloud_coding",
            "target_node": target_node,
            "depends_on": ["phase1_infra_provisioning"],
            "prompt": (
                "Role: QA Test Automation Engineer.\n"
                "1. Initialize MTProto client using test user account.\n"
                "2. Create dedicated isolated test groups and channels.\n"
                "3. Add test bot with admin rights and test user as member.\n"
                "4. Emit testbed readiness receipt."
            ),
        },
        {
            "id": "phase3_test_matrix_execution",
            "phase": 3,
            "title": "Phase 3: Chunked Feature Matrix Execution",
            "capability": "cloud_coding",
            "target_node": target_node,
            "depends_on": ["phase2_entity_scaffolding"],
            "prompt": (
                "Role: Senior QA Inspector (David Chen).\n"
                "1. Execute moderation tests (ban, kick, mute, warn).\n"
                "2. Test antispam, regex filters, link blocking, and flood gates.\n"
                "3. Test verification/captcha and join requests.\n"
                "4. Record all test assertions in test_receipts.jsonl."
            ),
        },
        {
            "id": "phase4_reviewer_audit",
            "phase": 4,
            "title": "Phase 4: Independent Dual-Agent Reviewer Audit",
            "capability": "cloud_coding",
            "target_node": "primary-node",
            "depends_on": ["phase3_test_matrix_execution"],
            "prompt": (
                "Role: Lead Code Architect & Reviewer (Elena Rostova).\n"
                "1. Audit test receipts and container logs for unhandled exceptions or leaks.\n"
                "2. Compare testbed behavior against production invariants.\n"
                "3. Certify VERIFICATION_PASSED or return remediation items."
            ),
        },
        {
            "id": "phase5_teardown_and_report",
            "phase": 5,
            "title": "Phase 5: Teardown & Telegram Debrief",
            "capability": "cloud_coding",
            "target_node": "primary-node",
            "depends_on": ["phase4_reviewer_audit"],
            "prompt": (
                "Role: Chief of Staff (Hermes).\n"
                "1. Teardown test containers via Komodo.\n"
                "2. Archive test groups safely.\n"
                "3. Deliver executive summary card to Owner via Telegram."
            ),
        },
    ]

    return subtasks
