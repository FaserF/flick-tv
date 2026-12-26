"""Hermes Digital Shop Studio - Gumroad Backend & API Routes.

Provides REST endpoints for drafts review, live/dry-run publishing,
mega-bundle generation, timed promos, analytics, and asset serving.
"""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import logging
import os
import secrets
import sys
import time
from pathlib import Path

from aiohttp import web

# Ensure personal/hermes/scripts is in python path
_SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts"
if str(_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(_SCRIPTS_DIR))

from shop_analytics import calculate_shop_analytics, simulate_sale  # noqa: E402
from shop_bundles_and_promos import create_timed_promo, synthesize_mega_bundle  # noqa: E402
from shop_publisher import get_gumroad_token, publish_draft  # noqa: E402
from shop_qa_gate import run_qa_gate  # noqa: E402
from shop_state import get_business_profile, get_shop_data_dir, load_state, save_state  # noqa: E402
from shop_studio_daemon import generate_bilingual_pair  # noqa: E402
from shop_vector_memory import record_feedback  # noqa: E402

log = logging.getLogger("hub.shop_studio")
shop_studio_routes = web.RouteTableDef()
ASSET_SECRET = (os.getenv("SESSION_SECRET") or secrets.token_hex(32)).encode()


def sign_asset_path(rel_path: str, ttl_seconds: int = 86400) -> str:
    """Generate HMAC signed query parameters for external or unauthenticated asset fetch."""
    exp = int(time.time()) + ttl_seconds
    msg = f"{rel_path}:{exp}".encode()
    sig = hmac.new(ASSET_SECRET, msg, hashlib.sha256).hexdigest()
    return f"path={rel_path}&exp={exp}&sig={sig}"


def verify_asset_signature(rel_path: str, exp_str: str, sig: str) -> bool:
    """Verify HMAC signature and expiry for signed asset URL."""
    try:
        exp = int(exp_str)
        if exp < time.time():
            return False
        msg = f"{rel_path}:{exp}".encode()
        expected = hmac.new(ASSET_SECRET, msg, hashlib.sha256).hexdigest()
        return hmac.compare_digest(sig, expected)
    except (ValueError, TypeError):
        return False


@shop_studio_routes.get("/api/shop/status")
async def handle_status(_request: web.Request) -> web.Response:
    """Return shop operational mode, token status, and high-level counts."""
    state = load_state()
    analytics = calculate_shop_analytics()
    token = get_gumroad_token()
    mode = os.getenv("SHOP_MODE", "dry-run").lower()

    return web.json_response(
        {
            "brand": os.getenv("SHOP_BRAND", "Atelier Nordlicht"),
            "mode": mode,
            "has_token": bool(token),
            "store_url": "https://ateliernordlicht.gumroad.com",
            "business_profile": get_business_profile(),
            "pairs_count": len(state.get("pairs", {})),
            "drafts_count": len(state.get("drafts", {})),
            "bundles_count": len(state.get("bundles", {})),
            "promos_count": len(state.get("promos", {})),
            "analytics": analytics,
        }
    )


@shop_studio_routes.get("/api/shop/business-profile")
async def handle_business_profile(_request: web.Request) -> web.Response:
    """Return German legal identity, tax classification, and Impressum template."""
    return web.json_response(get_business_profile())


@shop_studio_routes.get("/api/shop/drafts")
async def handle_list_drafts(_request: web.Request) -> web.Response:
    """List all digital product drafts and bilingual pair groupings."""
    state = load_state()
    return web.json_response(
        {
            "pairs": list(state.get("pairs", {}).values()),
            "drafts": list(state.get("drafts", {}).values()),
        }
    )


@shop_studio_routes.get("/api/shop/drafts/{id}")
async def handle_get_draft(request: web.Request) -> web.Response:
    """Fetch single draft with full QA audit report and assets."""
    draft_id = request.match_info["id"]
    state = load_state()
    draft = state.get("drafts", {}).get(draft_id)
    if not draft:
        return web.json_response({"error": f"Draft '{draft_id}' not found"}, status=404)
    return web.json_response(draft)


