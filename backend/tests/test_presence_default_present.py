"""A day without a presence row is PRESENT; only a confirmed absence freezes (2026-12-12).

Measured in prod that day: a household nobody recorded presence for saw its on-site tasks
pushed back without end (a 14-day task done 10 days ago shown « in 13 days »). Decisions
(a) to (c) of the todo item « Les calculs de tâches sont incorrectes »:

  (a) completing a task that FREEZES writes that day as present (source `completion`);
  (b) a day with no row counts present, in every absence computation;
  (c) at app opening the recent uncertain days are asked as a RESOLVE_PRESENCE prompt.

PATHS that write a completion, and what each test covers:
  (1) POST /tasks/{id}/complete ......................................... COVERED
  (2) POST /tasks/{id}/complete-collective .............................. COVERED
  (3) /sync INSERT on task_completions (offline, possibly backdated) .... COVERED
  (4) PUT /completions/{id} and /sync UPDATE (date edit) ...... not covered: they do not
      write presence (only a new completion does), by decision; the interval recompute
      they trigger shares the counting function tested in (b).
PATHS that count absent days: get_absent_days_map (GET /tasks) and
completions._recompute_inferred_interval are covered here; retard_history._absent_days in
test_retard_timeline.py; count_days_between purely, below.
  non couvert : count_absent_days_since, only read by the check-in's module proposal
  (a threshold on confirmed absences, same rule as the other counters).

No wall clock in the assertions: every date is derived from `today_local()`.
"""

from __future__ import annotations

import uuid
from datetime import date, datetime, time, timedelta, timezone

import pytest

from app.services.presence import (
    TZ_LOCAL,
    count_days_between,
    local_day,
    today_local,
)
from tests.presence_helpers import (
    FIXED_TS, absent_days_of, at, home, new_task, prepare, put_days, rows,
)

# --- pure counting -----------------------------------------------------------------------


def test_count_days_between_excludes_both_bounds():
    today = today_local()
    since = today - timedelta(days=8)
    days = [since, since + timedelta(days=1), today - timedelta(days=1), today]
    assert count_days_between(days, since, today) == 2
    assert count_days_between([], since, today) == 0
    assert count_days_between(days, today, today) == 0


def test_local_day_is_the_paris_day():
    # 23:30 UTC in winter is 00:30 the next day in Paris; naive is read as UTC.
    d = date(2026, 1, 10)
    assert local_day(datetime(2026, 1, 10, 23, 30, tzinfo=timezone.utc)) == date(2026, 1, 11)
    assert local_day(datetime(2026, 1, 10, 23, 30)) == date(2026, 1, 11)
    assert local_day(datetime(2026, 1, 10, 10, 0, tzinfo=timezone.utc)) == d
    assert TZ_LOCAL is not None


# --- (b) a day without a row is present --------------------------------------------------


@pytest.mark.asyncio
async def test_silent_days_do_not_freeze_only_declared_absences_do(client):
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

        # Nothing declared for the 9 days since: nothing frozen.
        assert await absent_days_of(client, h, task_id) == 0

        # Three declared absences count, and only those.
        absent = {today - timedelta(days=d): "absent" for d in (2, 3, 4)}
        await put_days(client, h, absent)
        assert await absent_days_of(client, h, task_id) == 3


@pytest.mark.asyncio
async def test_a_foyer_with_freeze_off_never_freezes(client):
    async with home() as h:
        ctx = await prepare(h, freeze_on=False)
        task_id = await new_task(client, h, ctx)
        today = today_local()
        r = await client.post(
            f"/api/tasks/{task_id}/complete", headers=h.headers(0),
            json={"completed_at": at(today - timedelta(days=6))},
        )
        assert r.status_code == 201
        await put_days(client, h, {today - timedelta(days=2): "absent"})
        assert await absent_days_of(client, h, task_id) == 0


