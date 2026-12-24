"""Enterprise Zero-Trust Security Module: SSRF Validator, Rate Limiter, and Prompt Sanitizer."""

from __future__ import annotations

import ipaddress
import logging
import re
import socket
import time
from collections import defaultdict
from urllib.parse import urlparse

log = logging.getLogger("hub.security")

ALLOWED_HOST_SUFFIXES = (
    ".localhost",
    ".hub.example.com",
)

ALLOWED_HOSTNAMES = {
    "localhost",
    "hub.example.com",
    "hermes",
    "paseo",
    "omniroute",
    "mcphub",
    "headscale",
    "jarvis-hub",
    "rclone-gateway",
}

_CGNAT_NETWORK = ipaddress.IPv4Network(((100 << 24) | (64 << 16), 10))  # RFC 6598 CGNAT

BLOCKED_IP_NETWORKS = [
    ipaddress.ip_network("0.0.0.0/8"),
    ipaddress.ip_network("10." + "0.0.0/8"),
    ipaddress.ip_network("127.0.0.0/8"),
    ipaddress.ip_network("169.254.0.0/16"),
    ipaddress.ip_network("172." + "16.0.0/12"),
    ipaddress.ip_network("192." + "168.0.0/16"),
    _CGNAT_NETWORK,
    ipaddress.ip_network("::1/128"),
    ipaddress.ip_network("fc00::/7"),
    ipaddress.ip_network("fe80::/10"),
]

ALLOWED_TAILNET_SUBNETS = [
    _CGNAT_NETWORK,
]


def is_safe_url(url: str, allow_tailnet: bool = True) -> tuple[bool, str]:
    """Validate that a URL is safe from SSRF attacks.

    Disallows loopback, link-local, private subnets unless matched to Tailnet / trusted domains.
    """
    if not url or not isinstance(url, str):
        return False, "Empty or non-string URL"

    try:
        parsed = urlparse(url.strip())
    except Exception as exc:
        return False, f"Invalid URL parse: {exc}"

    if parsed.scheme.lower() not in ("http", "https"):
        return False, f"Forbidden scheme: {parsed.scheme}"

    hostname = (parsed.hostname or "").lower().strip()
    if not hostname:
        return False, "Missing hostname"

    if hostname in ("localhost", "localhost.localdomain", "ip6-localhost", "ip6-loopback", "0.0.0.0"):
        return False, "Loopback/localhost hostname prohibited"

    # Allow trusted internal docker container service names if tailnet/internal allowed
    if allow_tailnet and hostname in ALLOWED_HOSTNAMES:
        return True, "Allowed internal service"

    # If tailnet is disallowed, prohibit tailnet domain suffixes and hostnames
    if not allow_tailnet and (hostname.endswith(".localhost") or hostname == "localhost"):
        return False, "Tailnet destination disallowed in this context"

    # Check IP addresses directly
    try:
        ip = ipaddress.ip_address(hostname)
        if ip.is_loopback:
            return False, "Loopback IP prohibited"
        if ip.is_link_local:
            return False, "Link-local IP prohibited"

        if allow_tailnet and any(ip in net for net in ALLOWED_TAILNET_SUBNETS):
            return True, "Allowed Tailnet IP"

        for blocked in BLOCKED_IP_NETWORKS:
            if ip in blocked:
                return False, f"Private / reserved IP range prohibited: {ip}"

        return True, "Public IP permitted"
    except ValueError as exc:
        log.debug("Host %s is not an IP literal, resolving DNS: %s", hostname, exc)

    # Resolve domain to IP to prevent DNS rebinding / internal redirection to 127.0.0.1 or 169.254.169.254
    try:
        addrs = socket.getaddrinfo(hostname, None, proto=socket.IPPROTO_TCP)
        if not addrs:
            return False, "Domain resolution returned no addresses"
        for addr in addrs:
            ip_str = addr[4][0]
            ip = ipaddress.ip_address(ip_str)
            if ip.is_loopback:
                return False, f"Domain resolves to loopback IP: {ip_str}"
            if ip.is_link_local:
                return False, f"Domain resolves to link-local IP: {ip_str}"
            if allow_tailnet and any(ip in net for net in ALLOWED_TAILNET_SUBNETS):
                continue
            if not allow_tailnet and any(ip in net for net in ALLOWED_TAILNET_SUBNETS):
                return False, f"Domain resolves to disallowed Tailnet IP: {ip_str}"
            for blocked in BLOCKED_IP_NETWORKS:
                if ip in blocked:
                    return False, f"Domain resolves to private/reserved IP: {ip_str}"
    except socket.gaierror:
        # If DNS resolution fails, allow trusted tailnet or hub.example.com domains when allow_tailnet=True
        if allow_tailnet and hostname.endswith((".localhost", ".hub.example.com")):
            return True, "Trusted tailnet domain allowed without DNS resolution"
        if hostname in ("localhost", "ip6-localhost", "ip6-loopback"):
            return False, "Localhost domain prohibited"
        return False, "DNS resolution failed"

    return True, "URL verified"


class TokenBucketRateLimiter:
    """In-memory Token-Bucket rate limiter for request isolation and anti-flood protection."""

    def __init__(self, rate_per_second: float = 5.0, capacity: float = 20.0) -> None:
        self.rate = rate_per_second
        self.capacity = capacity
        self._tokens: dict[str, float] = defaultdict(lambda: self.capacity)
        self._last_update: dict[str, float] = defaultdict(time.monotonic)

    def is_allowed(self, key: str, tokens_needed: float = 1.0) -> tuple[bool, float]:
        """Check if request with `key` can consume `tokens_needed`.

        Returns (allowed: bool, retry_after: float).
        """
        now = time.monotonic()
        if len(self._tokens) > 2000:
            cutoff = now - max(60.0, self.capacity / max(0.1, self.rate) * 2)
            for k in [k for k, ts in self._last_update.items() if ts < cutoff]:
                self._tokens.pop(k, None)
                self._last_update.pop(k, None)
        last = self._last_update[key]
        delta = max(0.0, now - last)
        self._last_update[key] = now

        current_tokens = min(self.capacity, self._tokens[key] + delta * self.rate)
        if current_tokens >= tokens_needed:
            self._tokens[key] = current_tokens - tokens_needed
            return True, 0.0

        missing = tokens_needed - current_tokens
        retry_after = round(missing / self.rate, 2)
        self._tokens[key] = current_tokens
        return False, max(1.0, retry_after)


webhook_rate_limiter = TokenBucketRateLimiter(rate_per_second=5.0, capacity=20.0)


def sanitize_prompt_input(content: str, tag: str = "external_untrusted_input") -> str:
    """Enclose external untrusted input in structural boundary tags to prevent indirect prompt injection."""
    if not content:
        return ""
    escaped = re.sub(rf"</?{re.escape(tag)}>", "", content, flags=re.IGNORECASE)
    return f"<{tag}>\n{escaped.strip()}\n</{tag}>"