@shop_studio_routes.patch("/api/shop/drafts/{id}")
async def handle_patch_draft(request: web.Request) -> web.Response:
    """Inline editor: updates title, price, description, tags with QA recalculation."""
    draft_id = request.match_info["id"]
    state = load_state()
    draft = state.get("drafts", {}).get(draft_id)
    if not draft:
        return web.json_response({"error": f"Draft '{draft_id}' not found"}, status=404)

    try:
        body = await request.json()
    except Exception as exc:
        return web.json_response({"error": f"Invalid JSON payload: {exc}"}, status=400)

    # Allowed fields
    if "title" in body:
        draft["title"] = str(body["title"]).strip()
    if "price_eur" in body:
        try:
            draft["price_eur"] = round(float(body["price_eur"]), 2)
        except (ValueError, TypeError):
            return web.json_response({"error": "Invalid price_eur format"}, status=400)
    if "description" in body:
        draft["description"] = str(body["description"])
    if "tags" in body and isinstance(body["tags"], list):
        draft["tags"] = [str(t).strip() for t in body["tags"]]
    if "custom_summary" in body:
        draft["custom_summary"] = str(body["custom_summary"]).strip()

    # Re-verify QA gate
    passed, qa_report = run_qa_gate(draft)
    draft["qa_report"] = qa_report
    save_state(state)

    # Record edit learning signal in vector memory
    try:
        record_feedback(
            concept_title=draft.get("title", draft_id),
            niche=draft.get("niche", "general"),
            feedback_type="edit",
            lang=draft.get("lang", "en"),
            score=0.2,
            metadata={"edited_fields": list(body.keys()), "price": draft.get("price_eur")},
        )
    except Exception as exc:
        log.warning("Vector feedback recording for edit failed: %s", exc)

    return web.json_response({"success": True, "draft": draft, "qa_passed": passed})


@shop_studio_routes.post("/api/shop/drafts/{id}/publish")
async def handle_publish_draft(request: web.Request) -> web.Response:
    """Publish draft to Gumroad (live or dry-run)."""
    draft_id = request.match_info["id"]
    dry_run = None
    try:
        body = await request.json()
        if "dry_run" in body:
            dry_run = bool(body["dry_run"])
    except Exception as exc:
        log.debug("No optional JSON body for publish_draft %s: %s", draft_id, exc)

    try:
        result = await publish_draft(draft_id, dry_run=dry_run, enforce_qa=True)
        return web.json_response({"success": True, "result": result})
    except Exception as exc:
        log.exception("Publish failed for %s", draft_id)
        return web.json_response({"error": str(exc)}, status=400)


@shop_studio_routes.post("/api/shop/drafts/{id}/reject")
async def handle_reject_draft(request: web.Request) -> web.Response:
    """Reject draft, mark status, and record negative vector ranking."""
    draft_id = request.match_info["id"]
    state = load_state()
    draft = state.get("drafts", {}).get(draft_id)
    if not draft:
        return web.json_response({"error": f"Draft '{draft_id}' not found"}, status=404)

    draft["status"] = "rejected"
    save_state(state)

    try:
        record_feedback(
            concept_title=draft.get("title", draft_id),
            niche=draft.get("niche", "general"),
            feedback_type="rej",
            lang=draft.get("lang", "en"),
            score=-0.5,
        )
    except Exception as exc:
        log.warning("Vector rejection recording failed: %s", exc)

    return web.json_response({"success": True, "draft_id": draft_id, "status": "rejected"})


@shop_studio_routes.post("/api/shop/generate")
async def handle_generate(request: web.Request) -> web.Response:
    """Trigger bilingual generation pipeline."""
    body = {}
    try:
        body = await request.json()
    except Exception as exc:
        log.debug("No JSON body for shop generate: %s", exc)

    product_type = body.get("product_type", "planner")
    theme = body.get("theme")
    palette = body.get("palette", "nordic_pine")

    try:
        res = await asyncio.to_thread(
            generate_bilingual_pair,
            product_type=product_type,
            theme_title=theme,
            palette_key=palette,
            dry_run=True,
        )
        return web.json_response({"success": True, "result": res})
    except Exception as exc:
        log.exception("Bilingual generation failed")
        return web.json_response({"error": str(exc)}, status=500)


