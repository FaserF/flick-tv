"""Headless Hermes AI Solver Client for Jarvis Fleet.

Dispatches autonomous SWE work via GitHub Actions (`ai-solver.yml`)
for repository Issues/PRs, with `compute_dispatcher` Paseo queue fallback.
"""

from __future__ import annotations

import logging
import os
import re
from pathlib import Path
from typing import Any

import aiohttp

log = logging.getLogger("hub.ai_solver")

GITHUB_API = "https://api.github.com"
OPENHANDS_TIMEOUT = aiohttp.ClientTimeout(total=30, connect=5, sock_read=25)
ISSUE_OR_PR_RE = re.compile(r"#(\d+)\b")


def _get_github_token() -> str:
    candidates = [
        Path(__file__).resolve().parent.parent / "scripts" / "github_app_auth.py",
    ]
    env_script = os.getenv("GITHUB_APP_AUTH_SCRIPT", "").strip()
    if env_script:
        candidates.append(Path(env_script))
    for candidate in candidates:
        if candidate.is_file():
            try:
                import importlib.util

                spec = importlib.util.spec_from_file_location("gh_app_auth", str(candidate))
                if spec and spec.loader:
                    mod = importlib.util.module_from_spec(spec)
                    spec.loader.exec_module(mod)
                    tok = getattr(mod, "get_installation_token", lambda: "")()
                    if tok and str(tok).startswith("ghs_"):
                        return str(tok)
            except Exception as exc:
                log.debug("App auth failed from %s: %s", candidate, exc)
    return os.getenv("GH_TOKEN") or os.getenv("GITHUB_TOKEN") or ""


class AISolverClient:
    """Headless Hermes AI Solver client backed by ephemeral GitHub Actions & Paseo."""

    def __init__(self, base_url: str | None = None) -> None:
        self.base_url = (base_url or GITHUB_API).rstrip("/")
        self._session: aiohttp.ClientSession | None = None

    async def _get_session(self) -> aiohttp.ClientSession:
        if self._session is None or self._session.closed:
            self._session = aiohttp.ClientSession(
                timeout=OPENHANDS_TIMEOUT,
                headers={"Accept": "application/vnd.github+json", "User-Agent": "JarvisAISolver/2.0"},
            )
        return self._session

    async def close(self) -> None:
        if self._session and not self._session.closed:
            await self._session.close()

    def _auth_headers(self) -> dict[str, str]:
        tok = _get_github_token()
        return {"Authorization": f"Bearer {tok}"} if tok else {}

    async def health(self) -> dict[str, Any]:
        """Return headless runner/GitHub readiness without requiring :3001 daemon."""
        has_token = bool(_get_github_token())
        return {
            "status": "ok" if has_token else "degraded",
            "mode": "ephemeral-github-and-paseo",
            "app": "hermes-ai-solver",
            "github_auth": has_token,
        }

    async def search_conversations(
        self, page: int = 1, limit: int = 20, repository: str = "FaserF/smarthome-launcher"
    ) -> list[dict]:
        """Fetch recent `ai-solver.yml` workflow runs as conversation records."""
        headers = self._auth_headers()
        if not headers:
            return []
        session = await self._get_session()
        url = f"{self.base_url}/repos/{repository}/actions/workflows/ai-solver.yml/runs"
        try:
            async with session.get(url, headers=headers, params={"page": page, "per_page": limit}) as resp:
                if resp.status != 200:
                    return []
                data = await resp.json()
                runs = data.get("workflow_runs") or []
                return [
                    {
                        "id": str(r.get("id", "")),
                        "status": str(r.get("conclusion") or r.get("status") or "unknown").upper(),
                        "selected_repository": repository,
                        "selected_branch": r.get("head_branch") or "main",
                        "title": r.get("display_title") or r.get("name") or "Hermes AI Solver",
                        "url": r.get("html_url") or "",
                        "created_at": r.get("created_at") or "",
                    }
                    for r in runs
                ]
        except Exception as exc:
            log.warning("Headless search_conversations failed: %s", exc)
            return []

    async def create_conversation(
        self,
        prompt: str,
        repository: str | None = None,
        branch: str | None = None,
        skills: list[str] | None = None,
        target_number: int | None = None,
    ) -> dict[str, Any]:
        """Dispatch an autonomous SWE task to GitHub `openhands-resolver.yml` or Paseo."""
        _ = skills
        repo = repository or ""
        num = target_number
        if num is None:
            m = ISSUE_OR_PR_RE.search(prompt)
            num = int(m.group(1)) if m else None

        headers = self._auth_headers()
        if repo and num and headers:
            session = await self._get_session()
            payload = {"ref": branch or "main", "inputs": {"target_number": str(num)}}
            for wf_file in ("ai-solver.yml", "openhands-resolver.yml"):
                url = f"{self.base_url}/repos/{repo}/actions/workflows/{wf_file}/dispatches"
                try:
                    async with session.post(url, headers=headers, json=payload) as resp:
                        if resp.status in (200, 201, 204):
                            return {
                                "app_conversation_id": f"gha-{repo.replace('/', '-')}-{num}",
                                "status": "DISPATCHED",
                                "mode": "github-actions",
                                "selected_repository": repo,
                                "selected_branch": branch or "main",
                                "target_number": num,
                            }
                        if resp.status != 404:
                            err_text = (await resp.text())[:300]
                            log.warning(
                                "Workflow dispatch %s (%s) returned %s: %s", repo, wf_file, resp.status, err_text
                            )
                            break
                except Exception as exc:
                    log.warning("Workflow dispatch exception for %s (%s): %s", repo, wf_file, exc)
                    break

        # Fallback to Paseo compute_dispatcher queue
        try:
            import sys

            scripts_dir = str(Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts")
            if scripts_dir not in sys.path:
                sys.path.insert(0, scripts_dir)
            import compute_dispatcher

            task = compute_dispatcher.enqueue_task(
                title=f"AI Solver Task: {repo or 'general'}",
                prompt=prompt,
                priority="high",
                task_type="code",
                repo=repo or None,
            )
            return {
                "app_conversation_id": str(task.get("id") or "paseo-queued"),
                "status": "QUEUED_PASEO",
                "mode": "paseo-compute-dispatcher",
                "selected_repository": repo,
                "selected_branch": branch or "main",
            }
        except Exception as exc:
            log.error("Headless OpenHands fallback failed: %s", exc)
            return {"error": 500, "message": str(exc)}

    async def get_conversation(self, conversation_id: str, repository: str = "FaserF/smarthome-launcher") -> dict[str, Any]:
        """Fetch status for a GitHub Actions workflow run ID."""
        headers = self._auth_headers()
        if not headers or not str(conversation_id).isdigit():
            return {"id": conversation_id, "status": "QUEUED"}
        session = await self._get_session()
        try:
            url = f"{self.base_url}/repos/{repository}/actions/runs/{conversation_id}"
            async with session.get(url, headers=headers) as resp:
                if resp.status == 200:
                    r = await resp.json()
                    return {
                        "id": str(r.get("id", conversation_id)),
                        "status": str(r.get("conclusion") or r.get("status") or "UNKNOWN").upper(),
                        "url": r.get("html_url") or "",
                    }
        except Exception as exc:
            log.warning("Failed to fetch run %s: %s", conversation_id, exc)
        return {"error": "not_found"}

    async def get_diff(self, conversation_id: str) -> dict[str, Any]:
        """Deprecated daemon endpoint kept for backward compatibility."""
        return {"conversation_id": conversation_id, "diff": "", "mode": "headless"}


ai_solver = AISolverClient()
OpenHandsClient = AISolverClient
openhands = ai_solver
