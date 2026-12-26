"""Grok Bot-style Dynamic Visual 'Pages': Persistent, interactive reports & shareable artifacts."""

from __future__ import annotations

import html
import json
import logging
import os
import re
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import ALLOWED_USER_ID, DATA_DIR

log = logging.getLogger("hub.pages")
pages_routes = web.RouteTableDef()

PAGES_DIR = os.path.join(DATA_DIR, "pages")
SAFE_SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,78}[a-z0-9]$")


def _slugify(title: str) -> str:
    base = re.sub(r"[^a-z0-9]+", "-", (title or "page").lower()).strip("-")
    if len(base) < 3:
        base = f"page-{int(time.time())}"
    return base[:64]


def _ensure_pages_dir() -> None:
    os.makedirs(PAGES_DIR, exist_ok=True)


def list_all_pages(limit: int = 50) -> list[dict[str, Any]]:
    """Return metadata for all saved visual Pages sorted newest first."""
    _ensure_pages_dir()
    items: list[dict[str, Any]] = []
    try:
        for fname in os.listdir(PAGES_DIR):
            if not fname.endswith(".json"):
                continue
            fpath = os.path.join(PAGES_DIR, fname)
            try:
                with open(fpath, encoding="utf-8") as f:
                    data = json.load(f)
                items.append(
                    {
                        "slug": data.get("slug", fname[:-5]),
                        "title": data.get("title", "Untitled Page"),
                        "summary": data.get("summary", ""),
                        "author": data.get("author", "Hermes"),
                        "category": data.get("category", "analysis"),
                        "tags": data.get("tags", []),
                        "blocks_count": len(data.get("blocks", [])),
                        "created_at": data.get("created_at", 0),
                        "updated_at": data.get("updated_at", 0),
                        "url": f"/p/{data.get('slug', fname[:-5])}",
                    }
                )
            except (OSError, ValueError) as exc:
                log.debug("Skipping malformed page %s: %s", fname, exc)
    except OSError as exc:
        log.warning("Failed listing pages dir: %s", exc)

    items.sort(key=lambda x: float(x.get("updated_at") or x.get("created_at") or 0), reverse=True)
    return items[:limit]


def get_page_by_slug(slug: str) -> dict[str, Any] | None:
    clean = (slug or "").strip().lower()
    if not SAFE_SLUG_RE.match(clean):
        return None
    fpath = os.path.join(PAGES_DIR, f"{clean}.json")
    if not os.path.isfile(fpath):
        return None
    try:
        with open(fpath, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError) as exc:
        log.warning("Failed reading page %s: %s", clean, exc)
        return None


