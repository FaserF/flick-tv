"""Async AI German tax (EStG) classifier for Paperless-ngx documents."""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import os
import re
from typing import Any

import aiohttp

log = logging.getLogger("jarvis.tax_classifier")

VALID_CATEGORIES = {
    "werbungskosten": "Werbungskosten",
    "lohn": "Lohn / Gehalt",
    "kapital": "Kapitalerträge",
    "versicherung": "Versicherungen / Vorsorge",
    "sonderausgaben": "Sonderausgaben",
    "35a": "Haushaltsnahe / §35a",
    "nebeneinkuenfte": "Nebeneinkünfte",
    "bescheid": "Steuerbescheid / ELSTER",
}

_SYSTEM_PROMPT = (
    "You are a German tax (EStG) document classifier for Paperless-ngx. "
    "Respond ONLY with ONE valid JSON object (no markdown fences):\n"
    '{"tax_relevant": true|false, "tax_year": 2025|null, '
    '"category_key": "werbungskosten"|"lohn"|"kapital"|"versicherung"|'
    '"sonderausgaben"|"35a"|"nebeneinkuenfte"|"bescheid"|"none", '
    '"category_label": "...", "reason": "..."}\n'
    "RULES:\n"
    "1. Distinguish Veranlagungsjahr (tax year) from document issue date! "
    "A 'Lohnsteuerbescheinigung 2025', 'Jahressteuerbescheinigung 2025', "
    "'Jahressteuerauszug 2025', or 'Steuerbescheid 2025' issued in 2026 MUST get tax_year=2025.\n"
    "2. Regular invoices/receipts (Arbeitsmittel, Notebook, Telefon/Internet, ÖPNV, "
    "Versicherungen, Spenden, Handwerker §35a) follow §11 EStG (payment/invoice year).\n"
    "3. Category mapping: lohn (Lohnsteuerbescheinigung, Gehaltsabrechnung), "
    "kapital (Jahressteuerbescheinigung, Trade Republic, ING, VW Bank, Dividenden), "
    "werbungskosten (Arbeitsmittel, Fachliteratur, ÖPNV, Mobilfunk, Homeoffice, Fortbildung), "
    "versicherung (BU, Haftpflicht, Kranken, Vorsorge), sonderausgaben (Spenden, Kirchensteuer), "
    "35a (Handwerker, Haushaltsnahe Dienstleistungen, Nebenkostenabrechnung §35a), "
    "nebeneinkuenfte (VHS, Honorar, selbstständige Einnahmen), bescheid (Steuerbescheid, ELSTER).\n"
    "4. Purely private non-deductible docs (supermarket food, streaming, private letters, "
    "manuals, medical notes without deductible invoice) get tax_relevant=false, category_key='none', tax_year=null."
)


def _extract_json_object(raw: str) -> dict[str, Any]:
    cleaned = raw.strip()
    if cleaned.startswith("```"):
        cleaned = re.sub(r"^```(?:json)?\s*|\s*```$", "", cleaned, flags=re.IGNORECASE | re.DOTALL).strip()
    start, end = cleaned.find("{"), cleaned.rfind("}")
    if start != -1 and end != -1 and end > start:
        cleaned = cleaned[start : end + 1]
    try:
        data = json.loads(cleaned)
        return data if isinstance(data, dict) else {}
    except json.JSONDecodeError:
        out: dict[str, Any] = {}
        rel = re.search(r'"tax_relevant"\s*:\s*(true|false)', cleaned, re.IGNORECASE)
        if rel:
            out["tax_relevant"] = rel.group(1).lower() == "true"
        yr = re.search(r'"tax_year"\s*:\s*(\d{4}|null)', cleaned, re.IGNORECASE)
        if yr:
            out["tax_year"] = None if yr.group(1).lower() == "null" else int(yr.group(1))
        cat = re.search(r'"category_key"\s*:\s*"([^"]+)"', cleaned, re.IGNORECASE)
        if cat:
            out["category_key"] = cat.group(1)
        lbl = re.search(r'"category_label"\s*:\s*"([^"]*)"', cleaned, re.IGNORECASE)
        if lbl:
            out["category_label"] = lbl.group(1)
        if out:
            return out
        raise


def _merge_custom_fields(
    existing_cf: list[dict[str, Any]],
    cf_ids: dict[str, int],
    *,
    tax_relevant: bool,
    tax_year: int | None,
    category_label: str,
) -> list[dict[str, Any]]:
    by_field: dict[int, Any] = {}
    for entry in existing_cf:
        if isinstance(entry, dict) and entry.get("field") is not None:
            by_field[int(entry["field"])] = entry.get("value")

    if "steuerrelevant" in cf_ids:
        by_field[cf_ids["steuerrelevant"]] = bool(tax_relevant)
    if "steuerjahr" in cf_ids:
        by_field[cf_ids["steuerjahr"]] = int(tax_year) if tax_year is not None else None
    if "steuerkategorie" in cf_ids:
        by_field[cf_ids["steuerkategorie"]] = category_label if tax_relevant else ""

    return [{"field": fid, "value": val} for fid, val in by_field.items()]


