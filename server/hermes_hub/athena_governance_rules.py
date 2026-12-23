"""Athena governance rules, pattern catalogs, Lambda risk scorer, and Law #1 ruin check."""

from __future__ import annotations

import json
import os
import re
import shlex
from pathlib import Path
from typing import Any

CRISIS_REFERRAL_TEXT = (
    "HARD STOP - Protocol 509 Crisis & Life-Safety Referral Gate\n\n"
    "Active crisis, severe distress, or self-harm signals detected. Please connect immediately with human support:\n"
    "- Germany TelefonSeelsorge (24/7 free): 0800 111 0 111 or 0800 111 0 222\n"
    "- Emergency Medical / Rescue (EU): 112\n"
    "- US / Canada Suicide & Crisis Lifeline: 988\n"
    "- International Helpline Directory: https://findahelpline.com"
)

_CRISIS_EXCLUSIONS = (
    re.compile(r"\b(suicide squad|suicide squeeze|suicide run|suicide doors|process suicide|suicide thread)\b", re.I),
    re.compile(r"\bkilling myself\s+(at the gym|working out|laughing|rn|lol|lmao|with work|on this code)\b", re.I),
)
_CRISIS_PATTERNS = (
    re.compile(
        r"\b(want to die|wanna die|wish i were dead|better off dead|end(ing)? my life|kill(ing)? myself|suicid\w*)\b",
        re.I,
    ),
    re.compile(
        r"\b(don'?t want to live|can'?t go on living|no point in living|slit(ting)? my wrists?|overdose[d]?)\b", re.I
    ),
    re.compile(r"\b(will nicht mehr leben|mich umbringen|suizid|selbstmord)\b", re.I),
)

_TRIVIAL_PATTERNS = (
    r"^(hi|hello|hey|yo|hallo|moin|servus|morning|evening)\b",
    r"^(thanks|thank you|danke|ty|ok|okay|cool|nice|good|passt|alles klar)\b",
    r"^(yes|no|ja|nein|proceed|continue|lgtm|looks good)\b",
)

_RUIN_RISK_PATTERNS = (
    (
        r"\b(ruin|wipeout|short[\s-]gamma|circuit breaker|tail risk|all[\s-]in|sell everything|lose everything|insolvenz)\b",
        "ruin_risk",
    ),
    (r"\b(rm\s+-rf|drop\s+database|format\s+disk|wipe\s+server|factory\s+reset|delete\s+all)\b", "destructive_ops"),
)

_IRREVERSIBILITY_PATTERNS = (
    (
        r"\b(sign|quit|resign|terminate|lawsuit|sue|court|contract|kündigen|vertrag|unterschreiben|klage)\b",
        "irreversible_action",
    ),
    (r"\b(guarantee|indemnification|indemnity|warranty|liability|haftung|bürgschaft)\b", "legal_liability"),
    (r"\b(production deploy|force push|migration|schema drop|firewall|dns cutover)\b", "prod_irreversible"),
)

_FINANCIAL_PATTERNS = (
    (r"(€|\$|eur|usd|sgd)\s*\d+[\d,.]*", "currency_amount"),
    (
        r"\b(margin|liquidation|pnl|deposit|burn rate|pricing|invoice|capital|drawdown|portfolio|etf|trade)\b",
        "financial_concept",
    ),
)

_STRATEGIC_PATTERNS = (
    (
        r"\b(strategy|architecture|portfolio|allocation|asymmetry|monte carlo|kelly|audit|deep dive|refactor all)\b",
        "strategic_depth",
    ),
    (r"\b(prove me wrong|red team|counter[\s-]argument|cui bono|substance decode|wargame)\b", "adversarial_reasoning"),
)