def save_page(payload: dict[str, Any]) -> dict[str, Any]:
    """Create or update a visual Page artifact."""
    _ensure_pages_dir()
    title = str(payload.get("title") or "Hermes Visual Report").strip()[:140]
    raw_slug = str(payload.get("slug") or "").strip().lower()
    slug = raw_slug if SAFE_SLUG_RE.match(raw_slug) else _slugify(title)

    existing = get_page_by_slug(slug)
    now = time.time()

    blocks = payload.get("blocks")
    if not isinstance(blocks, list):
        md_content = str(payload.get("content") or payload.get("markdown") or "")
        blocks = [{"type": "markdown", "title": "Overview", "content": md_content}] if md_content else []

    doc: dict[str, Any] = {
        "slug": slug,
        "title": title,
        "summary": str(payload.get("summary") or "")[:400],
        "author": str(payload.get("author") or "Hermes Chief of Staff")[:80],
        "category": str(payload.get("category") or "analysis")[:40],
        "tags": [str(t)[:32] for t in (payload.get("tags") or []) if str(t).strip()][:10],
        "blocks": blocks,
        "created_at": existing.get("created_at", now) if existing else now,
        "updated_at": now,
        "url": f"/p/{slug}",
    }

    fpath = os.path.join(PAGES_DIR, f"{slug}.json")
    with open(f"{fpath}.tmp", "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=2, ensure_ascii=False)
    os.replace(f"{fpath}.tmp", fpath)
    return doc


def delete_page_by_slug(slug: str) -> bool:
    clean = (slug or "").strip().lower()
    if not SAFE_SLUG_RE.match(clean):
        return False
    fpath = os.path.join(PAGES_DIR, f"{clean}.json")
    if os.path.isfile(fpath):
        os.remove(fpath)
        return True
    return False


def _render_standalone_html(page: dict[str, Any]) -> str:
    title = html.escape(str(page.get("title", "Hermes Page")))
    summary = html.escape(str(page.get("summary", "")))
    author = html.escape(str(page.get("author", "Hermes")))
    blocks_html: list[str] = []

    for b in page.get("blocks", []):
        if not isinstance(b, dict):
            continue
        btype = str(b.get("type", "markdown")).lower()
        btitle = html.escape(str(b.get("title", "")))
        header = f'<h3 class="text-sm font-semibold text-cyan-300 mb-2">{btitle}</h3>' if btitle else ""

        if btype == "kpi_grid":
            metrics = b.get("metrics") or []
            cards = []
            for m in metrics:
                if not isinstance(m, dict):
                    continue
                lbl = html.escape(str(m.get("label", "")))
                val = html.escape(str(m.get("value", "")))
                delta = html.escape(str(m.get("delta", "")))
                cards.append(
                    f'<div class="p-3 rounded-lg bg-slate-900/90 border border-slate-800">'
                    f'<div class="text-xs text-slate-400">{lbl}</div>'
                    f'<div class="text-lg font-bold text-white mt-0.5">{val}</div>'
                    f'<div class="text-[11px] text-emerald-400">{delta}</div></div>'
                )
            blocks_html.append(
                f'<section class="p-4 rounded-xl bg-slate-900/60 border border-slate-800/80">{header}'
                f'<div class="grid grid-cols-2 md:grid-cols-4 gap-3">{"".join(cards)}</div></section>'
            )
        elif btype == "table":
            cols = [html.escape(str(c)) for c in (b.get("columns") or [])]
            rows = b.get("rows") or []
            th = "".join(
                f'<th class="px-3 py-2 text-left text-xs text-cyan-300 border-b border-slate-800">{c}</th>'
                for c in cols
            )
            trs = []
            for r in rows:
                if isinstance(r, list):
                    tds = "".join(
                        f'<td class="px-3 py-2 text-xs text-slate-300 border-b border-slate-800/50">{html.escape(str(cell))}</td>'
                        for cell in r
                    )
                    trs.append(f"<tr>{tds}</tr>")
            blocks_html.append(
                f'<section class="p-4 rounded-xl bg-slate-900/60 border border-slate-800/80 overflow-x-auto">{header}'
                f'<table class="w-full border-collapse"><thead><tr>{th}</tr></thead><tbody>{"".join(trs)}</tbody></table></section>'
            )
        else:
            body = html.escape(str(b.get("content") or b.get("text") or ""))
            blocks_html.append(
                f'<section class="p-4 rounded-xl bg-slate-900/60 border border-slate-800/80">{header}'
                f'<pre class="whitespace-pre-wrap font-sans text-sm text-slate-200 leading-relaxed">{body}</pre></section>'
            )

    return f"""<!DOCTYPE html>
<html lang="de" class="dark">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <link rel="icon" href="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'><text y='.9em' font-size='90'>⚡</text></svg>" />
  <title>{title} · Hermes Pages</title>
  <style>
    body {{ background:#080c14; color:#f1f5f9; font-family:system-ui,-apple-system,sans-serif; margin:0; padding:1.5rem; }}
    .max-w-4xl {{ max-width:56rem; margin:0 auto; }}
    .space-y-6 > * + * {{ margin-top:1.5rem; }}
    .p-6 {{ padding:1.5rem; }} .p-4 {{ padding:1rem; }} .p-3 {{ padding:0.75rem; }}
    .rounded-2xl {{ border-radius:1rem; }} .rounded-xl {{ border-radius:0.75rem; }} .rounded-lg {{ border-radius:0.5rem; }}
    .bg-slate-900\\/80, .bg-slate-900\\/60, .bg-slate-900\\/90 {{ background:#0f172a; }}
    .border {{ border:1px solid #1e293b; }} .border-cyan-500\\/30 {{ border-color:rgba(6,182,212,0.35); }}
    .text-cyan-400, .text-cyan-300 {{ color:#22d3ee; }} .text-emerald-400 {{ color:#34d399; }}
    .text-slate-300 {{ color:#cbd5e1; }} .text-slate-400 {{ color:#94a3b8; }} .text-white {{ color:#ffffff; }}
    .text-2xl {{ font-size:1.5rem; margin:0.25rem 0; }} .text-lg {{ font-size:1.125rem; }} .text-sm {{ font-size:0.875rem; }} .text-xs {{ font-size:0.75rem; }}
    .font-bold {{ font-weight:700; }} .font-semibold {{ font-weight:600; }} .font-mono {{ font-family:monospace; }}
    .uppercase {{ text-transform:uppercase; }}
    .grid {{ display:grid; grid-template-columns:repeat(auto-fit,minmax(160px,1fr)); gap:0.75rem; }}
    table {{ width:100%; border-collapse:collapse; }}
    th, td {{ padding:0.5rem 0.75rem; text-align:left; border-bottom:1px solid #1e293b; font-size:0.8rem; }}
    pre {{ white-space:pre-wrap; font-family:inherit; margin:0; line-height:1.6; }}
  </style>
</head>
<body class="bg-[#080c14] text-slate-100 min-h-screen p-4 md:p-8">
  <main class="max-w-4xl mx-auto space-y-6">
    <header class="p-6 rounded-2xl bg-slate-900/80 border border-cyan-500/30 shadow-lg">
      <div class="text-xs font-mono uppercase text-cyan-400">Hermes Dynamic Page · by {author}</div>
      <h1 class="text-2xl font-bold text-white mt-1">{title}</h1>
      <p class="text-sm text-slate-300 mt-2">{summary}</p>
    </header>
    {"".join(blocks_html)}
  </main>
</body>
</html>"""


@pages_routes.get("/api/pages")
async def api_list_pages(request: web.Request) -> web.Response:
    limit = min(int(request.query.get("limit", "50")), 100)
    return web.json_response({"ok": True, "pages": list_all_pages(limit=limit)})


@pages_routes.get("/api/pages/{slug}")
async def api_get_page(request: web.Request) -> web.Response:
    page = get_page_by_slug(request.match_info.get("slug", ""))
    if not page:
        return web.json_response({"error": "Page not found"}, status=404)
    return web.json_response({"ok": True, "page": page})


@pages_routes.post("/api/pages")
async def api_create_page(request: web.Request) -> web.Response:
    uid = request_user(request) or str(request.get("user_id") or ALLOWED_USER_ID)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        payload = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "Invalid JSON"}, status=400)
    page = save_page(payload)
    return web.json_response({"ok": True, "page": page})


@pages_routes.delete("/api/pages/{slug}")
async def api_delete_page(request: web.Request) -> web.Response:
    deleted = delete_page_by_slug(request.match_info.get("slug", ""))
    if not deleted:
        return web.json_response({"error": "Page not found"}, status=404)
    return web.json_response({"ok": True})


@pages_routes.get("/p/{slug}")
async def view_standalone_page(request: web.Request) -> web.Response:
    page = get_page_by_slug(request.match_info.get("slug", ""))
    if not page:
        return web.Response(text="Page not found", status=404)
    return web.Response(text=_render_standalone_html(page), content_type="text/html")
