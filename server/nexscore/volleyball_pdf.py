# SPDX-License-Identifier: GPL-3.0-only
"""Pure-Python PDF 1.4 generator for NexScore Volleyball match reports (zero external deps)."""

from __future__ import annotations

import datetime as dt
import re
from typing import Any

VALID_RULESETS: tuple[str, ...] = ("DVV", "BVV", "Beach")
_RULESET_MAP = {r.upper(): r for r in VALID_RULESETS}

_PAGE_W = 595.0  # A4 width in pt
_PAGE_H = 842.0  # A4 height in pt
_MARGIN = 40.0
_CONTENT_W = _PAGE_W - 2 * _MARGIN


def _pdf_escape(text: Any) -> str:
    """Escape text for a PDF WinAnsiEncoding literal string."""
    raw = str(text if text is not None else "")
    cleaned = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]", " ", raw)
    encoded = cleaned.encode("cp1252", errors="replace")
    out: list[str] = []
    for byte in encoded:
        if byte == 0x5C:  # backslash
            out.append(r"\\")
        elif byte == 0x28:  # (
            out.append(r"\(")
        elif byte == 0x29:  # )
            out.append(r"\)")
        elif 0x20 <= byte <= 0x7E:
            out.append(chr(byte))
        else:
            out.append(f"\\{byte:03o}")
    return "".join(out)


def _normalize_strokes(raw_strokes: Any) -> list[list[tuple[float, float]]]:
    """Accept strokes as lists of ``[x, y]`` or ``{"x": x, "y": y}`` points."""
    if not isinstance(raw_strokes, list):
        return []
    strokes: list[list[tuple[float, float]]] = []
    for stroke in raw_strokes:
        if not isinstance(stroke, list):
            continue
        pts: list[tuple[float, float]] = []
        for pt in stroke:
            try:
                if isinstance(pt, dict):
                    x, y = float(pt["x"]), float(pt["y"])
                elif isinstance(pt, (list, tuple)) and len(pt) >= 2:
                    x, y = float(pt[0]), float(pt[1])
                else:
                    continue
            except (KeyError, TypeError, ValueError):
                continue
            pts.append((x, y))
        if pts:
            strokes.append(pts)
    return strokes


