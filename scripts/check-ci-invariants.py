#!/usr/bin/env python3
"""Cross-surface CI invariant gate for FaserF/smarthome-launcher.

Checks:
1. FILE_LINE_LIMIT: First-party source/config/doc files stay <= 500 lines.
2. GRADLE_CI_TEST_PARITY: Every module in settings.gradle.kts (except isolated :app-desktop)
   has a matching unit test task in .github/workflows/build.yml.
3. GATEWAY_PREFIX_PARITY: Every /api/v1/<seg> and /api/ws/<seg> prefix in server/media_hub/
   is routed in server/gateway.py MEDIA_HUB_PREFIXES.
4. WEB_API_AUTH_PARITY: web/src/**/*.{ts,tsx} does not call raw fetch("/api/...") bypassing apiFetch.
5. WORKFLOW_HYGIENE: External GitHub Actions use 40-hex commit SHAs and normal jobs set timeout-minutes.
"""

from __future__ import annotations

import pathlib
import re
import sys
import tempfile

MAX_LINES = 500
LINE_LIMIT_SUFFIXES = {
    ".kt",
    ".kts",
    ".java",
    ".py",
    ".ts",
    ".tsx",
    ".js",
    ".mjs",
    ".rs",
    ".css",
    ".xml",
    ".yml",
    ".yaml",
    ".md",
    ".sh",
    ".ps1",
    ".json",
}
SKIP_DIRS = {
    ".git",
    ".gradle",
    ".faserf-swarm",
    "build",
    "dist",
    "out-apks",
    "node_modules",
    "target",
    ".venv",
    "venv",
    "coverage",
    "third_party",
    "licenses",
}

INCLUDE_BLOCK_RE = re.compile(r"\binclude\s*\(([\s\S]*?)\)")
MODULE_NAME_RE = re.compile(r'":([a-zA-Z0-9_:-]+)"')
ROUTER_PREFIX_RE = re.compile(r"""APIRouter\([^)]*prefix\s*=\s*["'](/api/(?:v1|ws)/[^"']+)["']""")
ROUTE_DECORATOR_RE = re.compile(
    r"""@\w+\.(?:get|post|put|patch|delete|websocket|api_route)\(\s*["'](/api/(?:v1|ws)/[^"']+)["']"""
)
MEDIA_PREFIXES_RE = re.compile(r"MEDIA_HUB_PREFIXES\s*:[^=]*=\s*\(([\s\S]*?)\)")
RAW_FETCH_API_RE = re.compile(r"""(?<![\w.])fetch\s*\(\s*["'`]\.?/api/""")
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")
SHA_PIN_RE = re.compile(r"@[0-9a-f]{40}$")
REUSABLE_TEMPLATE_RE = re.compile(r"^FaserF/repo-template/\.github/workflows/reusable-[\w.-]+\.yml@v\d+$")
EXEMPT_GATEWAY_PATHS = frozenset({"/api/v1/media-group-sessions"})


def _iter_first_party_files(root: pathlib.Path) -> list[pathlib.Path]:
    files: list[pathlib.Path] = []
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        if any(part in SKIP_DIRS for part in path.relative_to(root).parts):
            continue
        if path.suffix.lower() not in LINE_LIMIT_SUFFIXES:
            continue
        if path.name.endswith(".min.js") or path.name.endswith(".min.css"):
            continue
        files.append(path)
    return files


def _load_line_limit_excludes(root: pathlib.Path) -> set[str]:
    excludes = {"package-lock.json", "plugins/repository.json"}
    cfg = root / ".github" / "repo-config.yml"
    if cfg.is_file():
        for line in cfg.read_text(encoding="utf-8", errors="replace").splitlines():
            stripped = line.strip()
            if stripped.startswith("- path:"):
                excludes.add(stripped.split(":", 1)[1].strip().strip("\"'"))
    return excludes


