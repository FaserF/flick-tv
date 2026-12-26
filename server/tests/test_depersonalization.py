# SPDX-License-Identifier: GPL-3.0-only
"""Static regression guard ensuring server/ default code paths contain no personal leaks."""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
SERVER_DIR = ROOT / "server"

# Split/assemble sensitive tokens so this test file itself stays clean in static scans.
FORBIDDEN_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("personal_telegram_id", re.compile(r"64965" + r"7901")),
    (
        "hometowns",
        re.compile(
            r"\b(" + "|".join(("zorn" + "eding", "ebers" + "berg", "starn" + "berg", "otto" + "brunn")) + r")\b",
            re.IGNORECASE,
        ),
    ),
    (
        "hardware_ids",
        re.compile(
            "|".join(
                (
                    "shellypro3em_" + "007007427c18",
                    "yeelink_bslamp2_" + "22e2",
                    "careli_maf05a_" + "d482",
                    "chunmi_eh1_" + "f9ef",
                    "fabian_" + "pc_strom",
                    "kohle" + "anzunder",
                    "ines_" + "alles",
                    "find_fabian_" + "s_",
                    "custom-fabian-" + "ai",
                )
            ),
            re.IGNORECASE,
        ),
    ),
    (
        "personal_paths_and_projects",
        re.compile(
            "|".join(
                (
                    r"/opt/docker/stacks/" + "jarvis",
                    r"/opt/docker/stacks/" + "spotube",
                    "Jarvis-" + "Fleet",
                )
            ),
            re.IGNORECASE,
        ),
    ),
    (
        "personal_names_and_terms",
        re.compile(r"\b(" + "|".join(("fab" + "ian", "shi" + "sha", "ing " + "mentor")) + r")\b", re.IGNORECASE),
    ),
)


def test_server_default_code_has_zero_personal_leaks() -> None:
    hits: list[str] = []
    tests_dir = SERVER_DIR / "tests"
    for fp in sorted(SERVER_DIR.rglob("*.py")):
        if tests_dir in fp.parents or fp == tests_dir:
            continue
        text = fp.read_text(encoding="utf-8", errors="ignore")
        for label, pat in FORBIDDEN_PATTERNS:
            for m in pat.finditer(text):
                line_no = text.count("\n", 0, m.start()) + 1
                hits.append(f"{fp.relative_to(ROOT)}:{line_no} [{label}] -> {m.group(0)!r}")
    assert hits == [], "Personal leaks detected in server/:\n" + "\n".join(hits)
