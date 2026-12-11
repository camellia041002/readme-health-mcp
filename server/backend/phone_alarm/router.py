"""A separately authorized agent-to-phone bridge for one-time alarms."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import os
import re
import time
from datetime import datetime, timezone
from typing import Literal
from uuid import UUID, uuid4

from db.database import fetch_all, fetch_one, get_connection
from fastapi import APIRouter, Depends, Header, HTTPException, Response
from pydantic import BaseModel, Field
from routers.devices import require_device

router = APIRouter(include_in_schema=False)
agent_path = "/api/phone-alarms/v1/commands"

_last_poll: dict[str, float] = {}
_clock_snapshots: dict[str, tuple[float, int | None]] = {}
_poll_waiters: set[asyncio.Future[None]] = set()
_history_seconds = 7 * 86400
_delivery_wait_seconds = 20 * 60


def _device_id() -> str:
    return os.environ.get("README_ALARM_DEVICE_ID", "")


def require_agent(authorization: str = Header(default="")) -> str:
    """Authenticate an owner-configured assistant, separately from device and health tokens."""
    try:
        configured = json.loads(os.environ.get("README_ALARM_AGENTS", "{}"))
    except json.JSONDecodeError:
        configured = {}
    if not _device_id() or not isinstance(configured, dict) or not configured:
        raise HTTPException(404)
    prefix, _, secret = authorization.partition(" ")
    if prefix.lower() != "bearer" or not 32 <= len(secret) <= 256:
        raise HTTPException(401, "Phone alarm credential required")
    digest = hashlib.sha256(secret.encode()).hexdigest()
    matches = [
        name
        for name, expected in configured.items()
        if name != "system_clock"
        and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,31}", name)
        and isinstance(expected, str)
        and re.fullmatch(r"[0-9a-f]{64}", expected)
        and hmac.compare_digest(digest, expected)
    ]
    if len(matches) != 1:
        raise HTTPException(401, "Invalid phone alarm credential")
    return matches[0]

class AlarmRequest(BaseModel):
    alarm_time: datetime
    label: str = Field(default="", max_length=80)
    request_id: str | None = Field(default=None, min_length=1, max_length=100)


class AlarmResult(BaseModel):
    command_id: UUID
    state: Literal["scheduled", "failed"]
    detail: Literal["clock_handoff", "clock_unconfirmed", "clock_unavailable",
                    "clock_permission", "outside_clock_window", "clock_already_scheduled"] | None = None


class ClockSnapshot(BaseModel):
    next_alarm_at: int | None = Field(default=None, ge=0, le=4_102_444_800)


class PhonePoll(BaseModel):
    wait_seconds: int = Field(default=18, ge=0, le=18)
    ready: bool = True
    native_clock: bool = False
    results: list[AlarmResult] = Field(default_factory=list, max_length=12)
    clock: ClockSnapshot | None = None


def _receiver_online(device_id: str) -> bool:
    return bool(device_id) and time.monotonic() - _last_poll.get(device_id, float("-inf")) <= 45


def _fresh_clock(device_id: str) -> tuple[bool, int | None]:
    snapshot = _clock_snapshots.get(device_id)
    if not _receiver_online(device_id) or snapshot is None or time.monotonic() - snapshot[0] > 45:
        return False, None
    alarm_at = snapshot[1]
    return True, alarm_at if alarm_at and alarm_at > time.time() else None


def _alarm_time(timestamp: int) -> str:
    return datetime.fromtimestamp(timestamp, timezone.utc).isoformat(timespec="minutes")


def _view(row: dict) -> dict:
    state = row["state"]
    detail = row["detail"]
    now = time.time()
    if state == "pending" and row["deliver_until"] <= now:
        state = "unconfirmed"
        detail = "delivery_window_elapsed"
    if state == "scheduled" and detail == "clock_handoff":
        state = "handed_off"
    if detail == "clock_unconfirmed":
        state = "unconfirmed"
    result = {
        "command_id": row["command_id"],
        "state": state,
        "alarm_time": _alarm_time(row["alarm_at"]),
        "label": row["label"],
        "detail": detail,
    }
    if state == "pending":
        result["delivery_expires_at"] = datetime.fromtimestamp(row["deliver_until"], timezone.utc).isoformat()
        result["receiver_online"] = _receiver_online(row["device_id"])
    return result


async def _owned(command_id: UUID, actor: str) -> dict:
    row = await fetch_one(
        "SELECT * FROM phone_alarms WHERE command_id = ? AND actor = ? AND device_id = ?",
        (str(command_id), actor, _device_id()),
    )
    if row is None:
        raise HTTPException(404, "Alarm command not found")
    return row


@router.post(agent_path)
async def create_alarm(body: AlarmRequest, actor: str = Depends(require_agent)) -> dict:
    timestamp = body.alarm_time
    if timestamp.utcoffset() is None or timestamp.second or timestamp.microsecond:
        raise HTTPException(422, "Give a date, time at minute precision, and explicit UTC offset")
    now = int(time.time())
    alarm_at = int(timestamp.timestamp())
    label = " ".join(body.label.split())
    device = _device_id()
    if not device:
        raise HTTPException(503, "ReadMe alarm receiver is not configured")
    request_key = body.request_id or hashlib.sha256(f"{alarm_at}:{label}".encode()).hexdigest()
    connection = await get_connection()
    try:
        await connection.execute("BEGIN IMMEDIATE")
        async with connection.execute(
            "SELECT * FROM phone_alarms WHERE device_id = ? AND actor = ? AND request_key = ?",
            (device, actor, request_key),
        ) as cursor:
            current = await cursor.fetchone()
        if current is not None:
            if (current["alarm_at"], current["label"]) != (alarm_at, label):
                raise HTTPException(409, "Request ID already used for another alarm")
            return _view(dict(current))
        if not 25 <= alarm_at - now < 86400:
            raise HTTPException(422, "Use the next occurrence of a time, at least 25 seconds away")
        async with connection.execute(
            """SELECT * FROM phone_alarms WHERE device_id = ? AND alarm_at = ?
               AND (state = 'scheduled' OR (state = 'pending' AND deliver_until > ?))
               ORDER BY (state = 'scheduled') DESC, created_at LIMIT 1""",
            (device, alarm_at, now),
        ) as cursor:
            duplicate = await cursor.fetchone()
        if duplicate is not None:
            return {**_view(dict(duplicate)), "source": duplicate["actor"], "duplicate": True}
        _, next_at = _fresh_clock(device)
        if next_at is not None and next_at // 60 == alarm_at // 60:
            return {"command_id": None, "alarm_time": _alarm_time(alarm_at), "label": "",
                    "state": "scheduled", "source": "system_clock", "duplicate": True,
                    "detail": "clock_already_scheduled"}
        async with connection.execute(
            """SELECT COUNT(*) FROM phone_alarms WHERE device_id = ? AND alarm_at > ?
               AND (state IN ('scheduled', 'cancel_pending') OR (state = 'pending' AND deliver_until > ?))""",
            (device, now, now),
        ) as cursor:
            active = (await cursor.fetchone())[0]
        if active >= 12:
            raise HTTPException(409, "This phone already has twelve active alarm requests")
        command_id = uuid4()
        await connection.execute("DELETE FROM phone_alarms WHERE alarm_at < ?", (now - _history_seconds,))
        await connection.execute(
            """INSERT INTO phone_alarms
               (command_id, device_id, actor, request_key, label, alarm_at, created_at, deliver_until, state)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending')""",
                (str(command_id), device, actor, request_key, label, alarm_at, now,
                 min(now + _delivery_wait_seconds, alarm_at - 5)),
        )
        await connection.commit()
        for waiter in _poll_waiters:
            if not waiter.done():
                waiter.set_result(None)
    finally:
        await connection.close()
    return _view(await _owned(command_id, actor))


