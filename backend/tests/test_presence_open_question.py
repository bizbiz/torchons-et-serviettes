"""The presence question asked at app opening (decision (c), 2026-12-12).

POST /presence/open-check hands the recent days nobody said anything about to the household as
the RESOLVE_PRESENCE prompt, Wi-Fi or not; answering it writes the days (prompts.py, the one
resolution path). Window: the 30 days before today. Dates are offsets from `today_local()`.
PATHS that create the prompt: open-check (here) and the Wi-Fi check-in (same service function,
services/presence_question.py; not exercised here: it needs no new rule).
"""

from __future__ import annotations

from datetime import date, timedelta

import pytest
from sqlalchemy import select

from app.services.presence import today_local
from tests.presence_helpers import (
    absent_days_of, at, home, new_task, prepare, put_days, rows,
)


# --- (c) the question at app opening ------------------------------------------------------


async def _prompts(h, member: int = 0) -> list:
    from app.database import async_session
    from app.models.enums import PromptType
    from app.models.user_prompt import UserPrompt

    async with async_session() as session:
        return list((await session.execute(
            select(UserPrompt).where(
                UserPrompt.foyer_id == h.foyer_id,
                UserPrompt.user_id == h.user_ids[member],
                UserPrompt.type == PromptType.RESOLVE_PRESENCE,
                UserPrompt.resolved_at.is_(None),
            )
        )).scalars().all())


async def _seed_last_known_day(client, h, days_ago: int) -> date:
    day = today_local() - timedelta(days=days_ago)
    await put_days(client, h, {day: "present"})
    return day


@pytest.mark.asyncio
async def test_open_check_asks_about_the_recent_uncertain_days_without_wifi(client):
    async with home() as h:
        await prepare(h)
        today = today_local()
        await _seed_last_known_day(client, h, 8)

        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.status_code == 200, r.text
        assert r.json()["uncertain_days"] == 7  # today-7 .. today-1

        before = await rows(h)
        assert set(before) == {today - timedelta(days=8)}, "asking writes no presence row"

        for member in (0, 1):
            (prompt,) = await _prompts(h, member)
            assert prompt.context["mode"] == "calendar"
            assert prompt.context["uncertain_days"] == [
                (today - timedelta(days=d)).isoformat() for d in range(7, 0, -1)
            ]

        # Opening again does not stack a second prompt.
        await client.post("/api/presence/open-check", headers=h.headers(0))
        assert len(await _prompts(h, 0)) == 1


@pytest.mark.asyncio
async def test_open_check_window_is_thirty_days(client):
    from app.services.presence_question import UNCERTAIN_WINDOW_DAYS

    async with home() as h:
        await prepare(h)
        today = today_local()
        await _seed_last_known_day(client, h, 90)
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == UNCERTAIN_WINDOW_DAYS == 30
        (prompt,) = await _prompts(h, 0)
        assert prompt.context["uncertain_days"][0] == (today - timedelta(days=30)).isoformat()
        assert prompt.context["uncertain_days"][-1] == (today - timedelta(days=1)).isoformat()


@pytest.mark.asyncio
async def test_open_check_asks_nothing_when_freeze_is_off_or_no_gap_or_no_history(client):
    async with home() as h:
        await prepare(h, freeze_on=False)
        await _seed_last_known_day(client, h, 8)
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 0
        assert await _prompts(h, 0) == []

    async with home() as h:
        await prepare(h)
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 0, "no history at all: nobody is asked"

    async with home() as h:
        await prepare(h)
        await _seed_last_known_day(client, h, 1)  # yesterday known: no gap
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 0
        assert await _prompts(h, 0) == []


@pytest.mark.asyncio
async def test_open_check_asks_nothing_when_the_presence_module_is_off(client):
    async with home() as h:
        await prepare(h, module_on=False)
        await _seed_last_known_day(client, h, 8)
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 0
        assert await _prompts(h, 0) == []


@pytest.mark.asyncio
async def test_answering_absent_freezes_after_the_fact_and_present_does_not(client):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        today = today_local()
        done = today - timedelta(days=10)
        r = await client.post(
            f"/api/tasks/{task_id}/complete", headers=h.headers(0),
            json={"completed_at": at(done)},
        )
        assert r.status_code == 201, r.text
        assert await absent_days_of(client, h, task_id) == 0

        # Known up to the completion day (written by (a)); the 9 days after are uncertain.
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 9
        (prompt,) = await _prompts(h, 0)
        days = prompt.context["uncertain_days"]

        away = {d: "absent" for d in days[:6]}
        stayed = {d: "present" for d in days[6:]}
        r = await client.post(
            f"/api/prompts/{prompt.id}/resolve", headers=h.headers(0),
            json={"resolution": "ANSWERED", "payload": {"days": {**away, **stayed}}},
        )
        assert r.status_code == 200, r.text

        assert await absent_days_of(client, h, task_id) == 6
        found = await rows(h)
        assert all(found[date.fromisoformat(d)][0] == "confirmed_absent" for d in away)
        assert all(found[date.fromisoformat(d)][0] == "confirmed_present" for d in stayed)
        # The other member's copy of the question is closed with it, and nothing is left to ask.
        assert await _prompts(h, 1) == []
        r = await client.post("/api/presence/open-check", headers=h.headers(0))
        assert r.json()["uncertain_days"] == 0