class _Canvas:
    """Minimal PDF 1.4 vector/text command builder."""

    def __init__(self) -> None:
        self._ops: list[str] = []

    def rect(
        self,
        x: float,
        y: float,
        w: float,
        h: float,
        *,
        fill_rgb: tuple[float, float, float] | None = None,
        stroke_rgb: tuple[float, float, float] | None = None,
        line_width: float = 0.75,
    ) -> None:
        self._ops.append("q")
        self._ops.append(f"{line_width:.2f} w")
        if fill_rgb is not None:
            self._ops.append(f"{fill_rgb[0]:.3f} {fill_rgb[1]:.3f} {fill_rgb[2]:.3f} rg")
        if stroke_rgb is not None:
            self._ops.append(f"{stroke_rgb[0]:.3f} {stroke_rgb[1]:.3f} {stroke_rgb[2]:.3f} RG")
        self._ops.append(f"{x:.2f} {y:.2f} {w:.2f} {h:.2f} re")
        if fill_rgb is not None and stroke_rgb is not None:
            self._ops.append("B")
        elif fill_rgb is not None:
            self._ops.append("f")
        else:
            self._ops.append("S")
        self._ops.append("Q")

    def line(
        self,
        x1: float,
        y1: float,
        x2: float,
        y2: float,
        *,
        rgb: tuple[float, float, float] = (0.78, 0.82, 0.88),
        line_width: float = 0.6,
    ) -> None:
        self._ops.append(
            f"q {line_width:.2f} w {rgb[0]:.3f} {rgb[1]:.3f} {rgb[2]:.3f} RG "
            f"{x1:.2f} {y1:.2f} m {x2:.2f} {y2:.2f} l S Q"
        )

    def text(
        self,
        x: float,
        y: float,
        value: Any,
        *,
        size: float = 10.0,
        bold: bool = False,
        rgb: tuple[float, float, float] = (0.08, 0.11, 0.16),
    ) -> None:
        font = "/F2" if bold else "/F1"
        self._ops.append(
            f"BT {font} {size:.1f} Tf {rgb[0]:.3f} {rgb[1]:.3f} {rgb[2]:.3f} rg "
            f"1 0 0 1 {x:.2f} {y:.2f} Tm ({_pdf_escape(value)}) Tj ET"
        )

    def signature_box(
        self,
        x: float,
        y: float,
        w: float,
        h: float,
        label: str,
        raw_strokes: Any,
    ) -> None:
        self.rect(x, y, w, h, fill_rgb=(0.985, 0.99, 1.0), stroke_rgb=(0.72, 0.77, 0.84), line_width=0.8)
        self.line(x + 8, y + 18, x + w - 8, y + 18, rgb=(0.78, 0.82, 0.88), line_width=0.5)
        self.text(x + 8, y + 6, label, size=7.5, bold=False, rgb=(0.35, 0.41, 0.50))

        strokes = _normalize_strokes(raw_strokes)
        if not strokes:
            self.text(x + 12, y + h / 2, "(unsigned)", size=8.0, rgb=(0.60, 0.65, 0.72))
            return

        all_pts = [pt for stroke in strokes for pt in stroke]
        min_x = min(p[0] for p in all_pts)
        max_x = max(p[0] for p in all_pts)
        min_y = min(p[1] for p in all_pts)
        max_y = max(p[1] for p in all_pts)
        span_x = max_x - min_x
        span_y = max_y - min_y
        # Treat unit-range strokes as normalized [0, 1] coordinates.
        if 0.0 <= min_x and max_x <= 1.0 and 0.0 <= min_y and max_y <= 1.0:
            min_x, max_x, min_y, max_y = 0.0, 1.0, 0.0, 1.0
            span_x, span_y = 1.0, 1.0

        pad_x, pad_top, pad_bottom = 10.0, 8.0, 22.0
        draw_w = max(10.0, w - 2 * pad_x)
        draw_h = max(10.0, h - pad_top - pad_bottom)
        scale_x = draw_w / (span_x if span_x > 1e-6 else 1.0)
        scale_y = draw_h / (span_y if span_y > 1e-6 else 1.0)

        self._ops.append("q 1.40 w 1 J 1 j 0.060 0.140 0.340 RG")
        for stroke in strokes:
            sx0 = x + pad_x + (stroke[0][0] - min_x) * scale_x
            sy0 = y + h - pad_top - (stroke[0][1] - min_y) * scale_y
            self._ops.append(f"{sx0:.2f} {sy0:.2f} m")
            if len(stroke) == 1:
                self._ops.append(f"{sx0 + 0.5:.2f} {sy0:.2f} l")
            else:
                for px, py in stroke[1:]:
                    sx = x + pad_x + (px - min_x) * scale_x
                    sy = y + h - pad_top - (py - min_y) * scale_y
                    self._ops.append(f"{sx:.2f} {sy:.2f} l")
            self._ops.append("S")
        self._ops.append("Q")

    def to_bytes(self) -> bytes:
        return "\n".join(self._ops).encode("ascii")


def _assemble_pdf14(stream_bytes: bytes) -> bytes:
    """Wrap a single A4 page content stream into a valid PDF 1.4 document with xref table."""
    objects: list[bytes] = [
        b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
        b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
        (
            b"3 0 obj\n<< /Type /Page /Parent 2 0 R "
            b"/MediaBox [0 0 595 842] "
            b"/Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> "
            b"/Contents 6 0 R >>\nendobj\n"
        ),
        b"4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n",
        b"5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\nendobj\n",
        (
            f"6 0 obj\n<< /Length {len(stream_bytes)} >>\nstream\n".encode("ascii")
            + stream_bytes
            + b"\nendstream\nendobj\n"
        ),
    ]

    buf = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets: list[int] = [0]
    for obj in objects:
        offsets.append(len(buf))
        buf.extend(obj)

    xref_pos = len(buf)
    buf.extend(f"xref\n0 {len(objects) + 1}\n".encode("ascii"))
    buf.extend(b"0000000000 65535 f \n")
    for off in offsets[1:]:
        buf.extend(f"{off:010d} 00000 n \n".encode("ascii"))

    buf.extend(
        (
            f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\n"
            f"startxref\n{xref_pos}\n%%EOF\n"
        ).encode("ascii")
    )
    return bytes(buf)