@router.get(agent_path + "/{command_id}")
async def alarm_status(command_id: UUID, _actor: str = Depends(require_agent)) -> dict:
    row = await fetch_one(
        "SELECT * FROM phone_alarms WHERE command_id = ? AND device_id = ?",
        (str(command_id), _device_id()),
    )
    if row is None:
        raise HTTPException(404, "Alarm command not found")
    return {**_view(row), "source": row["actor"]}

@router.get(agent_path)
async def list_agent_alarm_requests(_actor: str = Depends(require_agent)) -> dict:
    device = _device_id()
    now = int(time.time())
    rows = await fetch_all(
        """SELECT * FROM phone_alarms WHERE device_id = ? AND alarm_at >= ?
           ORDER BY created_at DESC, rowid DESC LIMIT 12""",
        (device, now),
    )
    return {
        "receiver_mode": "readme",
        "receiver_online": _receiver_online(device),
        "scope": "agent_alarm_requests",
        "commands": [{**_view(row), "source": row["actor"]} for row in rows],
    }


@router.post("/api/phone-alarms/v1/poll")
async def poll_alarms(body: PhonePoll, device: dict = Depends(require_device)) -> dict:
    device_id = device["device_id"]
    if not _device_id() or device_id != _device_id():
        raise HTTPException(403, "Phone alarm receiver is not enabled for this device")
    if not body.native_clock:
        raise HTTPException(409, "Update ReadMe to the version that forwards to the system Clock")
    return await _poll(body, device_id)


