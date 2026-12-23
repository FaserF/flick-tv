"""Intelligent multi-tier notification filtering for Hermes Hub.

Suppresses silent system noise, background jobs, TCL TV system services, and ongoing service alerts.
Zero subprocess overhead, fast pure-Python pattern matching with language-independent heuristics.
"""

from __future__ import annotations

import re
from typing import Any

# Background packages completely excluded from notification mirroring & dispatch
EXCLUDED_PACKAGES: set[str] = {
    # Android System & OS background daemons
    "android",
    "com.android.systemui",
    "com.google.android.googlequicksearchbox",
    "com.google.android.deskclock",
    "com.android.vending",
    "com.google.android.gms",
    "com.google.android.tv.remote.service",
    "com.google.android.apps.safetyhub",
    "com.google.android.permissioncontroller",
    "com.google.android.odad",
    "com.google.android.apps.wellbeing",
    "com.google.android.feedback",
    "com.google.android.setupwizard",
    "com.android.providers.downloads",
    # TCL Android TV system apps & background services
    "com.tcl.ttvs",
    "com.tcl.miracast",
    "com.tcl.versionUpdateApp",
    "com.tcl.versionupdateapp",
    "com.tcl.tv",
    "com.tcl.android.launcher",
    "com.tcl.MultiScreenInteraction_TV",
    "com.tcl.guard",
    "com.tcl.usercenter",
    "com.tcl.audiostyle",
    "com.tcl.settings",
    "com.tcl.browser",
    "com.tcl.waterfall",
    "com.tcl.partnercustomizer",
    # Music / media background playback controllers (media info handled via dedicated media_sync)
    "com.spotify.music",
    "com.google.android.apps.youtube.music",
    # Messaging backup/sync tasks
    "com.whatsapp.w4b.backup",
    # Excluded social networks (privacy/noise policy)
    "org.telegram.messenger",
    "org.telegram.messenger.web",
    "org.telegram.plus",
    "com.snapchat.android",
    "com.instagram.android",
    "com.facebook.orca",
    "com.kevinforeman.nzb360",
    "app.lunasea.lunasea",
}

# Regex patterns matching background daemon states, syncs, media playback notifications, and stop prompts
BACKGROUND_PATTERNS: tuple[re.Pattern[str], ...] = (
    # Running background services
    re.compile(r"\b(?:is running|running in background|service is running)\b", re.IGNORECASE),
    re.compile(r"\b(?:läuft im hintergrund|wird im hintergrund ausgeführt|service läuft)\b", re.IGNORECASE),
    # Action prompts for background services
    re.compile(
        r"\b(?:tap for more information|tap to stop|tap for settings|tippen sie hier|zum beenden tippen)\b",
        re.IGNORECASE,
    ),
    # Silent sync / polling status
    re.compile(r"\b(?:syncing new mail|syncing\.\.\.|synchronisiere|wird synchronisiert)\b", re.IGNORECASE),
    re.compile(r"\b(?:suche nach neuen nachrichten|überprüfung auf neue nachrichten)\b", re.IGNORECASE),
    # Media player background persistence
    re.compile(r"\b(?:a site is playing media|titel wird abgespielt|wiedergabe läuft)\b", re.IGNORECASE),
    # Battery / USB status
    re.compile(r"\b(?:usb-debugging|wird über usb geladen|system update is running)\b", re.IGNORECASE),
)

# Generic summary counter with empty text, e.g. "36 new messages", "8 neue Nachrichten"
GENERIC_SUMMARY_RE = re.compile(r"^\d+\s+(?:new\s+messages?|neue\s+nachrichten?)\b", re.IGNORECASE)


def is_notification_allowed(payload: dict[str, Any]) -> tuple[bool, str]:
    """Check if notification should be processed and dispatched.

    Returns:
        (True, "ok") if allowed.
        (False, reason) if suppressed.
    """
    pkg = str(payload.get("package") or payload.get("package_name") or "").strip().lower()
    title = str(payload.get("title") or "").strip()
    text = str(payload.get("text") or payload.get("body") or "").strip()
    category = str(payload.get("category") or "").strip().lower()

    # 1. Calls and urgent alerts always pass immediately
    if category in ("incoming_call", "call", "urgent", "approval", "security"):
        return True, "urgent_bypass"

    is_call_content = any(
        kw in f"{title} {text}".lower() for kw in ("anruf", "calling", "call", "eingehend", "incoming")
    ) and any(p in pkg for p in ("whatsapp", "telegram", "signal", "teams", "skype"))
    if is_call_content:
        return True, "voip_call_bypass"

    # 2. Package exclusion list
    if pkg in EXCLUDED_PACKAGES:
        return False, f"excluded_package:{pkg}"

    for exc_pkg in EXCLUDED_PACKAGES:
        if exc_pkg.endswith("*") and pkg.startswith(exc_pkg[:-1]):
            return False, f"wildcard_package:{pkg}"

    # 3. Empty content check
    if not title and not text:
        return False, "empty_content"

    # 4. Summary-only notifications with no body text (e.g. "36 new messages")
    if not text and GENERIC_SUMMARY_RE.match(title):
        return False, "generic_summary_empty_body"

    # 5. Background jobs and daemon prompts in title or text
    content = f"{title} {text}"
    for pat in BACKGROUND_PATTERNS:
        if pat.search(content):
            return False, f"background_pattern:{pat.pattern}"

    # 6. Silent / ongoing flags if provided
    is_ongoing = bool(payload.get("is_ongoing") or payload.get("ongoing"))
    if is_ongoing:
        return False, "ongoing_service_notification"

    return True, "ok"
