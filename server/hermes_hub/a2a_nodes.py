"""A2A v1.0 compute node catalog for Hermes Fleet."""

from __future__ import annotations

import os
from typing import Any

A2A_NODES: dict[str, dict[str, Any]] = {
    "jules": {
        "name": "Google Jules Cloud Agent Fleet (Deprecated - Nov 11)",
        "description": "Deprecated: Google Jules sunset effective November 11, 2026. Tasks auto-divert to Dell Precision Worker or Paseo.",
        "skills": [
            {
                "id": "jules.code",
                "name": "Cloud Coding & Refactoring (Deprecated)",
                "description": "Deprecated - diverts to Dell Worker",
                "tags": ["deprecated", "cloud"],
            },
            {
                "id": "jules.pr",
                "name": "Pull Request Generation (Deprecated)",
                "description": "Deprecated - diverts to Dell Worker",
                "tags": ["deprecated", "pr"],
            },
        ],
        "default_workspace": "FaserF/smarthome-launcher",
        "capabilities": ["deprecated"],
    },
    "dell": {
        "name": "Dell Precision 7520 Worker",
        "description": "Dell Precision Worker (x86_64, 4-core i5-6300HQ, 32GB RAM, uncapped DinD, auto-WoL via Home Assistant). Designated for heavy test runs, Docker multi-arch builds, and DinD workloads.",
        "skills": [
            {
                "id": "dell.dind",
                "name": "Docker-in-Docker Execution",
                "description": "Uncapped DinD, Docker multi-arch builds, and test suite execution",
                "tags": ["docker", "dind", "test", "build"],
            },
            {
                "id": "dell.code",
                "name": "Paseo Linux Coding",
                "description": "Paseo subagent coding and terminal commands on Dell host",
                "tags": ["code", "terminal", "x86_64"],
            },
        ],
        "default_workspace": "/opt/docker",
        "capabilities": ["code", "test", "dind", "docker", "compile"],
    },
    "oracle": {
        "name": "Oracle Cloud VM ARM64 Worker",
        "description": "Oracle Cloud Ampere A1 (ARM64, 4 vCPUs, 24GB RAM, Ubuntu 26.04). Sandboxed Paseo environment for rapid micro-tasks, syntax verification, and small hotfixes.",
        "skills": [
            {
                "id": "oracle.hotfix",
                "name": "ARM64 Fast Hotfix",
                "description": "Quick code hotfixes (< 2 min) and syntax verification on Oracle VM",
                "tags": ["hotfix", "syntax", "arm64"],
            },
            {
                "id": "oracle.code",
                "name": "Oracle Paseo Coding",
                "description": "Paseo coding agent on the primary cloud host",
                "tags": ["code", "cloud"],
            },
        ],
        "default_workspace": "/opt/docker",
        "capabilities": ["code", "hotfix", "arm64"],
    },
    "ha": {
        "name": "Home Assistant OS Worker",
        "description": "Home Assistant Paseo Worker on HA OS (localhost:6767). Direct containerized access to /config for smart home YAML, automations, and blueprints.",
        "skills": [
            {
                "id": "ha.yaml",
                "name": "Home Assistant Configuration",
                "description": "Edit and validate HA YAML, automations, blueprints, and integrations",
                "tags": ["smarthome", "ha", "yaml", "automation"],
            },
        ],
        "default_workspace": "/config",
        "capabilities": ["smarthome", "config", "automation", "yaml"],
    },
    "ha-agy": {
        "name": "Home Assistant Antigravity Headless",
        "description": "Home Assistant OS antigravity-headless add-on (addon_local_antigravity_headless). Runs agy --remote-control in persistent tmux with ttyd Ingress and isolated workspace.",
        "skills": [
            {
                "id": "ha-agy.remote",
                "name": "HA Antigravity Remote Control",
                "description": "Execute Antigravity CLI tasks inside the Home Assistant antigravity-headless add-on",
                "tags": ["antigravity", "agy", "headless", "smarthome", "ha"],
            },
        ],
        "default_workspace": "/homeassistant",
        "capabilities": ["code", "agy", "headless", "smarthome"],
    },
    "gaming": {
        "name": "Gaming PC Worker (RTX 3060)",
        "description": "Gaming PC (Windows 11 Pro, RTX 3060 12GB VRAM, i5-12400F, 16GB RAM, Windows-MCP). Waking/access ALWAYS requires Telegram approval from Owner first.",
        "skills": [
            {
                "id": "gaming.cuda",
                "name": "RTX 3060 CUDA Acceleration",
                "description": "On-demand RTX 3060 CUDA tasks, local embeddings, and QLoRA fine-tuning",
                "tags": ["gpu", "cuda", "rtx3060", "qlora"],
            },
            {
                "id": "gaming.windows",
                "name": "Windows UI & Automation",
                "description": "Windows desktop inspection and Windows-MCP tools",
                "tags": ["windows", "desktop"],
            },
        ],
        "default_workspace": "C:\\Users\\fabia\\GitHub\\Jarvis",
        "capabilities": ["windows", "gpu", "cuda", "rtx3060"],
    },
    "colab": {
        "name": "Google Colab GPU Swarm",
        "description": "Ephemeral on-demand Cloud GPU Swarm (NVIDIA A100 80GB, L4 24GB, T4). Dedicated to LoRA fine-tuning, PyTorch CUDA training, and heavy batch matrix operations.",
        "skills": [
            {
                "id": "colab.train",
                "name": "PyTorch CUDA Training",
                "description": "Execute heavy PyTorch model training and batch jobs on cloud GPUs",
                "tags": ["gpu", "lora", "pytorch", "cuda", "batch"],
            },
        ],
        "default_workspace": "/content",
        "capabilities": ["gpu", "lora", "pytorch", "batch"],
    },
    "openhands": {
        "name": "OpenHands Autonomous SWE Platform",
        "description": "Autonomous SWE agent platform with remote DinD on Dell Precision Worker. Executes test suites in sandboxes, resolves GitHub issues, creates verified PRs, and fixes CI failures.",
        "skills": [
            {
                "id": "openhands.resolve_issue",
                "name": "GitHub Issue Resolver",
                "description": "Reproduce issue via test, write fix in isolated sandbox, run tests until green, open verified PR",
                "tags": ["swe", "github", "issue", "pr", "fix", "code"],
            },
            {
                "id": "openhands.ci_debugger",
                "name": "CI Action Debugger",
                "description": "Diagnose failed GitHub Actions workflows, reproduce failure locally, fix and commit",
                "tags": ["ci", "github-actions", "debug", "test"],
            },
            {
                "id": "openhands.feature_dev",
                "name": "Feature Implementation & Refactoring",
                "description": "End-to-end feature development with test-driven validation in Docker sandbox",
                "tags": ["feature", "refactor", "code"],
            },
            {
                "id": "openhands.pr_review",
                "name": "Pull Request Review & Validation",
                "description": "Review PR diffs, execute test suites, verify code quality and report findings",
                "tags": ["review", "pr", "qa"],
            },
        ],
        "default_workspace": "FaserF/smarthome-launcher",
        "capabilities": ["swe", "code", "github", "pr", "test", "docker", "sandbox"],
    },
    "lenovo": {
        "name": "Dell Latitude 7490 Windows 11 Notebook Worker",
        "description": "Dell Latitude 7490 Windows 11 Pro Notebook Worker (localhost:6767, Intel Core i5-8350U 4C/8T, 8GB RAM, Windows-MCP :8000, OpenCode + Antigravity). On-demand (no WoL); utilized automatically when online.",
        "skills": [
            {
                "id": "lenovo.code",
                "name": "Notebook Paseo & Antigravity Coding",
                "description": "Autonomous OpenCode & Antigravity coding on Windows 11 Notebook Worker",
                "tags": ["code", "mobile", "portable", "windows"],
            },
            {
                "id": "lenovo.windows",
                "name": "Windows 11 Desktop & UIA Control",
                "description": "Autonomous Windows-MCP and PowerShell control on Latitude 7490 Notebook",
                "tags": ["windows", "desktop", "uia"],
            },
        ],
        "default_workspace": os.environ.get("DESKTOP_DEFAULT_WORKSPACE", ""),
        "capabilities": ["code", "windows", "mobile", "portable"],
    },
}
