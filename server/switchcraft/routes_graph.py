# SPDX-License-Identifier: GPL-3.0-only
"""Sub-router for SwitchCraft Graph (Intune/Entra/Exchange), CRUD, and Windows relay."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import is_switchcraft_enabled, load_packaging_core
from .graph_ops import get_exchange_client, get_intune_client, resolve_graph_token
from .storage import SwitchCraftStore
from .windows_relay import RELAY_ACTIONS, WindowsAgentRegistry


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
        body = {"token": request.headers.get("X-Graph-Token", "")}
        client = get_intune_client(state)
        token, err = resolve_graph_token(body, state, client=client)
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
                    token,
                    str(body["app_id"]),
                    str(body["group_id"]),
                    intent=str(body.get("intent") or "required"),
                )
                return {"ok": True, "assignment": res}
            if action == "search_store":
                apps = client.search_store_apps(token, str(body.get("query") or ""))
                return {"ok": True, "apps": apps}
            apps = client.list_apps(token, filter_query=body.get("filter_query"))
            return {"ok": True, "apps": apps}
        except KeyError as exc:
            return JSONResponse({"error": "missing_field", "message": f"Missing {exc}"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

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
                    token,
                    name,
                    desc,
                    str(body.get("detection_content") or ""),
                    str(body.get("remediation_content") or ""),
                    run_as_account=run_as,
                )
            elif kind == "macos":
                created = client.create_macos_shell_script(
                    token,
                    name,
                    desc,
                    str(body.get("script_content") or ""),
                    run_as_account=run_as,
                )
            elif kind == "powershell":
                created = client.create_powershell_script(
                    token,
                    name,
                    desc,
                    str(body.get("script_content") or ""),
                    run_as_account=run_as,
                )
            else:
                return JSONResponse({"error": "invalid_kind", "message": f"Unsupported kind: {kind}"}, status_code=400)
            return {"ok": True, "script": created}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"error": "graph_error", "message": str(exc)}, status_code=502)

    # --- Microsoft Graph: Entra Groups ---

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
                token,
                name,
                str(body.get("description") or ""),
                group_types=list(body.get("group_types") or []),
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
        action = str(body.get("action") or "test_email").strip().lower()
        try:
            if action == "test_email":
                ok = client.send_test_email(
                    token,
                    str(body["sender"]),
                    str(body["recipient"]),
                    subject=str(body.get("subject") or "Packaging Mail Flow Test"),
                    body=body.get("body"),
                )
                return {"ok": ok, "action": action}
            if action == "search_messages":
                msgs = client.search_messages(
                    token,
                    str(body["mailbox"]),
                    query=body.get("query"),
                    top=int(body.get("top") or 20),
                )
                return {"ok": True, "messages": msgs}
            if action == "get_oof":
                return {"ok": True, "oof": client.get_oof_settings(token, str(body["mailbox"]))}
            if action == "set_oof":
                ok = client.set_oof_settings(token, str(body["mailbox"]), dict(body.get("oof_data") or {}))
                return {"ok": ok, "action": action}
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
            return {"ok": True, "items": store.list_items(name, state=state)}

        @router.post(f"/{name}", dependencies=auth_deps, name=f"sc_add_{name}")
        async def _add(request: Request) -> Any:
            if (resp := _gate()) is not None:
                return resp
            payload = await request.json()
            if not isinstance(payload, dict):
                return JSONResponse({"error": "invalid_payload"}, status_code=400)
            item = store.add_item(name, payload, state=state, max_items=500 if name == "history" else None)
            return JSONResponse({"ok": True, "item": item}, status_code=201)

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
                return {"ok": True, "item": item}

        @router.delete(f"/{name}/{{item_id}}", dependencies=auth_deps, name=f"sc_delete_{name}")
        async def _delete(item_id: str) -> Any:
            if (resp := _gate()) is not None:
                return resp
            if not store.delete_item(name, item_id, state=state):
                return JSONResponse({"error": "not_found"}, status_code=404)
            return {"ok": True, "deleted": item_id}

        if allow_clear:
            @router.delete(f"/{name}", dependencies=auth_deps, name=f"sc_clear_{name}")
            async def _clear() -> Any:
                if (resp := _gate()) is not None:
                    return resp
                return {"ok": True, "cleared": store.clear(name, state=state)}

    _register_collection("history", allow_update=False, allow_clear=True)
    _register_collection("library", allow_update=True)
    _register_collection("stacks", allow_update=True)

    # --- Paired Windows Companion & Web-to-Windows Relay ---

    @router.post("/windows-agent/register", dependencies=auth_deps)
    async def register_windows_agent(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        try:
            rec = agents.register(
                agent_id=str(body.get("agent_id") or ""),
                hostname=str(body.get("hostname") or ""),
                platform=str(body.get("platform") or "windows"),
                version=str(body.get("version") or ""),
                capabilities=list(body.get("capabilities") or []),
                endpoint=str(body.get("endpoint") or ""),
            )
            return {"ok": True, "agent": rec.to_dict()}
        except ValueError as exc:
            return JSONResponse({"error": "invalid_agent", "message": str(exc)}, status_code=400)

    @router.get("/windows-agent/status", dependencies=auth_deps)
    async def windows_agent_status() -> Any:
        online = [rec.to_dict() for rec in agents.list_online()]
        return {"ok": True, "windows_agent_online": bool(online), "agents": online}

    @router.post("/windows-relay/{action}", dependencies=auth_deps)
    async def windows_relay(action: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        norm_action = action.strip().lower()
        if norm_action not in RELAY_ACTIONS:
            return JSONResponse(
                {
                    "ok": False,
                    "error": "unsupported_relay_action",
                    "action": norm_action,
                    "allowed_actions": sorted(RELAY_ACTIONS),
                },
                status_code=400,
            )
        try:
            payload = await request.json()
        except ValueError:
            payload = {}
        if not isinstance(payload, dict):
            payload = {}
        ok, envelope = await agents.dispatch(
            norm_action,
            payload,
            preferred_agent_id=str(payload.get("agent_id") or "").strip() or None,
        )
        return JSONResponse(envelope, status_code=200 if ok else 503)
