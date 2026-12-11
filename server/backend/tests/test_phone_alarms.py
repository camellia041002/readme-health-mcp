from __future__ import annotations

import hashlib
import json
from datetime import datetime, timedelta, timezone

import httpx
import pytest
from db.database import init_db
from main import app
from phone_alarm.mcp import alarm_mcp_app
from services.device_sync import create_enrollment_token, exchange_enrollment_token

COMMANDS = "/api/phone-alarms/v1/commands"
POLL = "/api/phone-alarms/v1/poll"
HISTORY = "/api/phone-alarms/v1/history"
MCP = "/alarm-mcp"
NATIVE = {"native_clock": True, "wait_seconds": 0}


def token(secret: str) -> dict[str, str]:
    return {"Authorization": "Bearer " + secret}


async def enroll(name: str) -> tuple[str, dict[str, str]]:
    registration = await create_enrollment_token(label=name)
    device = await exchange_enrollment_token(
        token=registration["token"], platform="android", device_name=name, app_version=None, device_model=None,
    )
    return device["device_id"], token(device["device_token"])


@pytest.mark.asyncio
async def test_alarm_endpoint_is_opt_in_and_uses_separate_credentials(monkeypatch):
    await init_db()
    device_id, phone = await enroll("Synthetic phone")
    _, other = await enroll("Second synthetic phone")
    assistant = "a" * 48
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://testserver") as client:
        monkeypatch.delenv("README_ALARM_DEVICE_ID", raising=False)
        monkeypatch.delenv("README_ALARM_AGENTS", raising=False)
        assert (await client.get(COMMANDS, headers=token(assistant))).status_code == 404
        assert (await client.post(POLL, headers=phone, json=NATIVE)).status_code == 403
        monkeypatch.setenv("README_ALARM_DEVICE_ID", device_id)
        monkeypatch.setenv("README_ALARM_AGENTS", json.dumps({"assistant-a": hashlib.sha256(assistant.encode()).hexdigest()}))
        assert (await client.get(COMMANDS, headers=phone)).status_code == 401
        assert (await client.post(MCP, headers=phone, json={})).status_code == 401
        assert (await client.get(HISTORY, headers=token(assistant))).status_code == 401
        assert (await client.post(POLL, headers=other, json=NATIVE)).status_code == 403


@pytest.mark.asyncio
async def test_alarm_mcp_queues_deduplicates_and_verifies_later(monkeypatch):
    await init_db()
    device_id, phone = await enroll("Synthetic phone")
    assistants = {"assistant-a": "a" * 48, "assistant-b": "b" * 48}
    monkeypatch.setenv("README_ALARM_DEVICE_ID", device_id)
    monkeypatch.setenv("README_ALARM_AGENTS", json.dumps({
        name: hashlib.sha256(secret.encode()).hexdigest() for name, secret in assistants.items()
    }))
    target = (datetime.now(timezone.utc) + timedelta(hours=1)).replace(second=0, microsecond=0)
    async with alarm_mcp_app.lifespan(app), httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://testserver",
    ) as client:
        async def rpc(actor: str, method: str, params: dict | None = None):
            headers = {**token(assistants[actor]), "Accept": "application/json, text/event-stream"}
            response = await client.post(
                MCP, headers=headers, json={"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}},
            )
            assert response.status_code == 200, response.text
            return response.json()["result"]

        async def call(actor: str, name: str, **arguments):
            result = await rpc(actor, "tools/call", {"name": name, "arguments": arguments})
            assert not result.get("isError"), result
            return result.get("structuredContent") or json.loads(result["content"][0]["text"])

        tools = await rpc("assistant-a", "tools/list")
        assert {entry["name"] for entry in tools["tools"]} == {
            "set_phone_alarm", "get_phone_alarm", "list_agent_alarm_requests",
        }
        result = await call("assistant-a", "set_phone_alarm", alarm_time=target.isoformat(), label="Synthetic alarm")
        command_id = result["command_id"]
        assert result["state"] == "pending" and not result["receiver_online"]
        assert datetime.fromisoformat(result["delivery_expires_at"]) > datetime.now(timezone.utc) + timedelta(minutes=18)
        duplicate = await call("assistant-b", "set_phone_alarm", alarm_time=target.isoformat(), label="Another label")
        assert duplicate["state"] == "already_exists" and duplicate["existing_state"] == "pending"
        assert duplicate["source"] == "assistant-a" and duplicate["command_id"] == command_id
        fetched = await client.post(POLL, headers=phone, json=NATIVE)
        assert [entry["command_id"] for entry in fetched.json()["commands"]] == [command_id]
        receipt = {"command_id": command_id, "state": "scheduled", "detail": "clock_handoff"}
        await client.post(POLL, headers=phone, json={
            **NATIVE, "results": [receipt], "clock": {"next_alarm_at": int(target.timestamp()) - 300},
        })
        assert (await call("assistant-b", "get_phone_alarm", command_id=command_id))["state"] == "handed_off"
        await client.post(POLL, headers=phone, json={**NATIVE, "clock": {"next_alarm_at": int(target.timestamp())}})
        final = await call("assistant-a", "get_phone_alarm", command_id=command_id)
        assert final["state"] == "scheduled" and final["source"] == "assistant-a"
        history = (await client.get(HISTORY, headers=phone)).json()
        assert history["requests"][0]["state"] == "scheduled"
        assert history["requests"][0]["source"] == "assistant-a"
