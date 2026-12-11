"""Streamable HTTP MCP for the optional phone alarm bridge."""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
from contextvars import ContextVar
from datetime import datetime
from uuid import UUID

from app_settings import get_settings
from fastapi import HTTPException
from mcp.server.mcpserver import MCPServer
from mcp.server.transport_security import TransportSecuritySettings
from starlette.datastructures import Headers
from starlette.responses import JSONResponse

from .router import AlarmRequest, alarm_status, create_alarm, list_agent_alarm_requests as list_requests, require_agent

mcp_path = "/alarm-mcp"
_actor: ContextVar[str] = ContextVar("alarm_agent")


async def set_phone_alarm(alarm_time: datetime, label: str = "", request_id: str | None = None) -> dict:
    """Request one Android Clock alarm, or return the existing request for that minute."""
    who = _actor.get()
    result = await create_alarm(AlarmRequest(alarm_time=alarm_time, label=label, request_id=request_id), who)
    duplicate = result.get("duplicate") is True
    for _ in range(10):
        if result["state"] != "pending" or not result.get("receiver_online"):
            break
        await asyncio.sleep(1)
        result = await alarm_status(UUID(result["command_id"]), who)
    if duplicate:
        return {**result, "state": "already_exists", "existing_state": result["state"], "created": False}
    return result


async def get_phone_alarm(command_id: UUID) -> dict:
    """Read the latest delivery status and system Clock receipt for one request."""
    return await alarm_status(command_id, _actor.get())


async def list_agent_alarm_requests() -> dict:
    """List upcoming assistant requests and the paired phone receiver's availability."""
    return await list_requests(_actor.get())


class AlarmMcpApp:
    def __init__(self):
        self.app = None

    @asynccontextmanager
    async def lifespan(self, host):
        settings = get_settings()
        hosts = list(settings.allowed_hosts)
        hosts.extend(f"{host}:*" for host in settings.allowed_hosts if ":" not in host)
        server = MCPServer(
            "PhoneAlarms",
            title="手机闹钟",
            instructions=(
                "Set an owner's one-time Android Clock alarm. Use a timestamp at minute precision "
                "with the phone's UTC offset. Ask if the time or timezone is unclear. "
                "Use separate reminder tools for agent reminders. "
                "Pending means the phone has not sent a receipt. Handed_off means the command went to Clock "
                "and its exact time can be verified later. Only scheduled confirms the time. "
                "Use get_phone_alarm to recheck a request. For already_exists, report existing_state. "
                "The owner manages edits and switches in the phone's system Clock."
            ),
        )
        for tool in (set_phone_alarm, get_phone_alarm, list_agent_alarm_requests):
            server.tool()(tool)
        app = server.streamable_http_app(
            streamable_http_path=mcp_path,
            json_response=True,
            stateless_http=True,
            transport_security=TransportSecuritySettings(
                enable_dns_rebinding_protection=True,
                allowed_hosts=hosts,
                allowed_origins=[settings.public_url] if settings.public_url else [],
            ),
        )
        async with app.router.lifespan_context(app):
            self.app = app
            try:
                yield
            finally:
                self.app = None

    async def __call__(self, scope, receive, send):
        try:
            actor = require_agent(Headers(scope=scope).get("authorization", ""))
        except HTTPException as error:
            headers = {"WWW-Authenticate": "Bearer"} if error.status_code == 401 else {}
            await JSONResponse({"detail": error.detail}, error.status_code, headers)(scope, receive, send)
            return
        app = self.app
        if app is None:
            await JSONResponse({"detail": "Phone alarm MCP is starting"}, 503)(scope, receive, send)
            return
        context = _actor.set(actor)
        try:
            await app(scope, receive, send)
        finally:
            _actor.reset(context)


alarm_mcp_app = AlarmMcpApp()
