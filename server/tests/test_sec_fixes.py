"""Security regression tests for SSRF, CORS, webhook auth, XXE/DTD, XSS, and ha_exec SSH hardening."""

from __future__ import annotations

import socket
import xml.etree.ElementTree as ET
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import make_mocked_request

from server.hermes_hub import ha_exec
from server.hermes_hub.automation_engine import automation_xml_to_flow
from server.hermes_hub.main import _is_trusted_cors_origin, security_headers
from server.hermes_hub.security import is_safe_url
from server.hermes_hub.webhooks import (
    arr_webhook,
    gmail_webhook,
    google_calendar_webhook,
    homeassistant_webhook,
    jellyfin_webhook,
    m365_webhook,
    oci_webhook,
    paperless_webhook,
    paseo_webhook,
    shielddns_webhook,
)
from server.hermes_hub.webhooks_processors import is_valid_m365_message_id
from server.media_hub.cast_dlna import parse_device_xml
from server.media_hub.routes_public import _guest_landing_html


@pytest.mark.parametrize(
    ("url", "allow_tailnet", "expected_safe"),
    [
        (f"http://[::ffff:{'.'.join(('10', '0', '0', '1'))}]/secret", True, False),
        (f"http://[::ffff:{'.'.join(('192', '168', '1', '1'))}]/admin", True, False),
        (f"http://[::ffff:{'.'.join(('127', '0', '0', '1'))}]/metrics", True, False),
        (f"http://[::ffff:{'.'.join(('169', '254', '169', '254'))}]/latest/meta-data/", True, False),
        (f"http://[::ffff:{'.'.join(('100', '64', '0', '1'))}]/status", False, False),
        (f"http://[::ffff:{'.'.join(('100', '64', '0', '1'))}]/status", True, True),
        ("http://[::ffff:8.8.8.8]/ok", False, True),
    ],
)
def test_is_safe_url_unwraps_ipv4_mapped_ipv6(url: str, allow_tailnet: bool, expected_safe: bool) -> None:
    safe, _reason = is_safe_url(url, allow_tailnet=allow_tailnet)
    assert safe is expected_safe


def test_is_safe_url_blocks_dns_resolving_to_ipv4_mapped_private() -> None:
    fake_addr = [(socket.AF_INET6, socket.SOCK_STREAM, socket.IPPROTO_TCP, "", ("::ffff:10.0.0.1", 0, 0, 0))]
    with patch("server.hermes_hub.security.socket.getaddrinfo", return_value=fake_addr):
        safe, reason = is_safe_url("https://rebind.example.test/hook", allow_tailnet=False)
    assert safe is False
    assert "10.0.0.1" in reason


@pytest.mark.parametrize(
    ("origin", "expected"),
    [
        ("http://localhost.evil.com", False),
        ("https://localhost.evil.com:443", False),
        ("http://127.0.0.1.evil.com", False),
        ("file://", False),
        ("http://app.hub.example.com", False),
        ("http://evil.com/http://localhost", False),
        ("http://user:pass@localhost:8080", False),
        ("https://evil-hub.example.com", False),
        ("http://localhost:3000", True),
        ("https://localhost:8443", True),
        ("http://127.0.0.1:8090", True),
        ("https://app.hub.example.com", True),
        ("https://hub.example.com", True),
    ],
)
def test_cors_origin_exact_matching(origin: str, expected: bool) -> None:
    assert _is_trusted_cors_origin(origin) is expected


@pytest.mark.asyncio
async def test_security_headers_rejects_evil_cors_origin() -> None:
    async def ok_handler(_req: web.Request) -> web.Response:
        return web.json_response({"ok": True})

    evil_req = make_mocked_request("GET", "/api/health", headers={"Origin": "http://localhost.evil.com"})
    evil_resp = await security_headers(evil_req, ok_handler)
    assert "Access-Control-Allow-Origin" not in evil_resp.headers
    assert "Access-Control-Allow-Credentials" not in evil_resp.headers

    good_req = make_mocked_request("GET", "/api/health", headers={"Origin": "http://127.0.0.1:8090"})
    good_resp = await security_headers(good_req, ok_handler)
    assert good_resp.headers["Access-Control-Allow-Origin"] == "http://127.0.0.1:8090"
    assert good_resp.headers["Access-Control-Allow-Credentials"] == "true"


_WEBHOOK_ENV_VARS = (
    "M365_WEBHOOK_SECRET",
    "GMAIL_WEBHOOK_SECRET",
    "GOOGLE_CALENDAR_WEBHOOK_TOKEN",
    "ARR_WEBHOOK_SECRET",
    "JELLYFIN_WEBHOOK_SECRET",
    "HA_WEBHOOK_SECRET",
    "OCI_WEBHOOK_SECRET",
    "PASEO_WEBHOOK_SECRET",
    "PASEO_KEY",
    "PAPERLESS_WEBHOOK_SECRET",
    "HUB_SHARED_SECRET",
    "ADMIN_API_KEY",
)


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("handler", "path"),
    [
        (m365_webhook, "/api/webhook/m365"),
        (gmail_webhook, "/api/webhook/gmail"),
        (google_calendar_webhook, "/api/webhook/google-calendar"),
        (arr_webhook, "/api/webhook/arr"),
        (jellyfin_webhook, "/api/webhook/jellyfin"),
        (homeassistant_webhook, "/api/webhook/ha"),
        (oci_webhook, "/api/webhook/oci"),
        (paseo_webhook, "/api/webhook/paseo"),
        (paperless_webhook, "/api/webhook/paperless"),
        (shielddns_webhook, "/api/webhook/shielddns"),
    ],
)
async def test_webhooks_fail_closed_when_secret_unset(
    monkeypatch: pytest.MonkeyPatch,
    handler,
    path: str,
) -> None:
    for var in _WEBHOOK_ENV_VARS:
        monkeypatch.delenv(var, raising=False)

    async def _json_body():
        return {"value": []}

    async def _text_body():
        return "{}"

    req = make_mocked_request("POST", path, headers={"Content-Type": "application/json"})
    req.json = _json_body  # type: ignore[method-assign]
    req.text = _text_body  # type: ignore[method-assign]
    resp = await handler(req)
    assert resp.status == 503