def generate_volleyball_pdf(payload: dict[str, Any]) -> bytes:
    """Generate a valid PDF 1.4 Volleyball match report with embedded vector signatures."""
    if not isinstance(payload, dict):
        raise ValueError("Volleyball report payload must be a JSON object")

    raw_ruleset = str(payload.get("ruleset") or "DVV").strip()
    ruleset = _RULESET_MAP.get(raw_ruleset.upper())
    if ruleset is None:
        raise ValueError(f"Unsupported ruleset '{raw_ruleset}'. Expected one of: {', '.join(VALID_RULESETS)}")

    team_a = str(payload.get("team_a") or "Team A").strip()[:48]
    team_b = str(payload.get("team_b") or "Team B").strip()[:48]
    match_id = str(payload.get("match_id") or "NEX-MATCH").strip()[:48]
    competition = str(payload.get("competition") or "NexScore Match").strip()[:64]
    venue = str(payload.get("venue") or "-").strip()[:64]
    referee = str(payload.get("referee") or "-").strip()[:48]
    match_date = str(payload.get("match_date") or dt.date.today().isoformat()).strip()[:32]
    notes = str(payload.get("notes") or "").strip()[:180]

    raw_sets = payload.get("sets") if isinstance(payload.get("sets"), list) else []
    sets: list[dict[str, Any]] = [s for s in raw_sets if isinstance(s, dict)][:5]
    sets_won_a = 0
    sets_won_b = 0
    total_pts_a = 0
    total_pts_b = 0
    for s in sets:
        sa = int(s.get("score_a") or 0)
        sb = int(s.get("score_b") or 0)
        total_pts_a += sa
        total_pts_b += sb
        if sa > sb:
            sets_won_a += 1
        elif sb > sa:
            sets_won_b += 1

    c = _Canvas()

    # Header banner
    c.rect(_MARGIN, _PAGE_H - 102, _CONTENT_W, 62, fill_rgb=(0.075, 0.165, 0.345))
    c.text(_MARGIN + 16, _PAGE_H - 64, "NEXSCORE VOLLEYBALL MATCH REPORT", size=15.0, bold=True, rgb=(1, 1, 1))
    c.text(
        _MARGIN + 16,
        _PAGE_H - 84,
        f"Ruleset: {ruleset}   |   Match ID: {match_id}   |   Date: {match_date}",
        size=9.5,
        rgb=(0.84, 0.90, 0.99),
    )

    # Metadata bar
    y = _PAGE_H - 146
    c.rect(_MARGIN, y, _CONTENT_W, 34, fill_rgb=(0.955, 0.968, 0.988), stroke_rgb=(0.82, 0.86, 0.92))
    c.text(_MARGIN + 10, y + 19, f"Competition: {competition}", size=8.5, bold=True)
    c.text(_MARGIN + 10, y + 7, f"Venue: {venue}", size=8.5)
    c.text(_MARGIN + 310, y + 19, f"Referee: {referee}", size=8.5, bold=True)
    c.text(_MARGIN + 310, y + 7, f"Format: {ruleset} Official Sheet", size=8.5)

    # Teams scoreboard panel
    y -= 86
    c.rect(_MARGIN, y, _CONTENT_W, 74, fill_rgb=(1, 1, 1), stroke_rgb=(0.74, 0.80, 0.88), line_width=1.0)
    c.text(_MARGIN + 18, y + 52, "TEAM A", size=8.0, bold=True, rgb=(0.35, 0.42, 0.54))
    c.text(_MARGIN + 18, y + 32, team_a, size=13.5, bold=True)
    c.text(_MARGIN + 18, y + 14, f"Total Points: {total_pts_a}", size=9.0, rgb=(0.30, 0.36, 0.46))

    c.rect(_PAGE_W / 2 - 54, y + 16, 108, 42, fill_rgb=(0.075, 0.165, 0.345))
    c.text(_PAGE_W / 2 - 30, y + 30, f"{sets_won_a}  :  {sets_won_b}", size=18.0, bold=True, rgb=(1, 1, 1))
    c.text(_PAGE_W / 2 - 14, y + 20, "SETS", size=7.0, rgb=(0.82, 0.88, 0.98))

    c.text(_MARGIN + _CONTENT_W - 180, y + 52, "TEAM B", size=8.0, bold=True, rgb=(0.35, 0.42, 0.54))
    c.text(_MARGIN + _CONTENT_W - 180, y + 32, team_b, size=13.5, bold=True)
    c.text(_MARGIN + _CONTENT_W - 180, y + 14, f"Total Points: {total_pts_b}", size=9.0, rgb=(0.30, 0.36, 0.46))

    # Set scores table
    y -= 32
    c.text(_MARGIN, y, "SET SCORES", size=10.5, bold=True, rgb=(0.075, 0.165, 0.345))
    y -= 24
    col_x = [_MARGIN + 8, _MARGIN + 64, _MARGIN + 144, _MARGIN + 224, _MARGIN + 314, _MARGIN + 404]
    c.rect(_MARGIN, y, _CONTENT_W, 20, fill_rgb=(0.89, 0.92, 0.97), stroke_rgb=(0.76, 0.81, 0.89))
    for cx, header in zip(col_x, ("Set", "Team A", "Team B", "Timeouts A/B", "Duration", "Winner")):
        c.text(cx, y + 6, header, size=8.5, bold=True)

    if not sets:
        y -= 22
        c.rect(_MARGIN, y, _CONTENT_W, 22, fill_rgb=(1, 1, 1), stroke_rgb=(0.84, 0.87, 0.92))
        c.text(_MARGIN + 10, y + 7, "No sets recorded.", size=8.5, rgb=(0.45, 0.50, 0.58))
    else:
        for idx, s in enumerate(sets, start=1):
            y -= 22
            bg = (0.985, 0.99, 1.0) if idx % 2 == 0 else (1, 1, 1)
            c.rect(_MARGIN, y, _CONTENT_W, 22, fill_rgb=bg, stroke_rgb=(0.84, 0.87, 0.92))
            sa = int(s.get("score_a") or 0)
            sb = int(s.get("score_b") or 0)
            to_a = int(s.get("timeouts_a") or 0)
            to_b = int(s.get("timeouts_b") or 0)
            dur = f"{int(s['duration_minutes'])} min" if s.get("duration_minutes") is not None else "-"
            winner = team_a if sa > sb else (team_b if sb > sa else "Draw")
            row_vals = (f"Set {s.get('set_number', idx)}", str(sa), str(sb), f"{to_a} / {to_b}", dur, winner[:20])
            for cx, val in zip(col_x, row_vals):
                c.text(cx, y + 7, val, size=8.5)

    # Timeout & serve summary
    y -= 34
    c.text(_MARGIN, y, "TIMEOUT & SERVE SUMMARY", size=10.5, bold=True, rgb=(0.075, 0.165, 0.345))
    y -= 56
    c.rect(_MARGIN, y, _CONTENT_W, 48, fill_rgb=(0.975, 0.982, 0.995), stroke_rgb=(0.80, 0.85, 0.91))
    summary = payload.get("summary") if isinstance(payload.get("summary"), dict) else {}
    timeouts_a = int(summary.get("timeouts_a", sum(int(s.get("timeouts_a") or 0) for s in sets)))
    timeouts_b = int(summary.get("timeouts_b", sum(int(s.get("timeouts_b") or 0) for s in sets)))
    serves_a = int(summary.get("serves_a") or 0)
    serves_b = int(summary.get("serves_b") or 0)
    first_server = str(summary.get("first_server") or team_a)[:28]
    duration_total = int(
        summary.get("duration_minutes", sum(int(s.get("duration_minutes") or 0) for s in sets))
    )
    c.text(_MARGIN + 12, y + 30, f"Timeouts Taken:  {team_a}: {timeouts_a}   |   {team_b}: {timeouts_b}", size=8.8)
    c.text(_MARGIN + 12, y + 14, f"Serves Logged:   {team_a}: {serves_a}   |   {team_b}: {serves_b}", size=8.8)
    c.text(_MARGIN + 310, y + 30, f"First Server: {first_server}", size=8.8)
    c.text(_MARGIN + 310, y + 14, f"Total Duration: {duration_total} min", size=8.8)

    if notes:
        y -= 28
        c.text(_MARGIN, y + 8, f"Notes: {notes}", size=8.2, rgb=(0.28, 0.34, 0.42))

    # Signature boxes (vector strokes)
    sig_y = 88.0
    sig_h = 84.0
    gap = 12.0
    box_w = (_CONTENT_W - 2 * gap) / 3.0
    c.text(_MARGIN, sig_y + sig_h + 10, "OFFICIAL SIGNATURES", size=10.5, bold=True, rgb=(0.075, 0.165, 0.345))

    signatures = payload.get("signatures") if isinstance(payload.get("signatures"), dict) else {}
    cap_a = signatures.get("captain_a") if "captain_a" in signatures else payload.get("captain_a_signature")
    cap_b = signatures.get("captain_b") if "captain_b" in signatures else payload.get("captain_b_signature")
    ref_sig = signatures.get("referee") if "referee" in signatures else payload.get("referee_signature")

    c.signature_box(_MARGIN, sig_y, box_w, sig_h, f"Captain A ({team_a[:18]})", cap_a)
    c.signature_box(_MARGIN + box_w + gap, sig_y, box_w, sig_h, f"Captain B ({team_b[:18]})", cap_b)
    c.signature_box(_MARGIN + 2 * (box_w + gap), sig_y, box_w, sig_h, f"Referee ({referee[:18]})", ref_sig)

    # Footer
    c.line(_MARGIN, 52, _PAGE_W - _MARGIN, 52, rgb=(0.82, 0.86, 0.92), line_width=0.6)
    ts = dt.datetime.now(tz=dt.timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    c.text(_MARGIN, 38, f"Generated by NexScore Hub (PDF 1.4) at {ts}", size=7.8, rgb=(0.42, 0.47, 0.56))
    c.text(_PAGE_W - _MARGIN - 92, 38, f"Ruleset: {ruleset}", size=7.8, rgb=(0.42, 0.47, 0.56))

    return _assemble_pdf14(c.to_bytes())
