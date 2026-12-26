# SPDX-License-Identifier: GPL-3.0-only
"""Sub-router for SwitchCraft Graph (Intune/Entra/Exchange) and CRUD endpoints."""

from __future__ import annotations

import json
import tempfile
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import (
    get_max_upload_bytes,
    is_switchcraft_enabled,
    load_packaging_core,
)
from .graph_ops import get_exchange_client, get_intune_client, resolve_graph_token
from .ops import resolve_artifact_path, save_upload_limited
from .routes_relay import register_windows_relay_routes
from .storage import SwitchCraftStore
from .windows_relay import WindowsAgentRegistry


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "switchcraft_disabled",
            "message": "SwitchCraft is disabled. Set SWITCHCRAFT_ENABLED=true to enable.",
        },
    )


def register_graph_crud_and_relay_routes(
    router: APIRouter,
    state: Any,
    store: SwitchCraftStore,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
) -> None:
    """Attach Intune/Entra/Exchange, History/Library/Stacks CRUD, and Windows relay endpoints."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    # --- Microsoft Graph: Intune Apps ---

    @router.get("/intune/apps", dependencies=auth_deps)
    async def list_intune_apps(request: Request, filter_query: str | None = None) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            apps = client.list_apps(token, filter_query=filter_query)
            return {"ok": True, "apps": apps}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.post("/intune/apps", dependencies=auth_deps)
    async def create_intune_app(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        action = str(body.get("action") or "list").strip().lower()
        try:
            if action == "assign":
                res = client.assign_to_group(
                    token, str(body["app_id"]), str(body["group_id"]), intent=str(body.get("intent") or "required"),
                )
                return {"ok": True, "assignment": res}
            if action == "search_store":
                return {"ok": True, "apps": client.search_store_apps(token, str(body.get("query") or ""))}
            return {"ok": True, "apps": client.list_apps(token, filter_query=body.get("filter_query"))}
        except KeyError as exc:
            return JSONResponse({"error": "missing_field", "message": f"Missing {exc}"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.post("/intune/apps/upload", dependencies=auth_deps)
    async def upload_intune_app(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        content_type = request.headers.get("content-type", "").lower()
        client = get_intune_client(state)
        if "multipart/form-data" in content_type:
            form = await request.form()
            token_hint = str(form.get("token") or request.headers.get("X-Graph-Token") or "")
            raw_info = str(form.get("app_info") or "{}")
            try:
                app_info = json.loads(raw_info) if raw_info.strip() else {}
            except ValueError:
                return JSONResponse({"error": "invalid_app_info"}, status_code=400)
            upload = form.get("file")
            if upload is None or not hasattr(upload, "read"):
                return JSONResponse({"error": "missing_file"}, status_code=400)
            token, err = resolve_graph_token({"token": token_hint}, state, client=client)
            if not token:
                return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
            orig_name = Path(getattr(upload, "filename", "app.msi") or "app.msi").name
            with tempfile.TemporaryDirectory(prefix="sc-upload-") as tmp:
                dest = Path(tmp) / orig_name
                await save_upload_limited(upload, dest, get_max_upload_bytes(state))
                try:
                    if orig_name.lower().endswith(".msi"):
                        app_id = client.upload_lob_msi(token, dest, app_info)
                        return {"ok": True, "app_id": app_id, "kind": "lob_msi", "filename": orig_name}
                    pkg_meta = app_info.pop("package_meta", None) or {"output_path": dest, "setup_file": orig_name}
                    app_id = client.create_and_upload_win32_app(token, pkg_meta, app_info)
                    return {"ok": True, "app_id": app_id, "kind": "win32", "filename": orig_name}
                except Exception as exc:  # noqa: BLE001
                    return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

        body = await request.json()
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        artifact_id = str(body.get("artifact_id") or "").strip()
        app_info = dict(body.get("app_info") or {})
        if artifact_id:
            path = resolve_artifact_path(artifact_id, state)
            if path is None:
                return JSONResponse({"error": "artifact_not_found"}, status_code=404)
            try:
                app_id = client.create_and_upload_win32_app(token, body.get("package_meta") or {"output_path": path}, app_info)
                return {"ok": True, "app_id": app_id, "kind": "win32", "artifact_id": artifact_id}
            except Exception as exc:  # noqa: BLE001
                return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)
        return JSONResponse({"error": "missing_file_or_artifact"}, status_code=400)

    # --- Microsoft Graph: Intune Scripts ---

    @router.get("/intune/scripts", dependencies=auth_deps)
    async def list_intune_scripts(request: Request, kind: str = "powershell") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": True, "scripts": client.list_scripts(token, kind=kind)}
        except ValueError as exc:
            return JSONResponse({"error": "invalid_kind", "message": str(exc)}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.post("/intune/scripts", dependencies=auth_deps)
    async def create_intune_script(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        kind = str(body.get("kind") or "powershell").strip().lower()
        name = str(body.get("name") or "").strip()
        desc = str(body.get("description") or "")
        run_as = str(body.get("run_as_account") or "system")
        if not name:
            return JSONResponse({"error": "missing_field", "message": "name is required"}, status_code=400)
        try:
            if kind == "remediation":
                created = client.create_remediation_script(
                    token, name, desc, str(body.get("detection_content") or ""),
                    str(body.get("remediation_content") or ""), run_as_account=run_as,
                )
            elif kind == "macos":
                created = client.create_macos_shell_script(
                    token, name, desc, str(body.get("script_content") or ""), run_as_account=run_as,
                )
            elif kind == "powershell":
                created = client.create_powershell_script(
                    token, name, desc, str(body.get("script_content") or ""), run_as_account=run_as,
                )
            else:
                return JSONResponse({"error": "invalid_kind", "message": f"Unsupported kind: {kind}"}, status_code=400)
            return {"ok": True, "script": created}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    # --- Microsoft Graph: Entra Groups, Members & Users ---

    @router.get("/entra/groups", dependencies=auth_deps)
    async def list_entra_groups(request: Request, filter_query: str | None = None) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": True, "groups": client.list_groups(token, filter_query=filter_query)}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.post("/entra/groups", dependencies=auth_deps)
    async def create_entra_group(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        name = str(body.get("name") or "").strip()
        if not name:
            return JSONResponse({"error": "missing_field", "message": "name is required"}, status_code=400)
        try:
            created = client.create_group(
                token, name, str(body.get("description") or ""), group_types=list(body.get("group_types") or []),
            )
            return {"ok": True, "group": created}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.delete("/entra/groups/{group_id}", dependencies=auth_deps)
    async def delete_entra_group(group_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            client.delete_group(token, group_id)
            return {"ok": True, "deleted": group_id}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.get("/entra/groups/{group_id}/members", dependencies=auth_deps)
    async def list_entra_group_members(group_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": True, "group_id": group_id, "members": client.list_group_members(token, group_id)}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.post("/entra/groups/{group_id}/members", dependencies=auth_deps)
    async def add_entra_group_member(group_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        user_id = str(body.get("user_id") or body.get("member_id") or "").strip()
        if not user_id:
            return JSONResponse({"error": "missing_field", "message": "user_id is required"}, status_code=400)
        try:
            ok = client.add_group_member(token, group_id, user_id)
            return {"ok": bool(ok), "group_id": group_id, "user_id": user_id}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.delete("/entra/groups/{group_id}/members", dependencies=auth_deps)
    async def remove_entra_group_member(group_id: str, request: Request, user_id: str = "") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body: dict[str, Any] = {}
        try:
            raw = await request.json()
            if isinstance(raw, dict):
                body = raw
        except ValueError:
            body = {}
        merged = {"token": request.headers.get("X-Graph-Token", ""), **body}
        client = get_intune_client(state)
        token, err = resolve_graph_token(merged, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        target_uid = (user_id or str(body.get("user_id") or body.get("member_id") or "")).strip()
        if not target_uid:
            return JSONResponse({"error": "missing_field", "message": "user_id is required"}, status_code=400)
        try:
            ok = client.remove_group_member(token, group_id, target_uid)
            return {"ok": bool(ok), "group_id": group_id, "removed": target_uid}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    @router.get("/entra/users", dependencies=auth_deps)
    async def search_entra_users(request: Request, q: str = "") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = resolve_graph_token({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": True, "query": q, "users": client.search_users(token, q)}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    # --- Microsoft Graph: Exchange Mail Flow ---

    @router.post("/exchange/mailflow", dependencies=auth_deps)
    async def exchange_mailflow(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_exchange_client(state)
        token, err = resolve_graph_token(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        action = str(body.get("action") or "test_mail").strip().lower()
        try:
            if action in {"test_mail", "test_email"}:
                ok = client.send_test_email(
                    token, str(body["sender"]), str(body["recipient"]),
                    subject=str(body.get("subject") or "Packaging Mail Flow Test"), body=body.get("body"),
                )
                return {"ok": ok, "action": action}
            if action == "search_messages":
                msgs = client.search_messages(
                    token, str(body["mailbox"]), query=body.get("query"), top=int(body.get("top") or 20),
                )
                return {"ok": True, "action": action, "messages": msgs}
            if action == "get_oof":
                return {"ok": True, "action": action, "oof": client.get_oof_settings(token, str(body["mailbox"]))}
            if action == "set_oof":
                ok = client.set_oof_settings(token, str(body["mailbox"]), dict(body.get("oof_data") or {}))
                return {"ok": ok, "action": action}
            if action == "get_delegates":
                delegates = client.get_delegates(token, str(body["mailbox"]))
                return {"ok": True, "action": action, "delegates": delegates}
            if action == "traffic_stats":
                period = str(body.get("period") or "D7")
                stats = client.get_mail_traffic_stats(token, period=period)
                return {"ok": True, "action": action, "period": period, "stats": stats}
            return JSONResponse({"error": "invalid_action", "message": f"Unsupported action: {action}"}, status_code=400)
        except KeyError as exc:
            return JSONResponse({"error": "missing_field", "message": f"Missing {exc}"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    # --- History / Library / Stacks CRUD ---

    def _register_collection(name: str, *, allow_update: bool, allow_clear: bool = False) -> None:
        @router.get(f"/{name}", dependencies=auth_deps, name=f"sc_list_{name}")
        async def _list() -> Any:
            if (resp := _gate()) is not None:
                return resp
            return {"ok": True, "items": store.list_items(name, state=state), "item": None}

        @router.post(f"/{name}", dependencies=auth_deps, name=f"sc_add_{name}")
        async def _add(request: Request) -> Any:
            if (resp := _gate()) is not None:
                return resp
            payload = await request.json()
            if not isinstance(payload, dict):
                return JSONResponse({"error": "invalid_payload"}, status_code=400)
            item = store.add_item(name, payload, state=state, max_items=500 if name == "history" else None)
            return JSONResponse({"ok": True, "item": item, "items": store.list_items(name, state=state)}, status_code=201)

        if allow_update:
            @router.put(f"/{name}/{{item_id}}", dependencies=auth_deps, name=f"sc_update_{name}")
            async def _update(item_id: str, request: Request) -> Any:
                if (resp := _gate()) is not None:
                    return resp
                payload = await request.json()
                if not isinstance(payload, dict):
                    return JSONResponse({"error": "invalid_payload"}, status_code=400)
                item = store.update_item(name, item_id, payload, state=state)
                if item is None:
                    return JSONResponse({"error": "not_found"}, status_code=404)
                return {"ok": True, "item": item, "items": store.list_items(name, state=state)}

        @router.delete(f"/{name}/{{item_id}}", dependencies=auth_deps, name=f"sc_delete_{name}")
        async def _delete(item_id: str) -> Any:
            if (resp := _gate()) is not None:
                return resp
            if not store.delete_item(name, item_id, state=state):
                return JSONResponse({"error": "not_found"}, status_code=404)
            return {"ok": True, "deleted": item_id, "items": store.list_items(name, state=state)}

        if allow_clear:
            @router.delete(f"/{name}", dependencies=auth_deps, name=f"sc_clear_{name}")
            async def _clear() -> Any:
                if (resp := _gate()) is not None:
                    return resp
                return {"ok": True, "cleared": store.clear(name, state=state), "items": []}

    _register_collection("history", allow_update=False, allow_clear=True)
    _register_collection("library", allow_update=True)
    _register_collection("stacks", allow_update=True)

    register_windows_relay_routes(router, agents, auth_deps, _gate)