def check_file_line_limits(root: pathlib.Path) -> list[str]:
    errors: list[str] = []
    excludes = _load_line_limit_excludes(root)
    for path in _iter_first_party_files(root):
        rel_str = path.relative_to(root).as_posix()
        if rel_str in excludes or path.name in excludes:
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        count = text.count("\n") + (1 if text and not text.endswith("\n") else 0)
        if count > MAX_LINES:
            errors.append(f"{rel_str}:{count}: [FILE_LINE_LIMIT] {count} lines exceeds limit ({MAX_LINES})")
    return errors


def check_gradle_ci_test_parity(root: pathlib.Path) -> list[str]:
    settings = root / "settings.gradle.kts"
    build_yml = root / ".github" / "workflows" / "build.yml"
    if not settings.is_file() or not build_yml.is_file():
        return []
    settings_text = settings.read_text(encoding="utf-8")
    build_text = build_yml.read_text(encoding="utf-8")
    uses_dynamic_filter = bool(
        re.search(r"reusable-change-filter\.yml@v\d+", build_text)
        and re.search(r"gradle_test_tasks", build_text)
    )
    if uses_dynamic_filter:
        return []
    modules: list[str] = []
    for block in INCLUDE_BLOCK_RE.finditer(settings_text):
        for m in MODULE_NAME_RE.finditer(block.group(1)):
            mod = m.group(1)
            if mod != "app-desktop":
                modules.append(mod)
    errors: list[str] = []
    for mod in modules:
        if mod == "app":
            if not re.search(r"\btestStandardDebugUnitTest\b", build_text):
                errors.append(
                    ".github/workflows/build.yml:1: [GRADLE_CI_TEST_PARITY] Missing root unit test task for ':app'"
                )
            continue
        if not re.search(rf":{re.escape(mod)}:test\w*", build_text):
            errors.append(
                f".github/workflows/build.yml:1: [GRADLE_CI_TEST_PARITY] Missing CI unit test task for ':{mod}'"
            )
    return errors


def _extract_gateway_prefixes(gateway_text: str) -> list[str]:
    m = MEDIA_PREFIXES_RE.search(gateway_text)
    if not m:
        return []
    return re.findall(r'"(/[^"]+)"', m.group(1))


def _prefix_covered(route: str, prefixes: list[str]) -> bool:
    clean = route.split("{", 1)[0]
    if clean.rstrip("/") in EXEMPT_GATEWAY_PATHS:
        return True
    for pref in prefixes:
        base = pref.rstrip("/")
        if clean == base or clean.startswith((pref, base + "/")):
            return True
    return False


def check_gateway_prefix_parity(root: pathlib.Path) -> list[str]:
    gateway = root / "server" / "gateway.py"
    media_hub = root / "server" / "media_hub"
    if not gateway.is_file() or not media_hub.is_dir():
        return []
    prefixes = _extract_gateway_prefixes(gateway.read_text(encoding="utf-8"))
    if not prefixes:
        return ["server/gateway.py:1: [GATEWAY_PREFIX_PARITY] Could not parse MEDIA_HUB_PREFIXES"]
    errors: list[str] = []
    seen: set[str] = set()
    for py_file in sorted(media_hub.rglob("*.py")):
        if "tests" in py_file.parts:
            continue
        text = py_file.read_text(encoding="utf-8", errors="replace")
        for regex in (ROUTER_PREFIX_RE, ROUTE_DECORATOR_RE):
            for match in regex.finditer(text):
                raw_path = match.group(1)
                static_part = raw_path.split("{", 1)[0].rstrip("/")
                parts = [p for p in static_part.split("/") if p]
                if len(parts) < 3:
                    continue
                seg_path = "/" + "/".join(parts)
                if seg_path in seen:
                    continue
                seen.add(seg_path)
                if not _prefix_covered(seg_path, prefixes):
                    rel = py_file.relative_to(root)
                    ln = text.count("\n", 0, match.start()) + 1
                    errors.append(
                        f"{rel}:{ln}: [GATEWAY_PREFIX_PARITY] Route '{seg_path}' not covered by server/gateway.py MEDIA_HUB_PREFIXES"
                    )
    return errors