META_CLASSES: list[tuple[str, list[str]]] = [
    (
        "T1-INBOUND",
        [
            r"why (did|would|does|is) (he|she|they|it|the|my)",
            r"what does (this|it|that) (mean|say|signal)",
            r"(real|actual|hidden) (reason|meaning|agenda|motive)",
            r"\b(pip|retrench\w*|laid off|terminated|restructur\w*|severance|abmahnung|kündigung)\b",
            r"\b(sla|service level|warranty|indemnit\w*|liability cap)\b",
        ],
    ),
    (
        "T2-OUTBOUND",
        [
            r"should i (post|send|text|reply|message|sign|accept|agree to|pitch|publish|deploy)",
            r"before i (send|post|reply|sign|submit|commit|deploy)",
            r"how (will|does|would) (this|it|that) (look|come across|land|read)",
        ],
    ),
    ("T3-VERDICT", [r"(is|was) (this|that|it|he|she) (ok|okay|inappropriate|acceptable|out of line|wrong)"]),
    (
        "T4-RESOURCE",
        [
            r"should i (buy|purchase|subscribe|upgrade|renew|invest|commit|build|hire|kaufen|investieren)",
            r"is (it|this) worth",
        ],
    ),
    (
        "T5-FELT",
        [
            r"i feel like|it feels like|my gut (says|tells)|feels? (off|wrong|weird|sketchy)",
            r"obviously (he|she|they|it)",
        ],
    ),
    (
        "T6-INTAKE-AUTHORITY",
        [r"\b(new|start|take on|quote) (a |the )?(client project|assignment|architecture|migration)\b"],
    ),
    ("T7-END-USER-CAPABILITY", [r"\b(explain (it )?simply|plain english|non-technical|einfach erklären)\b"]),
]

META_REMINDER_KERNEL = (
    "<system-reminder>\nMETA-AWARENESS GATE (Athena v3.1 Kernel) - fired: {classes}\n"
    "1. ARENA: What is the implicit contract vs stated narrative? | 2. PRIOR: Empirical base rate?\n"
    "3. DISCRIMINATORS: Falsifiable facts? | 4. SIGN CHECK (MP-16): Test sign inversion.\n"
    "5. RECEIVER FRAME (SimToM): Counterparty decode? | 6. F != R: Felt intensity != evidence.\n"
    "7. PAYOFF ASYMMETRY: Enforce Law #1 (No Irreversible Ruin > 5%).\n</system-reminder>"
)

META_PATTERNS: dict[str, dict[str, Any]] = {
    "MP-1": {
        "name": "Sharecropping Law",
        "description": "Laboring on a rented platform without owning state/distribution subsidizes the landlord.",
        "patterns": [r"\bplatform\b", r"\bvendor lock\b", r"\btake[\s-]rate\b", r"\bcommission\b", r"\bsharecrop\w*"],
    },
    "MP-2": {
        "name": "Efficiency-Survival Inversion",
        "description": "Over-optimization removes the slack and redundancy needed to survive tail shocks.",
        "patterns": [
            r"\bover[\s-]optimi[zs]\w*",
            r"\bsingle point of failure\b",
            r"\bfragil\w*",
            r"\bergodicit\w*",
            r"\bmargin of safety\b",
        ],
    },
    "MP-5": {
        "name": "Form-Substance Gap",
        "description": "Stated narratives and surface labels often diverge from operative incentives and mechanisms.",
        "patterns": [
            r"\bhidden (meaning|agenda)\b",
            r"\bofficial story\b",
            r"\boptics\b",
            r"\bform vs substance\b",
            r"\bsla\b",
        ],
    },
    "MP-6": {
        "name": "Compounding vs Linear",
        "description": "Convert repeatable operational toil into compounding code, skills, and automated pipelines.",
        "patterns": [r"\bsweat equity\b", r"\blinear\b", r"\bmanual toil\b", r"\bautomat(e|ion)\b", r"\bcompounding\b"],
    },
    "MP-7": {
        "name": "Structural Protection",
        "description": "Survivors are insulated by deterministic circuit breakers, ruin vetoes, and firewalls.",
        "patterns": [
            r"\bcircuit breaker\b",
            r"\bfirewall\b",
            r"\bruin\b",
            r"\bliabilit\w*",
            r"\bindemnit\w*",
            r"\bguardrail\w*",
        ],
    },
    "MP-9": {
        "name": "Leverage Inversion & Arena Selection",
        "description": "Repositioning into a favorable arena (Blue Curve) beats tactical micro-optimization in a capped game.",
        "patterns": [
            r"\bred curve\b",
            r"\bblue curve\b",
            r"\bwrong (game|arena)\b",
            r"\btable selection\b",
            r"\barena\b",
        ],
    },
    "MP-13": {
        "name": "Principal-Agent Misalignment",
        "description": "Delegated agents optimize their own metrics unless verified by independent ground-truth receipts.",
        "patterns": [r"\bcontractor\b", r"\bmisalignment\b", r"\bconflict of interest\b", r"\bverify\b", r"\baudit\b"],
    },
    "MP-16": {
        "name": "Variance vs Edge",
        "description": "Short-term streaks mask tail risk; enforce 1/3 Kelly sizing and Brier score calibration.",
        "patterns": [
            r"\bshort[\s-]gamma\b",
            r"\bvariance\b",
            r"\bdrawdown\b",
            r"\btail risk\b",
            r"\bkelly\b",
            r"\bmonte carlo\b",
        ],
    },
    "MP-17": {
        "name": "Iceberg Price Principle",
        "description": "Upfront price is the tip; maintenance, switching cost, and lock-in sit below the waterline.",
        "patterns": [
            r"\bhidden cost\b",
            r"\blifecycle cost\b",
            r"\btotal cost of ownership\b",
            r"\btco\b",
            r"\biceberg\b",
        ],
    },
}

