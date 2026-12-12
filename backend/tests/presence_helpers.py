"""Shared setup of the presence tests (test_presence_default_present.py, test_presence_open_question.py).

A throwaway household (tests/module_helpers.house) with the freeze switched on, the `presence`
module on, a context that requires presence and a 14-day task carrying it. Every date a test uses
is derived from `today_local()` by an offset; nothing here reads the clock for an assertion.
  non couvert : here, nothing; this file asserts nothing, it only drives the routes. The paths
  each test file covers, and those it leaves out, are listed in its own header.
"""

from __future__ import annotations

import uuid
from contextlib import asynccontextmanager
from datetime import date, datetime, time, timezone

from sqlalchemy import delete, select

from tests.module_helpers import house, set_module

RULE = {"type": "interval", "every_n_days": 14}
#: Stamp of the /sync ops: no rule under test reads the client timestamp.
FIXED_TS = "2026-11-01T08:00:00+00:00"


def at(day: date, hour: int = 10) -> str:
    """A UTC moment of `day`; the Paris day of a 10:00 UTC moment is `day`."""
    return datetime.combine(day, time(hour), tzinfo=timezone.utc).isoformat()


@asynccontextmanager
async def home():
    """`house()`, plus the removal of the tasks and completions the test created."""
    from app.database import async_session
    from app.models.completion import TaskCompletion
    from app.models.task import Task

    async with house() as h:
        try:
            yield h
        finally:
            async with async_session() as session:
                ids = select(Task.id).where(Task.foyer_id == h.foyer_id)
                await session.execute(delete(TaskCompletion).where(TaskCompletion.task_id.in_(ids)))
                await session.execute(delete(Task).where(Task.foyer_id == h.foyer_id))
                await session.commit()


async def prepare(h, *, freezes: bool = True, freeze_on: bool = True, module_on: bool = True) -> str:
    """Freeze switch, `presence` module and a context; returns the context id."""
    from app.database import async_session
    from app.models.context import Context
    from app.models.foyer import Foyer

    async with async_session() as session:
        foyer = await session.get(Foyer, h.foyer_id)
        foyer.home_freeze_enabled = freeze_on
        ctx = Context(
            foyer_id=h.foyer_id, name=f"ctx-{uuid.uuid4().hex[:6]}",
            requires_presence=True, accrues_when_away=not freezes,
        )
        session.add(ctx)
        await session.commit()
        ctx_id = ctx.id
    await set_module(h, "presence", module_on)
    return str(ctx_id)


async def new_task(client, h, ctx_id: str) -> str:
    r = await client.post(
        "/api/tasks", headers=h.headers(0),
        json={
            "title": "sheets", "assigned_to_ids": [str(h.user_ids[0])],
            "recurrence_rule": RULE, "context_ids": [ctx_id],
        },
    )
    assert r.status_code == 201, r.text
    return r.json()["id"]


async def rows(h) -> dict[date, tuple[str, str]]:
    """The presence rows of the household: day -> (status, source)."""
    from app.database import async_session
    from app.models.presence_day import PresenceDay

    async with async_session() as session:
        found = (await session.execute(
            select(PresenceDay.date, PresenceDay.status, PresenceDay.source)
            .where(PresenceDay.foyer_id == h.foyer_id)
        )).all()
    return {d: (status, source) for d, status, source in found}


async def put_days(client, h, days: dict[date, str]) -> None:
    r = await client.put(
        "/api/presence", headers=h.headers(0),
        json=[{"date": d.isoformat(), "status": s} for d, s in days.items()],
    )
    assert r.status_code == 200, r.text


async def absent_days_of(client, h, task_id: str) -> int:
    r = await client.get(f"/api/tasks/{task_id}", headers=h.headers(0))
    assert r.status_code == 200, r.text
    return r.json()["absent_days_since_last_completion"]