def check_web_api_auth_parity(root: pathlib.Path) -> list[str]:
    web_src = root / "web" / "src"
    if not web_src.is_dir():
        return []
    errors: list[str] = []
    for path in sorted(web_src.rglob("*")):
        if not path.is_file() or path.suffix not in {".ts", ".tsx"}:
            continue
        rel = path.relative_to(root)
        if rel.as_posix() == "web/src/lib/api.ts" or "__tests__" in rel.parts or ".test." in path.name:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for match in RAW_FETCH_API_RE.finditer(text):
            ln = text.count("\n", 0, match.start()) + 1
            errors.append(
                f"{rel}:{ln}: [WEB_API_AUTH_PARITY] Raw fetch('/api/...') bypasses apiFetch/X-Telegram-Init-Data"
            )
    return errors


def check_workflow_hygiene(root: pathlib.Path) -> list[str]:
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    errors: list[str] = []
    for wf in sorted(wf_dir.glob("*.yml")):
        rel = wf.relative_to(root)
        lines = wf.read_text(encoding="utf-8").splitlines()
        in_jobs = False
        cur_job: str | None = None
        cur_job_line = 0
        job_lines: list[str] = []

        def _flush_job(file_rel: pathlib.Path, name: str | None, start_ln: int, body: list[str]) -> None:
            if not name:
                return
            joined = "\n".join(body)
            is_runs_on = bool(re.search(r"^\s{4}runs-on:", joined, re.MULTILINE))
            has_timeout = bool(re.search(r"^\s{4}timeout-minutes:\s*\d+", joined, re.MULTILINE))
            if is_runs_on and not has_timeout:
                errors.append(f"{file_rel}:{start_ln}: [WORKFLOW_HYGIENE] Job '{name}' missing finite timeout-minutes")

        for idx, line in enumerate(lines, start=1):
            stripped = line.strip()
            if stripped and not stripped.startswith("#"):
                um = USES_RE.match(line)
                if um:
                    ref = um.group(1)
                    if not ref.startswith("./") and not REUSABLE_TEMPLATE_RE.match(ref) and not SHA_PIN_RE.search(ref):
                        errors.append(f"{rel}:{idx}: [WORKFLOW_HYGIENE] Unpinned action '{ref}' (use 40-hex SHA)")
            if re.match(r"^jobs:\s*$", line):
                in_jobs = True
                continue
            if in_jobs and re.match(r"^[a-zA-Z]", line):
                _flush_job(rel, cur_job, cur_job_line, job_lines)
                cur_job = None
                job_lines = []
                in_jobs = False
                continue
            if in_jobs:
                jm = re.match(r"^  ([a-zA-Z0-9_-]+):\s*$", line)
                if jm:
                    _flush_job(rel, cur_job, cur_job_line, job_lines)
                    cur_job = jm.group(1)
                    cur_job_line = idx
                    job_lines = []
                elif cur_job is not None:
                    job_lines.append(line)
        _flush_job(rel, cur_job, cur_job_line, job_lines)
    return errors


def check_module_test_files(root: pathlib.Path) -> list[str]:
    """Ensure every :core:* and :feature:* module has at least one test file."""
    errors: list[str] = []
    for group in ("core", "feature"):
        base = root / group
        if not base.is_dir():
            continue
        for mod_dir in sorted(p for p in base.iterdir() if p.is_dir() and (p / "build.gradle.kts").is_file()):
            test_dir = mod_dir / "src" / "test"
            tests = [p for p in test_dir.rglob("*") if p.is_file() and p.suffix in {".kt", ".java"}] if test_dir.is_dir() else []
            if not tests:
                errors.append(
                    f"{group}/{mod_dir.name}:1: [MODULE_TEST_PRESENCE] Module has zero unit tests under src/test/"
                )
    return errors


