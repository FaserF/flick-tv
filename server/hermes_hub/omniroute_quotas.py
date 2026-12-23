"""OmniRoute quota aggregation and formatting helpers."""

from __future__ import annotations

import datetime
from typing import Any


def format_reset_time(val: Any) -> str:
    """Format timestamp or ISO datetime string into human readable delta."""
    if not val:
        return ""
    try:
        if isinstance(val, (int, float)):
            dt = datetime.datetime.fromtimestamp(val / 1000 if val > 1e11 else val, tz=datetime.UTC)
        else:
            dt = datetime.datetime.fromisoformat(str(val).replace("Z", "+00:00"))
        diff = int((dt - datetime.datetime.now(datetime.UTC)).total_seconds())
        if diff <= 0:
            return ""
        d, h, m = diff // 86400, (diff % 86400) // 3600, (diff % 3600) // 60
        return f"{d}d{h}h" if d else f"{h}h{m}m" if h else f"{m}m"
    except Exception:
        return ""


def parse_omniroute_quotas(prov_res: dict, lim_res: dict, ana_res: dict) -> dict[str, list[dict]]:
    """Synthesize live AGY, Gemini pool, and upstream provider quotas."""
    conns = prov_res.get("connections", [])
    caches = lim_res.get("caches", {})
    by_acc = ana_res.get("byAccount", [])
    tokens = {a.get("account"): (a.get("totalTokens", 0), a.get("requests", 0)) for a in by_acc if isinstance(a, dict)}

    agy, gemini, other = [], [], []
    for c in conns if isinstance(conns, list) else []:
        if not c.get("isActive"):
            continue
        prov = str(c.get("provider", "other")).lower()
        name = c.get("name") or c.get("email") or str(c.get("id", ""))[:10]
        short = name.split("@")[0][:18] if "@" in name else name[:16]
        cid = c.get("id", "")
        psd = c.get("providerSpecificData") or {}
        tier = str(psd.get("subscriptionTier") or psd.get("plan") or psd.get("tier") or "Free")
        cache = caches.get(cid, {}) or {}
        quotas = cache.get("quotas", {}) or {}
        tok, reqs = tokens.get(name, tokens.get(cid, (0, 0)))

        if prov == "agy":
            cl, gm = quotas.get("claude_gpt_weekly", {}), quotas.get("gemini_weekly", {})
            cl_rem, gm_rem = cl.get("remainingPercentage"), gm.get("remainingPercentage")
            rst = format_reset_time(cl.get("resetAt")) or format_reset_time(gm.get("resetAt")) or "-"
            plan = "AI Pro" if "Pro" in tier else "AI Plus" if "Plus" in tier else tier[:10]
            agy.append(
                {
                    "account": short,
                    "plan": plan,
                    "claude_pct": round(float(cl_rem)) if cl_rem is not None else 100,
                    "gemini_pct": round(float(gm_rem)) if gm_rem is not None else 100,
                    "reset": rst,
                    "tokens_24h": int(tok),
                    "requests_24h": int(reqs),
                }
            )
        elif prov == "gemini":
            ok = c.get("testStatus") in ("active", "valid")
            gemini.append(
                {
                    "account": short,
                    "plan": "Free",
                    "remaining_pct": 100 if ok else 0,
                    "tokens_24h": int(tok),
                    "status": "ok" if ok else "error",
                }
            )
        else:
            first = next(iter(quotas.values()), {}) if quotas else {}
            rem = first.get("remainingPercentage") if isinstance(first, dict) else None
            rst = format_reset_time(first.get("resetAt")) if isinstance(first, dict) else ""
            other.append(
                {
                    "provider": prov.upper(),
                    "account": short,
                    "plan": tier[:10],
                    "remaining_pct": round(float(rem)) if rem is not None else 100,
                    "reset": rst or "-",
                    "tokens_24h": int(tok),
                }
            )
    return {"agy": agy, "gemini": gemini, "other": other}