@pytest.mark.asyncio
async def test_inferred_interval_subtracts_declared_absences_only(client):
    async with home() as h:
        ctx = await prepare(h)
        r = await client.post(
            "/api/tasks", headers=h.headers(0),
            json={
                "title": "uncertain", "assigned_to_ids": [str(h.user_ids[0])],
                "recurrence_rule": {"type": "uncertain"}, "context_ids": [ctx],
            },
        )
        assert r.status_code == 201, r.text
        task_id = r.json()["id"]
        today = today_local()
        first, second = today - timedelta(days=12), today - timedelta(days=2)
        for day in (first, second):
            r = await client.post(
                f"/api/tasks/{task_id}/complete", headers=h.headers(0),
                json={"completed_at": at(day)},
            )
            assert r.status_code == 201, r.text

        async def interval() -> float:
            r = await client.get(f"/api/tasks/{task_id}", headers=h.headers(0))
            return r.json()["inferred_interval_days"]

        # Ten days apart, nothing declared: the days between were home, the rhythm is 10.
        assert await interval() == pytest.approx(10)

        # Four declared absences between the two completions are not part of the rhythm.
        between = [first + timedelta(days=d) for d in (2, 3, 4, 5)]
        await put_days(client, h, {d: "absent" for d in between})
        r = await client.put(
            f"/api/completions/{(await client.get('/api/completions', headers=h.headers(0))).json()[0]['id']}",
            headers=h.headers(0), json={"completed_at": at(second)},
        )
        assert r.status_code == 200, r.text  # a date edit recomputes the interval
        assert await interval() == pytest.approx(6)


# --- (a) validating a freezing task proves the day was present ---------------------------


@pytest.mark.asyncio
@pytest.mark.parametrize("path", ["complete", "complete-collective"])
async def test_rest_completion_of_a_freezing_task_writes_the_day_present(client, path):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        day = today_local() - timedelta(days=5)
        body = {"completed_at": at(day)}
        if path == "complete-collective":
            body["participant_user_ids"] = [str(h.user_ids[0])]
        r = await client.post(f"/api/tasks/{task_id}/{path}", headers=h.headers(0), json=body)
        assert r.status_code == 201, r.text
        assert (await rows(h)).get(day) == ("confirmed_present", "completion")


@pytest.mark.asyncio
async def test_completion_of_today_writes_today(client):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        r = await client.post(f"/api/tasks/{task_id}/complete", headers=h.headers(0), json={})
        assert r.status_code == 201, r.text
        status, source = (await rows(h))[today_local()]
        assert (status, source) == ("confirmed_present", "completion")


@pytest.mark.asyncio
async def test_sync_completion_writes_the_day_present_even_backdated(client):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        day = today_local() - timedelta(days=4)
        op = {
            "client_op_id": str(uuid.uuid4()), "table": "task_completions",
            "operation": "INSERT", "row_id": str(uuid.uuid4()),
            "data": {
                "task_id": task_id, "completed_by": str(h.user_ids[0]),
                "completed_at": at(day),
            },
            "client_timestamp": FIXED_TS,
        }
        r = await client.post(
            "/api/sync", headers=h.headers(0),
            json={"device_id": str(uuid.uuid4()), "last_server_version": 0, "changes": [op]},
        )
        assert r.status_code == 200, r.text
        assert not r.json()["conflicts"], r.json()
        assert (await rows(h)).get(day) == ("confirmed_present", "completion")


@pytest.mark.asyncio
async def test_completion_of_a_task_that_does_not_freeze_writes_nothing(client):
    async with home() as h:
        ctx = await prepare(h, freezes=False)  # « keeps going without us »
        task_id = await new_task(client, h, ctx)
        r = await client.post(
            f"/api/tasks/{task_id}/complete", headers=h.headers(0),
            json={"completed_at": at(today_local() - timedelta(days=3))},
        )
        assert r.status_code == 201, r.text
        assert await rows(h) == {}


@pytest.mark.asyncio
async def test_completion_overrides_a_declared_absence_but_keeps_a_present_row(client):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        today = today_local()
        absent_day, present_day = today - timedelta(days=6), today - timedelta(days=3)
        await put_days(client, h, {absent_day: "absent", present_day: "present"})

        for day in (absent_day, present_day):
            r = await client.post(
                f"/api/tasks/{task_id}/complete", headers=h.headers(0),
                json={"completed_at": at(day)},
            )
            assert r.status_code == 201, r.text

        found = await rows(h)
        # The declared absence is switched: somebody did the work on site that day.
        assert found[absent_day] == ("confirmed_present", "completion")
        # A present row keeps its own source (manual is the better evidence).
        assert found[present_day] == ("confirmed_present", "manual")


@pytest.mark.asyncio
async def test_completion_uses_the_paris_day(client):
    async with home() as h:
        ctx = await prepare(h)
        task_id = await new_task(client, h, ctx)
        utc_day = today_local() - timedelta(days=20)
        late_evening_utc = datetime.combine(utc_day, time(23, 30), tzinfo=timezone.utc)
        r = await client.post(
            f"/api/tasks/{task_id}/complete", headers=h.headers(0),
            json={"completed_at": late_evening_utc.isoformat()},
        )
        assert r.status_code == 201, r.text
        assert local_day(late_evening_utc) in await rows(h)