def check_release_and_alignment_gates(root: pathlib.Path) -> list[str]:
    """Ensure 16 KB alignment runs in build.yml, release.yml forbids soft-skip, and no unpinned main fetches."""
    errors: list[str] = []
    wf_dir = root / ".github" / "workflows"
    build_yml = wf_dir / "build.yml"
    if build_yml.is_file() and "check-16kb-alignment.py" not in build_yml.read_text(encoding="utf-8"):
        errors.append(".github/workflows/build.yml:1: [ALIGN_16KB_GATE] Missing scripts/check-16kb-alignment.py call")
    release_yml = wf_dir / "release.yml"
    if release_yml.is_file() and "continue_on_unavailable: true" in release_yml.read_text(encoding="utf-8"):
        errors.append(".github/workflows/release.yml:1: [RELEASE_STRICT_GATE] release.yml must not set continue_on_unavailable: true")
    if wf_dir.is_dir():
        for wf in sorted(wf_dir.glob("*.yml")):
            for ln, line in enumerate(wf.read_text(encoding="utf-8").splitlines(), start=1):
                if "FaserF/repo-template/main/" in line:
                    errors.append(f".github/workflows/{wf.name}:{ln}: [PINNED_TEMPLATE_REF] Unpinned FaserF/repo-template/main/ fetch (use v11)")
    return errors


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        # 1. Line limit
        big = tmp / "big.py"
        big.write_text("x = 1\n" * 501, encoding="utf-8")
        assert any("FILE_LINE_LIMIT" in e for e in check_file_line_limits(tmp))
        big.unlink()

        # 2. Gradle parity
        (tmp / "settings.gradle.kts").write_text('include(\n    ":app",\n    ":core:demo",\n    ":app-desktop",\n)\n', encoding="utf-8")
        wf_dir = tmp / ".github" / "workflows"
        wf_dir.mkdir(parents=True)
        (wf_dir / "build.yml").write_text("jobs:\n  t:\n    runs-on: ubuntu-latest\n    timeout-minutes: 10\n    steps:\n      - run: ./gradlew testStandardDebugUnitTest\n", encoding="utf-8")
        assert any(":core:demo" in e for e in check_gradle_ci_test_parity(tmp))

        # 3. Gateway parity
        (tmp / "server" / "media_hub").mkdir(parents=True)
        (tmp / "server" / "gateway.py").write_text('MEDIA_HUB_PREFIXES: tuple[str, ...] = (\n    "/api/v1/ok/",\n)\n', encoding="utf-8")
        (tmp / "server" / "media_hub" / "r.py").write_text('@router.get("/api/v1/missing/items")\ndef x(): pass\n@router.get("/api/v1/ok/items")\ndef y(): pass\n', encoding="utf-8")
        gw_errs = check_gateway_prefix_parity(tmp)
        assert len(gw_errs) == 1 and "/api/v1/missing" in gw_errs[0], gw_errs

        # 4. Web auth parity
        (tmp / "web" / "src").mkdir(parents=True)
        (tmp / "web" / "src" / "bad.ts").write_text('fetch("/api/v1/demo")\n', encoding="utf-8")
        assert any("WEB_API_AUTH_PARITY" in e for e in check_web_api_auth_parity(tmp))

        # 5. Workflow hygiene
        (wf_dir / "bad.yml").write_text(
            "jobs:\n  b:\n    runs-on: ubuntu-latest\n    steps:\n      - uses: actions/checkout@v7\n",
            encoding="utf-8",
        )
        wf_errs = check_workflow_hygiene(tmp)
        assert any("Unpinned action" in e for e in wf_errs) and any("timeout-minutes" in e for e in wf_errs), wf_errs
    print("check-ci-invariants.py self-test OK")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()
    root = pathlib.Path(argv[0]) if argv else pathlib.Path(__file__).resolve().parent.parent
    errors = [
        *check_file_line_limits(root),
        *check_gradle_ci_test_parity(root),
        *check_module_test_files(root),
        *check_release_and_alignment_gates(root),
        *check_gateway_prefix_parity(root),
        *check_web_api_auth_parity(root),
        *check_workflow_hygiene(root),
    ]
    if errors:
        for err in errors:
            print(err, file=sys.stderr)
        print(f"check-ci-invariants.py: FAILED ({len(errors)} issue(s))", file=sys.stderr)
        return 1
    print("check-ci-invariants.py: OK (line limits, Gradle parity, gateway parity, web auth, workflow hygiene)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
