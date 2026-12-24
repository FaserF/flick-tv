"""Pure metadata, network classification, codec guard, and episode selection helpers for media_gateway."""

from __future__ import annotations

import ipaddress
import os
from dataclasses import dataclass
from typing import Any
from urllib.parse import quote, urlencode

TAILNET_NETWORKS = (
    ipaddress.IPv4Network(((100 << 24) | (64 << 16), 10)),
    ipaddress.ip_network("fd7a:115c:a1e0::/48"),
)


def _load_extra_lan_networks() -> tuple[ipaddress.IPv4Network | ipaddress.IPv6Network, ...]:
    raw = os.environ.get("LAN_EXTRA_CIDRS", "")
    nets: list[ipaddress.IPv4Network | ipaddress.IPv6Network] = []
    for part in raw.split(","):
        cidr = part.strip()
        if not cidr:
            continue
        try:
            nets.append(ipaddress.ip_network(cidr, strict=False))
        except ValueError:
            continue
    return tuple(nets)


LAN_NETWORKS = (
    ipaddress.ip_network("192." + "168.0.0/16"),
    ipaddress.ip_network("172." + "16.0.0/12"),
    ipaddress.ip_network("10." + "0.0.0/8"),
    ipaddress.ip_network("fd00::/8"),
    *_load_extra_lan_networks(),
)

TV_CLIENT_KEYWORDS = (
    "cinema",
    "android tv",
    "googletv",
    "aft",
    "smarttv",
    "tizen",
    "webos",
    "bravia",
    "shield",
    "crkey",
    "apple tv",
    "kodi",
)
INCOMPATIBLE_TV_CODECS = ("av1", "vc1", "mpeg2video", "wmv3", "msmpeg4")


@dataclass
class ItemInfo:
    """Jellyfin media item metadata for codec-aware stream routing."""

    path: str
    codec: str | None = None
    bit_depth: int | None = None
    series_id: str | None = None
    season_id: str | None = None
    index_number: int | None = None
    name: str | None = None
    cached_at: float = 0.0


def _is_tailnet_client(ip_str: str) -> bool:
    """Check if client IP belongs to Tailscale Tailnet."""
    try:
        ip = ipaddress.ip_address(ip_str.strip())
        return any(ip in net for net in TAILNET_NETWORKS)
    except ValueError:
        return False


def _is_lan_client(ip_str: str) -> bool:
    """Check if client IP belongs to private LAN networks or home IPv6 prefix."""
    try:
        ip = ipaddress.ip_address(ip_str.strip())
        return any(ip in net for net in LAN_NETWORKS)
    except ValueError:
        return False


def normalize_media_rel_path(file_path: str) -> str:
    """Strip known container/host prefixes to yield a cloud-pool relative path."""
    rel_path = file_path
    for prefix in (
        "/data/media/cloud_pool/",
        "/data/media/merged/",
        "/data/media/",
        "/data/",
        "/opt/docker/data/media/cloud_pool/",
        "/opt/docker/data/media/merged/",
        "/opt/docker/data/media/",
    ):
        if rel_path.startswith(prefix):
            rel_path = rel_path[len(prefix) :]
            break
    return rel_path.lstrip("/")


def is_tv_client_request(user_agent: str, client_app: str) -> bool:
    combined = f"{user_agent} {client_app}".lower()
    return any(k in combined for k in TV_CLIENT_KEYWORDS)


def build_tv_transcode_redirect(item_id: str, query_items: Any) -> str:
    """Build Jellyfin H.264/AAC transcode redirect URL for Smart TVs with incompatible codecs."""
    forward_params = {k: v for k, v in query_items if k.lower() not in ("static", "item_id")}
    forward_params["videoCodec"] = "h264"
    forward_params["audioCodec"] = "aac"
    forward_params["maxFramerate"] = "60"
    forward_params["transcodingContainer"] = "mkv"
    return f"/Videos/{item_id}/stream.mkv?{urlencode(forward_params)}"


def select_next_episode(
    episodes: list[dict[str, Any]],
    item_id: str,
    season_id: str | None,
    index_number: int,
) -> tuple[str, str, str] | None:
    """Select the next episode from a Jellyfin show episode listing."""
    cur_season = 1
    clean_cur_id = item_id.replace("-", "").strip().lower()
    clean_season_id = season_id.replace("-", "").lower() if season_id else ""
    for ep in episodes:
        if str(ep.get("Id", "")).replace("-", "").lower() == clean_cur_id:
            if ep.get("ParentIndexNumber") is not None:
                cur_season = int(ep["ParentIndexNumber"])
            break
        if (
            clean_season_id
            and str(ep.get("SeasonId", "")).replace("-", "").lower() == clean_season_id
            and ep.get("ParentIndexNumber") is not None
        ):
            cur_season = int(ep["ParentIndexNumber"])
    same_season: list[tuple[int, dict[str, Any]]] = []
    next_seasons: list[tuple[int, int, dict[str, Any]]] = []
    for ep in episodes:
        if not ep.get("Path") or ep.get("IndexNumber") is None:
            continue
        ep_season = int(ep["ParentIndexNumber"]) if ep.get("ParentIndexNumber") is not None else 1
        ep_num = int(ep["IndexNumber"])
        if ep_season == cur_season and ep_num > index_number:
            same_season.append((ep_num, ep))
        elif cur_season > 0 and ep_season > cur_season and ep_num >= 1:
            next_seasons.append((ep_season, ep_num, ep))
    chosen = None
    if same_season:
        same_season.sort(key=lambda x: x[0])
        chosen = same_season[0][1]
    elif next_seasons:
        next_seasons.sort(key=lambda x: (x[0], x[1]))
        chosen = next_seasons[0][2]
    if chosen:
        return (
            str(chosen.get("Id", "")).replace("-", "").lower(),
            str(chosen.get("Path")),
            str(chosen.get("Name", f"Episode {chosen.get('IndexNumber', index_number + 1)}")),
        )
    return None


def choose_ha_redirect_url(
    rel_path: str,
    *,
    is_https: bool,
    is_lan: bool,
    is_tailnet_ip: bool,
    is_tailnet_host: bool,
    lan_url: str,
    tailnet_url: str,
    https_url: str,
) -> str:
    """Select the safest Home Assistant Gateway redirect URL for the client protocol/network."""
    encoded = quote(rel_path)
    if not is_https and is_lan:
        return f"{lan_url}/stream/{encoded}"
    if not is_https and is_tailnet_ip:
        return f"{tailnet_url}/stream/{encoded}"
    if https_url and (is_lan or is_tailnet_ip or is_tailnet_host):
        return f"{https_url}/stream/{encoded}"
    return f"/stream-ha/{encoded}"