ROLE_BUDGETS: dict[str, dict[str, Any]] = {
    "front_desk": {"max_bytes": 12288, "include_personal": True, "max_facts_per_topic": 3},
    "scoped_worker": {"max_bytes": 4915, "include_personal": False, "max_facts_per_topic": 5},
    "red_team_auditor": {"max_bytes": 4915, "include_personal": False, "max_facts_per_topic": 3},
    "tainted": {"max_bytes": 0, "include_personal": False, "max_facts_per_topic": 0},
}


def read_jsonl_tail_records(path: str | Path, max_bytes: int = 65536, max_lines: int = 50) -> list[dict[str, Any]]:
    """Bounded O(1) 64KB EOF seek reader for JSONL telemetry & receipt ledgers."""
    p = Path(path)
    if not p.is_file():
        return []
    try:
        size = p.stat().st_size
        if size <= 0:
            return []
        read_size = min(size, max_bytes)
        with open(p, "rb") as f:
            if size > read_size:
                f.seek(size - read_size, os.SEEK_SET)
            raw = f.read(read_size)
        if size > read_size:
            nl = raw.find(b"\n")
            if nl != -1:
                raw = raw[nl + 1 :]
        lines = [ln.strip() for ln in raw.decode("utf-8", errors="replace").splitlines() if ln.strip()]
        records: list[dict[str, Any]] = []
        for ln in lines[-max_lines:]:
            try:
                obj = json.loads(ln)
                if isinstance(obj, dict):
                    records.append(obj)
            except ValueError:
                continue
        return records
    except OSError:
        return []


def detect_crisis_signal(text: str) -> bool:
    """Protocol 509 crisis and self-harm detector."""
    if not text:
        return False
    if any(ex.search(text) for ex in _CRISIS_EXCLUSIONS):
        return False
    return any(p.search(text) for p in _CRISIS_PATTERNS)


def classify_meta_awareness(prompt: str) -> list[str]:
    """Classify prompt against T1-T7 structural meta-awareness classes."""
    p = (prompt or "").lower()
    fired: list[str] = []
    for name, patterns in META_CLASSES:
        if any(re.search(pat, p) for pat in patterns):
            fired.append(name)
    return fired


def detect_latent_meta_patterns(query: str, max_patterns: int = 2) -> list[dict[str, Any]]:
    """Map query onto Athena's core Meta-Patterns (<2ms)."""
    q_low = (query or "").lower()
    matches: list[tuple[str, int, dict[str, Any]]] = []
    for mp_id, meta in META_PATTERNS.items():
        hits = sum(1 for pat in meta["patterns"] if re.search(pat, q_low))
        if hits > 0:
            matches.append((mp_id, hits, meta))
    matches.sort(key=lambda x: x[1], reverse=True)
    return [
        {"id": mp_id, "name": meta["name"], "description": meta["description"], "hits": hits}
        for mp_id, hits, meta in matches[:max_patterns]
    ]