@shop_studio_routes.get("/api/shop/bundles")
async def handle_list_bundles(_request: web.Request) -> web.Response:
    """List synthesized product bundles."""
    state = load_state()
    return web.json_response({"bundles": list(state.get("bundles", {}).values())})


@shop_studio_routes.post("/api/shop/bundles/create")
async def handle_create_bundle(request: web.Request) -> web.Response:
    """Synthesize mega-bundle from draft IDs."""
    try:
        body = await request.json()
    except Exception as exc:
        return web.json_response({"error": f"Invalid JSON: {exc}"}, status=400)

    product_ids = body.get("product_ids", [])
    title = body.get("title", "Complete Digital Mega Bundle")
    slug = body.get("slug", f"mega-bundle-{int(time.time())}")
    lang = body.get("lang", "en")
    niche = body.get("niche", "minimal_sand")
    discount_pct = int(body.get("discount_pct", 25))

    try:
        bundle = await asyncio.to_thread(
            synthesize_mega_bundle,
            product_ids=product_ids,
            bundle_title=title,
            bundle_slug=slug,
            lang=lang,
            niche=niche,
            discount_pct=discount_pct,
        )
        return web.json_response({"success": True, "bundle": bundle})
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=400)


@shop_studio_routes.get("/api/shop/promos")
async def handle_list_promos(_request: web.Request) -> web.Response:
    """List scheduled and active promotional discounts."""
    state = load_state()
    return web.json_response({"promos": list(state.get("promos", {}).values())})


@shop_studio_routes.post("/api/shop/promos/create")
async def handle_create_promo(request: web.Request) -> web.Response:
    """Launch timed discount promo with margin gate."""
    try:
        body = await request.json()
    except Exception as exc:
        return web.json_response({"error": f"Invalid JSON: {exc}"}, status=400)

    product_id = body.get("product_id")
    code = body.get("code", "SALE20")
    discount_pct = int(body.get("discount_pct", 20))
    duration_days = int(body.get("duration_days", 7))
    reason = body.get("reason", "Seasonal Flash Sale")

    try:
        promo = await create_timed_promo(
            product_id=product_id,
            code_name=code,
            discount_pct=discount_pct,
            duration_days=duration_days,
            reason=reason,
        )
        return web.json_response({"success": True, "promo": promo})
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=400)


@shop_studio_routes.post("/api/shop/analytics/simulate-sale")
async def handle_simulate_sale(request: web.Request) -> web.Response:
    """Simulate a transaction for dry-run verification and analytics."""
    try:
        body = await request.json()
    except Exception as exc:
        return web.json_response({"error": f"Invalid JSON: {exc}"}, status=400)

    product_id = body.get("product_id")
    gross = float(body.get("gross")) if "gross" in body else None
    discover = bool(body.get("discover", False))

    try:
        tx = simulate_sale(product_id=product_id, gross_override=gross, discover=discover)
        analytics = calculate_shop_analytics()
        return web.json_response({"success": True, "transaction": tx, "analytics": analytics})
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=400)


@shop_studio_routes.get("/api/shop/asset")
async def handle_serve_asset(request: web.Request) -> web.StreamResponse:
    """Safely stream product files, mockups, and Pinterest pins."""
    rel_path = request.query.get("path", "")
    if not rel_path:
        return web.json_response({"error": "Missing 'path' query parameter"}, status=400)

    base_dir = get_shop_data_dir().resolve()
    target_path = Path(rel_path)
    if not target_path.is_absolute():
        target_path = (base_dir / target_path).resolve()
    else:
        target_path = target_path.resolve()

    # Path traversal protection
    try:
        target_path.relative_to(base_dir)
    except ValueError:
        return web.json_response({"error": "Access denied: Path outside shop data directory"}, status=403)

    if not target_path.exists() or not target_path.is_file():
        return web.json_response({"error": f"File not found: {target_path.name}"}, status=404)

    return web.FileResponse(target_path)