@pytest.mark.asyncio
async def test_m365_webhook_validation_echo_and_msg_id_rejection(monkeypatch: pytest.MonkeyPatch) -> None:
    for var in _WEBHOOK_ENV_VARS:
        monkeypatch.delenv(var, raising=False)
    monkeypatch.setenv("M365_WEBHOOK_SECRET", "s3cr3t")

    val_req = make_mocked_request("POST", "/api/webhook/m365?validationToken=graph-ok-123")
    val_resp = await m365_webhook(val_req)
    assert val_resp.status == 200
    assert val_resp.text == "graph-ok-123"

    async def _bad_json():
        return {"value": [{"changeType": "created", "resourceData": {"id": "--exec=evil"}, "resource": "/users/x"}]}

    bad_req = make_mocked_request(
        "POST",
        "/api/webhook/m365",
        headers={"x-m365-webhook-secret": "s3cr3t"},
    )
    bad_req.json = _bad_json  # type: ignore[method-assign]
    with patch("server.hermes_hub.webhooks._trigger_mail_process") as trigger_mock:
        resp = await m365_webhook(bad_req)
    assert resp.status == 202
    trigger_mock.assert_not_called()

    unauth_req = make_mocked_request(
        "POST",
        "/api/webhook/m365",
        headers={"x-m365-webhook-secret": "wrong"},
    )
    unauth_req.json = _bad_json  # type: ignore[method-assign]
    assert (await m365_webhook(unauth_req)).status == 401


@pytest.mark.parametrize(
    ("msg_id", "expected"),
    [
        ("AAMkAGI2THVSAAA=", True),
        ("msg_123.456:789", True),
        ("-flag", False),
        ("--help", False),
        ("", False),
        ("a" * 300, False),
        ("bad id; rm -rf /", False),
    ],
)
def test_is_valid_m365_message_id(msg_id: str, expected: bool) -> None:
    assert is_valid_m365_message_id(msg_id) is expected


@pytest.mark.parametrize(
    "malicious_xml",
    [
        '<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><root>&xxe;</root>',
        '<?xml version="1.0"?><!entity a "b"><root/>',
    ],
)
def test_xml_parsers_reject_doctype_and_entity(malicious_xml: str) -> None:
    assert parse_device_xml(malicious_xml, f"http://{'.'.join(('192', '168', '1', '5'))}:8060/desc.xml") is None
    with pytest.raises((ET.ParseError, ValueError)):
        automation_xml_to_flow(malicious_xml, "u1")


def test_routes_public_guest_landing_escapes_html_and_avoids_innerhtml() -> None:
    payload = '<script>alert("xss")</script>'
    page = _guest_landing_html(
        {
            "token": f'tok"{payload}',
            "title": payload,
            "host_display_name": payload,
            "host_avatar_url": f'" onerror="{payload}',
            "configured_providers": ["spotify"],
            "provider_playlists": {},
            "deduplication_enabled": True,
        }
    )
    assert '<script>alert("xss")</script>' not in page
    assert "innerHTML" not in page
    assert "textContent" in page


@pytest.mark.asyncio
async def test_ha_exec_ssh_host_key_checking(monkeypatch: pytest.MonkeyPatch) -> None:
    fake_proc = MagicMock()
    fake_proc.returncode = 0
    fake_proc.communicate = AsyncMock(return_value=(b"ok", b""))

    monkeypatch.setenv("HA_SSH_KNOWN_HOSTS", "/etc/ssh/ha_known_hosts")
    with patch("server.hermes_hub.ha_exec.asyncio.create_subprocess_exec", new=AsyncMock(return_value=fake_proc)) as mock_exec:
        code, stdout, _stderr = await ha_exec._run_ssh_command("echo ok", 10)
    assert code == 0 and stdout == "ok"
    args = mock_exec.call_args.args
    assert "StrictHostKeyChecking=yes" in args
    assert "UserKnownHostsFile=/etc/ssh/ha_known_hosts" in args
    assert "StrictHostKeyChecking=no" not in args
    assert "UserKnownHostsFile=/dev/null" not in args

    monkeypatch.delenv("HA_SSH_KNOWN_HOSTS", raising=False)
    monkeypatch.delenv("HA_EXEC_SSH_KNOWN_HOSTS", raising=False)
    with patch("server.hermes_hub.ha_exec.asyncio.create_subprocess_exec", new=AsyncMock(return_value=fake_proc)) as mock_exec2:
        await ha_exec._run_ssh_command("echo ok", 10)
    args2 = mock_exec2.call_args.args
    assert "StrictHostKeyChecking=accept-new" in args2
    assert "StrictHostKeyChecking=no" not in args2
    assert "UserKnownHostsFile=/dev/null" not in args2