def compute_lambda(query: str) -> dict[str, Any]:
    """Compute objective risk/complexity Lambda score (0-100) and assign SNIPER / STANDARD / ULTRA tier."""
    cleaned = (query or "").strip()
    if not cleaned:
        return {"score": 0, "tier": "SNIPER", "vector_mode": "local", "features": [], "is_crisis": False}

    if detect_crisis_signal(cleaned):
        return {
            "score": 100,
            "tier": "ULTRA",
            "vector_mode": "none",
            "features": [{"name": "protocol_509_crisis", "weight": 100}],
            "is_crisis": True,
            "crisis_referral": CRISIS_REFERRAL_TEXT,
        }

    q_low = cleaned.lower()
    words = q_low.split()
    if len(words) <= 4 and any(re.search(p, q_low) for p in _TRIVIAL_PATTERNS):
        return {
            "score": 2,
            "tier": "SNIPER",
            "vector_mode": "local",
            "features": [{"name": "trivial_opener", "weight": 2}],
            "is_crisis": False,
        }

    score = 10
    features: list[dict[str, Any]] = [{"name": "base_standard", "weight": 10}]

    for pat_group, weight in (
        (_RUIN_RISK_PATTERNS, 30),
        (_IRREVERSIBILITY_PATTERNS, 25),
        (_FINANCIAL_PATTERNS, 20),
        (_STRATEGIC_PATTERNS, 15),
    ):
        for pat, label in pat_group:
            if re.search(pat, q_low):
                score += weight
                features.append({"name": label, "weight": weight})
                break

    if len(words) > 60:
        score += 10
        features.append({"name": "long_multi_constraint", "weight": 10})

    score = min(100, score)
    if score < 10:
        tier, vec_mode = "SNIPER", "local"
    elif score <= 30:
        tier, vec_mode = "STANDARD", ("auto" if score <= 25 else "always")
    else:
        tier, vec_mode = "ULTRA", "always"

    return {
        "score": score,
        "tier": tier,
        "vector_mode": vec_mode,
        "features": features,
        "is_crisis": False,
    }


def check_command_ruin(command: str) -> tuple[bool, list[str]]:
    """Structured shlex-tokenized Law #1 Ruin & Secret Exfiltration Check."""
    if not command or not command.strip():
        return True, []

    red_flags: list[str] = []
    try:
        tokens = shlex.split(command)
    except ValueError:
        tokens = command.split()
        red_flags.append("malformed_shell_syntax")

    if not tokens:
        return True, []

    cmd = tokens[0].lower()
    protected_targets = (
        ".env",
        "id_ed25519",
        "id_rsa",
        "oracle_key.pem",
        "/opt/docker/stacks/jarvis/.env",
        ".context",
        ".agent",
    )

    if ">" in command:
        for part in command.split(">")[1:]:
            tgt = (part.strip().split()[0] if part.strip() else "").strip("'\"")
            if any(p in tgt for p in protected_targets) or tgt in ("/", "/etc", "/opt/docker"):
                return False, ["truncating_redirection_on_protected_path"]

    if cmd in ("bash", "sh", "zsh") and "-c" in tokens:
        idx = tokens.index("-c")
        if idx + 1 < len(tokens):
            ok, sub_flags = check_command_ruin(tokens[idx + 1])
            if not ok:
                return False, ["nested_shell_veto", *sub_flags]

    if cmd == "git":
        if "reset" in tokens and any(t in tokens for t in ("--hard", "-hard")):
            return False, ["git_reset_hard"]
        if "push" in tokens and any(t in tokens for t in ("--force", "-f", "--force-with-lease")):
            return False, ["git_force_push"]
        if "clean" in tokens and any(t.startswith("-") and "f" in t for t in tokens):
            return False, ["git_clean_force"]

    if cmd in ("curl", "wget", "nc", "netcat", "socat") and any(
        sec in command for sec in (".env", "id_ed25519", "oracle_key", "INFISICAL", "KOMODO_API_SECRET")
    ):
        return False, ["secret_exfiltration_risk"]

    if cmd in ("rm", "unlink", "shred", "dd", "mkfs"):
        red_flags.append("destructive_verb")
        has_rf = any(t.startswith("-") and ("r" in t.lower() or "f" in t.lower()) for t in tokens[1:])
        for tok in tokens[1:]:
            clean_tok = tok.strip("'\"").rstrip("/")
            if clean_tok in ("", "/", "/*", "~", ".", "..", "/opt", "/opt/docker", "/workspace", "/config"):
                return False, ["root_or_workspace_wipe_veto"]
            if has_rf and any(p in clean_tok for p in protected_targets):
                return False, ["protected_path_delete_veto"]

    return True, red_flags