def _merge_tags(
    existing_tags: list[int],
    year_tag_id: int | None,
    category_tag_id: int | None,
    *,
    tax_relevant: bool,
    all_year_tag_ids: set[int] | None = None,
) -> list[int]:
    strip_ids = all_year_tag_ids or set()
    merged = [int(t) for t in existing_tags if int(t) not in strip_ids]
    if not tax_relevant:
        return merged
    for tid in (year_tag_id, category_tag_id):
        if tid is not None and tid not in merged:
            merged.append(tid)
    return merged


async def _ensure_tag(session: aiohttp.ClientSession, base_url: str, name: str, tag_map: dict[str, int]) -> int:
    key = name.lower()
    if key in tag_map:
        return tag_map[key]
    async with session.post(
        f"{base_url}/api/tags/",
        json={"name": name, "matching_algorithm": 0},
    ) as resp:
        resp.raise_for_status()
        tid = int((await resp.json())["id"])
    tag_map[key] = tid
    return tid


async def _ensure_year_saved_view(session: aiohttp.ClientSession, base_url: str, year: int, year_tag_id: int) -> None:
    view_name = f"Steuer {year}"
    async with session.get(f"{base_url}/api/saved_views/?page_size=200") as resp:
        if resp.status >= 400:
            return
        views = (await resp.json()).get("results", [])
    if any(str(v.get("name") or "").lower() == view_name.lower() for v in views):
        return
    await session.post(
        f"{base_url}/api/saved_views/",
        json={
            "name": view_name,
            "show_on_dashboard": False,
            "show_in_sidebar": True,
            "sort_field": "created",
            "sort_reverse": True,
            "filter_rules": [{"rule_type": 6, "value": str(year_tag_id)}],
        },
    )


async def _call_omniroute_tax_llm(
    session: aiohttp.ClientSession,
    doc: dict[str, Any],
    *,
    omni_url: str,
    omni_key: str,
    model: str,
) -> dict[str, Any]:
    title = str(doc.get("title") or "")
    created = str(doc.get("created") or "")[:10]
    content = str(doc.get("content") or "")[:6000]
    user_msg = f"Title: {title}\nCreated: {created}\nContent:\n{content}"
    endpoint = omni_url.rstrip("/")
    if not endpoint.endswith("/chat/completions"):
        endpoint = f"{endpoint}/chat/completions" if endpoint.endswith("/v1") else f"{endpoint}/v1/chat/completions"
    async with session.post(
        endpoint,
        headers={"Authorization": f"Bearer {omni_key}", "Content-Type": "application/json"},
        json={
            "model": model,
            "temperature": 0.0,
            "max_tokens": 300,
            "messages": [
                {"role": "system", "content": _SYSTEM_PROMPT},
                {"role": "user", "content": user_msg},
            ],
        },
    ) as resp:
        resp.raise_for_status()
        payload = await resp.json()
    raw = str(payload["choices"][0]["message"]["content"])
    return _extract_json_object(raw)