@router.get("/api/phone-alarms/v1/history")
async def alarm_history(response: Response, device: dict = Depends(require_device)) -> dict:
    device_id = device["device_id"]
    if not _device_id() or device_id != _device_id():
        raise HTTPException(403, "Phone alarm history is unavailable for this device")
    rows = await fetch_all(
        """SELECT alarms.*, receipts.receipt_at FROM phone_alarms AS alarms
           LEFT JOIN phone_alarm_receipts AS receipts USING (command_id)
           WHERE device_id = ? AND created_at >= ?
           ORDER BY created_at DESC, alarms.rowid DESC LIMIT 40""",
        (device_id, int(time.time()) - _history_seconds),
    )
    history = []
    for row in rows:
        view = _view(row)
        history.append({
            "source": row["actor"],
            "label": row["label"],
            "state": view["state"],
            "created_at": row["created_at"],
            "alarm_at": row["alarm_at"],
            "receipt_at": row["receipt_at"],
        })
    response.headers["Cache-Control"] = "private, no-store"
    return {"receiver_online": _receiver_online(device_id), "requests": history}


async def _poll(body: PhonePoll, device_id: str) -> dict:
    receipt_at = int(time.time())
    observed_alarm = body.clock.next_alarm_at if body.ready and body.clock is not None else None
    previous_snapshot = _clock_snapshots.get(device_id)
    new_observation = observed_alarm is not None and (
        previous_snapshot is None or previous_snapshot[1] != observed_alarm
    )
    if body.results or (new_observation and observed_alarm > receipt_at):
        conn = await get_connection()
        try:
            for result in body.results:
                alarm_id = str(result.command_id)
                async with conn.execute(
                    """UPDATE phone_alarms SET state = ?, detail = ?
                       WHERE command_id = ? AND device_id = ? AND state = 'pending'""",
                    (result.state, result.detail, alarm_id, device_id),
                ) as changed:
                    if changed.rowcount:
                        await conn.execute(
                            "INSERT INTO phone_alarm_receipts (command_id, receipt_at) VALUES (?, ?)",
                            (alarm_id, receipt_at),
                        )
            # A previously handed-off time can become the next alarm after an earlier one ends.
            if observed_alarm is not None and observed_alarm > receipt_at:
                async with conn.execute(
                    """UPDATE phone_alarms SET detail = NULL
                       WHERE device_id = ? AND alarm_at = ? AND state = 'scheduled' AND detail = 'clock_handoff'
                       RETURNING command_id""",
                    (device_id, observed_alarm),
                ) as confirmed:
                    confirmations = await confirmed.fetchall()
                if confirmations:
                    await conn.executemany(
                        """INSERT INTO phone_alarm_receipts (command_id, receipt_at) VALUES (?, ?)
                           ON CONFLICT(command_id) DO UPDATE SET receipt_at = excluded.receipt_at""",
                        [(row["command_id"], receipt_at) for row in confirmations],
                    )
            await conn.commit()
        finally:
            await conn.close()
    if not body.ready:
        _last_poll.pop(device_id, None)
        _clock_snapshots.pop(device_id, None)
        return {"commands": []}
    now = time.monotonic()
    _last_poll[device_id] = now
    if body.clock is not None:
        _clock_snapshots[device_id] = (now, body.clock.next_alarm_at)
    else:
        _clock_snapshots.pop(device_id, None)
    expires = time.monotonic() + body.wait_seconds
    while True:
        waiter = asyncio.get_running_loop().create_future()
        _poll_waiters.add(waiter)
        try:
            now = int(time.time())
            rows = await fetch_all(
                """SELECT command_id, alarm_at, label, deliver_until, state FROM phone_alarms
                   WHERE device_id = ? AND alarm_at > ?
                   AND state = 'pending' AND deliver_until > ?
                   ORDER BY alarm_at LIMIT 12""",
                (device_id, now, now),
            )
            remaining = expires - time.monotonic()
            if rows or remaining <= 0:
                return {"commands": rows}
            try:
                await asyncio.wait_for(waiter, remaining)
            except asyncio.TimeoutError:
                return {"commands": []}
        finally:
            _poll_waiters.discard(waiter)
