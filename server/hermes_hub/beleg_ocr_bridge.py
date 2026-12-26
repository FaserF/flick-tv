"""Async bridge running klaracase/paperless-beleg-ocr via OmniRoute Vision."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

log = logging.getLogger("jarvis.beleg_ocr")


def _build_beleg_ocr_config() -> Any:
    """Build paperless_beleg_ocr.Config pointing to OmniRoute Vision and Paperless-ngx."""
    from paperless_beleg_ocr.config import Config

    omni_url = (os.getenv("BELEG_OCR_URL") or os.getenv("OMNIROUTE_URL") or "http://omniroute:20128/v1").strip()
    omni_key = (
        os.getenv("BELEG_OCR_API_KEY")
        or os.getenv("OMNIROUTE_JARVIS_API_KEY")
        or os.getenv("OMNIROUTE_API_KEY")
        or "local"
    ).strip()
    model = (os.getenv("BELEG_OCR_MODEL") or "auto/best-vision").strip()
    paperless_url = (
        os.getenv("BELEG_OCR_PAPERLESS_URL") or os.getenv("PAPERLESS_URL") or "http://127.0.0.1:8090"
    ).strip()
    paperless_token = (os.getenv("PAPERLESS_TOKEN") or os.getenv("PAPERLESS_API_TOKEN") or "").strip()

    return Config(
        beleg_ocr_url=omni_url,
        beleg_ocr_model=model,
        beleg_ocr_api_key=omni_key,
        paperless_url=paperless_url,
        paperless_token=paperless_token,
        dry_run=False,
        overwrite=False,
        force=False,
        create_entities=True,
        locale="de",
        doc_class_tags=True,
        add_note=True,
    )


def _process_doc_sync(doc_id: int) -> dict[str, Any]:
    """Run paperless-beleg-ocr synchronously in a worker thread."""
    from paperless_beleg_ocr.ocr_client import BelegOcrClient
    from paperless_beleg_ocr.paperless_client import PaperlessClient
    from paperless_beleg_ocr.pipeline import process_document

    cfg = _build_beleg_ocr_config()
    if not cfg.paperless_token:
        return {"document_id": doc_id, "action": "skipped", "reason": "missing_paperless_token"}

    ocr_client = BelegOcrClient(
        cfg.beleg_ocr_url,
        model=cfg.beleg_ocr_model,
        api_key=cfg.beleg_ocr_api_key,
        timeout_seconds=cfg.timeout_seconds,
        max_tokens=cfg.max_tokens,
        prompt_path=cfg.prompt_path,
    )
    paperless_client = PaperlessClient(cfg.paperless_url, cfg.paperless_token)
    outcome = process_document(doc_id, cfg, paperless_client, ocr_client)
    return outcome.to_dict()


async def run_beleg_ocr_for_document(doc_id: Any) -> dict[str, Any] | None:
    """Enrich a newly consumed Paperless document via OmniRoute Vision."""
    if doc_id is None:
        return None
    try:
        numeric_id = int(doc_id)
    except (TypeError, ValueError):
        return None

    try:
        result = await asyncio.to_thread(_process_doc_sync, numeric_id)
        log.info(
            "beleg-ocr doc=%s action=%s doc_type=%s",
            numeric_id,
            result.get("action"),
            result.get("doc_type"),
        )
        return result
    except ImportError:
        log.debug("paperless_beleg_ocr not installed in this environment; skipping")
        return None
    except Exception as exc:
        log.warning("beleg-ocr failed for doc %s: %s", numeric_id, exc)
        return None