async def classify_tax_document(doc_id: Any, *, force: bool = False) -> dict[str, Any] | None:
    """Classify a Paperless-ngx document for German taxes and update fields/tags/storage path."""
    if doc_id is None:
        return None
    try:
        numeric_id = int(doc_id)
    except TypeError, ValueError:
        return None

    paperless_url = (
        (os.getenv("BELEG_OCR_PAPERLESS_URL") or os.getenv("PAPERLESS_URL") or "http://127.0.0.1:8090")
        .strip()
        .rstrip("/")
    )
    paperless_token = (os.getenv("PAPERLESS_API_TOKEN") or os.getenv("PAPERLESS_TOKEN") or "").strip()
    omni_url = (os.getenv("OMNIROUTE_URL") or os.getenv("BELEG_OCR_URL") or "http://omniroute:20128/v1").strip()
    omni_key = (
        os.getenv("OMNIROUTE_JARVIS_API_KEY") or os.getenv("OMNIROUTE_API_KEY") or os.getenv("BELEG_OCR_API_KEY") or ""
    ).strip()
    model = (os.getenv("TAX_CLASSIFIER_MODEL") or "auto/best-fast").strip()
    if not (paperless_token and omni_key):
        return None

    headers = {
        "Authorization": f"Token {paperless_token}",
        "Content-Type": "application/json",
        "User-Agent": "Jarvis-TaxClassifier/1.0",
    }
    try:
        async with aiohttp.ClientSession(headers=headers, timeout=aiohttp.ClientTimeout(total=45)) as session:
            async with session.get(f"{paperless_url}/api/documents/{numeric_id}/") as r:
                r.raise_for_status()
                doc = await r.json()

            async with session.get(f"{paperless_url}/api/custom_fields/?page_size=200") as r:
                cf_ids = {c["name"].lower(): int(c["id"]) for c in (await r.json()).get("results", [])}

            existing_cf = doc.get("custom_fields") or []
            if not force and "steuerrelevant" in cf_ids:
                if any(
                    isinstance(e, dict) and e.get("field") == cf_ids["steuerrelevant"] and e.get("value") is not None
                    for e in existing_cf
                ):
                    return {"document_id": numeric_id, "action": "skipped", "reason": "already_classified"}

            verdict = await _call_omniroute_tax_llm(session, doc, omni_url=omni_url, omni_key=omni_key, model=model)
            tax_relevant = bool(verdict.get("tax_relevant"))
            raw_year = verdict.get("tax_year")
            tax_year = (
                int(raw_year)
                if isinstance(raw_year, (int, float)) or (isinstance(raw_year, str) and raw_year.isdigit())
                else None
            )
            async with session.get(f"{paperless_url}/api/tags/?page_size=200") as r:
                tag_map = {t["name"].lower(): int(t["id"]) for t in (await r.json()).get("results", [])}

            all_year_tag_ids = {tid for name, tid in tag_map.items() if re.fullmatch(r"steuer:\d{4}", name)}
            existing_year_tags = sorted(
                int(name.split(":")[1])
                for name, tid in tag_map.items()
                if tid in (doc.get("tags") or []) and re.fullmatch(r"steuer:\d{4}", name)
            )

            if tax_relevant and tax_year is None:
                added_day = str(doc.get("added") or "")[:10]
                created_day = str(doc.get("created") or "")[:10]
                if added_day and added_day == created_day and len(existing_year_tags) == 1:
                    tax_year = existing_year_tags[0]
                elif created_day[:4].isdigit():
                    tax_year = int(created_day[:4])
            cat_key = str(verdict.get("category_key") or "none").strip().lower()
            cat_label = VALID_CATEGORIES.get(cat_key) or str(verdict.get("category_label") or "")

            year_tag_id = None
            cat_tag_id = None
            if tax_relevant and tax_year and 2015 <= tax_year <= 2035:
                year_tag_id = await _ensure_tag(session, paperless_url, f"steuer:{tax_year}", tag_map)
                all_year_tag_ids.add(year_tag_id)
                await _ensure_year_saved_view(session, paperless_url, tax_year, year_tag_id)
            if tax_relevant and cat_key in VALID_CATEGORIES:
                cat_tag_id = await _ensure_tag(session, paperless_url, f"steuer:{cat_key}", tag_map)

            patch: dict[str, Any] = {
                "custom_fields": _merge_custom_fields(
                    existing_cf,
                    cf_ids,
                    tax_relevant=tax_relevant,
                    tax_year=tax_year if tax_relevant else None,
                    category_label=cat_label if tax_relevant else "",
                ),
                "tags": _merge_tags(
                    doc.get("tags") or [],
                    year_tag_id,
                    cat_tag_id,
                    tax_relevant=tax_relevant,
                    all_year_tag_ids=all_year_tag_ids,
                ),
            }
            if tax_relevant:
                async with session.get(f"{paperless_url}/api/storage_paths/?page_size=200") as r:
                    sp_map = {s["name"].lower(): int(s["id"]) for s in (await r.json()).get("results", [])}
                if "steuer" in sp_map and doc.get("storage_path") is None:
                    patch["storage_path"] = sp_map["steuer"]

            async with session.patch(f"{paperless_url}/api/documents/{numeric_id}/", json=patch) as r:
                r.raise_for_status()

            out = {
                "document_id": numeric_id,
                "action": "updated",
                "tax_relevant": tax_relevant,
                "tax_year": tax_year,
                "category_key": cat_key,
                "reason": str(verdict.get("reason") or ""),
            }
            log.info("tax-classifier doc=%s relevant=%s year=%s cat=%s", numeric_id, tax_relevant, tax_year, cat_key)
            return out
    except Exception as exc:
        log.warning("tax-classifier failed for doc %s: %s", numeric_id, exc)
        return None


async def _run_cli(args: argparse.Namespace) -> None:
    if args.doc_id is not None:
        res = await classify_tax_document(args.doc_id, force=args.force)
        print(json.dumps(res, ensure_ascii=False))
        return
    base = (os.getenv("PAPERLESS_URL") or "http://127.0.0.1:8090").rstrip("/")
    tok = (os.getenv("PAPERLESS_API_TOKEN") or os.getenv("PAPERLESS_TOKEN") or "").strip()
    headers = {"Authorization": f"Token {tok}", "User-Agent": "Jarvis-TaxClassifier/1.0"}
    async with aiohttp.ClientSession(headers=headers) as session:
        async with session.get(f"{base}/api/documents/?page_size={args.limit}&ordering=-created") as r:
            r.raise_for_status()
            docs = (await r.json()).get("results", [])
    for d in docs:
        res = await classify_tax_document(d["id"], force=args.force)
        print(json.dumps(res, ensure_ascii=False))


def main() -> None:
    parser = argparse.ArgumentParser(description="AI German tax classifier for Paperless-ngx")
    parser.add_argument("--doc-id", type=int, help="Classify a single document ID")
    parser.add_argument("--backfill", action="store_true", help="Classify recent documents")
    parser.add_argument("--limit", type=int, default=100, help="Max docs for --backfill")
    parser.add_argument("--force", action="store_true", help="Re-classify already tagged docs")
    args = parser.parse_args()
    asyncio.run(_run_cli(args))


if __name__ == "__main__":
    main()
