"""HMAS System Factory and Bootstrap Initializer."""

from __future__ import annotations

import logging

from .agents.department_heads import DepartmentHeadAgent
from .agents.hermes import HermesCEO
from .agents.workers import WorkerAgent
from .governance.watchdog import watchdog
from .heartbeat.loop import CompanyHeartbeatLoop

log = logging.getLogger("hmas.bootstrap")


def create_hmas_enterprise() -> tuple[HermesCEO, CompanyHeartbeatLoop]:
    """Factory creating the complete 6-tier multi-agent enterprise."""
    # Ensure Watchdog is armed
    watchdog.setup()

    # 1. Tier 4: Operational Coworkers (Full 10-Specialist Fleet)
    worker_infra = WorkerAgent(
        agent_id="infra-ops",
        name="Lucas Vance // Infrastructure Operations Coworker",
        domain_tag="komodo,shielddns,cloudflare,docker,server",
    )
    worker_janitor = WorkerAgent(
        agent_id="janitor-sre",
        name="Felix SRE // Self-Healing & Stack Evolution Coworker",
        domain_tag="jarvis,mcphub,komodo,heal,memory,sre",
    )
    worker_watchdog = WorkerAgent(
        agent_id="watchdog-auditor",
        name="Lucas Richter // Watchdog Governance & Budget Auditor",
        domain_tag="omniroute,governance,budget,audit,security",
    )
    worker_devices = WorkerAgent(
        agent_id="devices-worker",
        name="Viktor Steele // Devices & Periphery Coworker",
        domain_tag="gaming-pc,android-adb,mobile-link,windows,phone",
    )
    worker_code = WorkerAgent(
        agent_id="code-architect",
        name="Elena Rostova // Code Architecture Coworker",
        domain_tag="google-jules,compute-workers,github,code,repo,test",
    )
    worker_qa = WorkerAgent(
        agent_id="qa-inspector",
        name="David Chen // QA & Browser Inspection Coworker",
        domain_tag="playwright,browser,visual,ui-test,e2e",
    )
    worker_vector = WorkerAgent(
        agent_id="vector-architect",
        name="Kira Vance // Vector Memory & RAG Knowledge Architect",
        domain_tag="pgvector,rag,embeddings,knowledge,memory",
    )
    worker_smarthome = WorkerAgent(
        agent_id="smarthome-media",
        name="Marcus Thorne // SmartHome, Commute & Media Coworker",
        domain_tag="home-assistant,media-arr,jellyfin,automation,commute,dwd",
    )
    worker_comms = WorkerAgent(
        agent_id="comms-office",
        name="Sarah Jenkins // Executive Comms, Mail & Calendar Coworker",
        domain_tag="m365,google,paperless,mail,calendar,teams",
    )
    worker_finance = WorkerAgent(
        agent_id="finance-legal",
        name="Alexander Wolf // Finance, Passive Income & Trading Coworker",
        domain_tag="traderepublic,trading212,alpaca,finance,shorts,passive-income",
    )

    # 2. Tier 3: Department Heads
    dept_infra = DepartmentHeadAgent(
        agent_id="dept_infra_secops",
        name="Infrastructure & SecOps Head",
        domain="Infrastructure & SecOps",
        workers=[worker_infra, worker_janitor, worker_watchdog, worker_devices],
    )
    dept_software = DepartmentHeadAgent(
        agent_id="dept_software_eng",
        name="Software Engineering Head",
        domain="Software Engineering",
        workers=[worker_code, worker_qa, worker_vector],
    )
    dept_personal = DepartmentHeadAgent(
        agent_id="dept_personal_ops",
        name="Personal, Finance & Smart Life Operations Head",
        domain="Personal Assistant, Finance & Smart Home",
        workers=[worker_smarthome, worker_comms, worker_finance],
    )

    # 3. Tier 2: Hermes CEO
    ceo = HermesCEO(department_heads=[dept_infra, dept_software, dept_personal])

    # 4. Autonomous Heartbeat Loop
    heartbeat_loop = CompanyHeartbeatLoop(ceo=ceo)

    log.info("HMAS Enterprise initialized with CEO, 3 Departments, 10 Specialized Coworkers, and Watchdog Governance.")
    return ceo, heartbeat_loop
