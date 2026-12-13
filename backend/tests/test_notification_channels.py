"""Every push names its Android channel, and the three newer switches mute their own push.

Channel ids are the contract with the app (app/services/push_channels.py, answered by
NotificationChannels.kt). Firebase is stubbed: each multicast is captured with its channel id.

Covered: `notif_revote`, `notif_revote_answered`, `notif_today_announcement` off -> no push;
channel of the re-vote request, the re-vote answer, the grouped announcement, the 12/16/20 h
reminder, the three completion buckets (REST path) and both /sync branches (solo, with me).
Not covered: the daily and overdue reminders, which the phone's own workers post (no push).
"""

from __future__ import annotations

import uuid
from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import pytest
import pytest_asyncio
from sqlalchemy import delete, update

from app.services import delegation_push as dp
from app.services import push, push_channels as ch
from tests import today_helpers as th
from tests.module_helpers import house
from tests.test_revote_answer import _request, _resolve
from tests.test_revote_push import _ask, _task, listening_house


@pytest.fixture
def sent(monkeypatch):
    """The multicasts sent, as (tokens, channel id or None, title)."""
    import firebase_admin
    from firebase_admin import messaging

    captured = []

    def fake_send(message):
        tokens = list(message.tokens or []) + list(message.fids or [])
        channel = message.android.notification.channel_id if message.android else None
        captured.append((tokens, channel, message.notification.title))
        return SimpleNamespace(success_count=len(tokens), failure_count=0, responses=[])

    monkeypatch.setattr(firebase_admin, "_apps", {"[DEFAULT]": object()})
    monkeypatch.setattr(messaging, "send_each_for_multicast", fake_send)
    return captured


async def _set(user_id, **flags):
    from app.database import async_session
    from app.models.user_settings import UserSettings
    from app.utils.user_settings import get_or_create_user_settings

    async with async_session() as session:
        await get_or_create_user_settings(session, uuid.UUID(str(user_id)))
        await session.execute(
            update(UserSettings).where(UserSettings.user_id == uuid.UUID(str(user_id))).values(**flags)
        )
        await session.commit()


def test_channel_ids_are_the_shared_contract():
    assert {
        ch.REMINDERS_DAILY, ch.REMINDERS_OVERDUE, ch.REMINDERS_TODAY, ch.ACTIVITY_SOLO,
        ch.ACTIVITY_WITH_ME, ch.ACTIVITY_WITHOUT_ME, ch.REQUESTS_ASSIGNED, ch.REQUESTS_REVOTE,
        ch.REQUESTS_REVOTE_ANSWERED,
    } == {
        "reminders_daily", "reminders_overdue", "reminders_today", "activity_solo",
        "activity_with_me", "activity_without_me", "requests_assigned", "requests_revote",
        "requests_revote_answered",
    }


async def test_new_switches_default_on_and_travel_through_the_api(client):
    async with house() as h:
        got = (await client.get("/api/settings", headers=h.headers(0))).json()
        for key in ("notif_today_announcement", "notif_revote", "notif_revote_answered"):
            assert got[key] is True
        r = await client.put("/api/settings", json={"notif_revote": False}, headers=h.headers(0))
        assert r.status_code == 200 and r.json()["notif_revote"] is False
        assert r.json()["notif_revote_answered"] is True


async def test_revote_request_channel_and_switch(client, sent):
    async with listening_house() as h:
        await _ask(client, h, h.task_id, "effort")
        assert [(c, t) for _, c, t in sent] == [(ch.REQUESTS_REVOTE, "Demande de revote")]
        sent.clear()
        await _set(h.user_ids[1], notif_revote=False)
        await _ask(client, h, await _task(h, "Autre tâche"), "effort")  # the first request is pending
        assert sent == []


async def test_revote_answer_channel_and_switch(client, sent):
    async with listening_house() as h:
        pid = (await _request(client, h, h.task_id, "effort"))["prompt_id"]
        sent.clear()
        await _resolve(client, h, pid, "DISMISSED")
        assert [c for _, c, _ in sent] == [ch.REQUESTS_REVOTE_ANSWERED]
        sent.clear()
        await _set(h.user_ids[0], notif_revote_answered=False)
        pid = (await _request(client, h, h.task_id, "effort"))["prompt_id"]
        sent.clear()
        await _resolve(client, h, pid, "DISMISSED")
        assert sent == []


# --- « À faire aujourd'hui » -----------------------------------------------------------------


@pytest_asyncio.fixture
async def today_house(client):
    await th.seed_household()
    yield
    await th.drop_household_tokens()


def _after_window() -> datetime:
    return datetime.now(timezone.utc) + dp.ANNOUNCE_QUIET_WINDOW + timedelta(seconds=1)


async def test_announcement_and_reminder_channels(client, sent, today_house):
    from app.database import async_session

    await th.delegate(client, await th.new_task(client, "Plantes", [th.ALICE, th.BOB]), [th.BOB])
    async with async_session() as session:
        await dp.announce_due_delegations(session, now=_after_window())
    assert [c for _, c, _ in sent] == [ch.REQUESTS_ASSIGNED]
    sent.clear()
    async with async_session() as session:
        await dp.send_today_reminders(session, now=_after_window() + timedelta(hours=2))
    assert [c for _, c, _ in sent] == [ch.REMINDERS_TODAY]


async def test_announcement_follows_the_personal_switch(client, sent, today_house):
    from app.database import async_session

    await th.delegate(client, await th.new_task(client, "Lit", [th.ALICE, th.BOB]), [th.BOB])
    await _set(th.BOB, notif_today_announcement=False)
    async with async_session() as session:
        await dp.announce_due_delegations(session, now=_after_window())
    assert sent == []
    # Muted announcements are dropped, never delivered later once the switch comes back on.
    await _set(th.BOB, notif_today_announcement=True)
    async with async_session() as session:
        await dp.announce_due_delegations(session, now=_after_window() + timedelta(hours=1))
    assert sent == []


# --- Completions ---------------------------------------------------------------------------


def _channel_by_token(captured) -> dict:
    """Each multicast may coalesce several recipients: one entry per token."""
    return {token: channel for tokens, channel, _ in captured for token in tokens}


async def test_rest_completion_channel_follows_the_bucket(sent):
    from app.database import async_session
    from app.models.notification import NotificationToken
    from app.models.task import Task

    async with house(members=3) as h:
        tokens = {}
        async with async_session() as session:
            for uid in h.user_ids:
                tokens[uid] = f"pytest-channel-{uuid.uuid4().hex}"
                session.add(NotificationToken(user_id=uid, fcm_token=tokens[uid]))
            await session.commit()
        for uid in h.user_ids:
            await _set(
                uid, notif_solo=True, notif_collective_with_me=True, notif_collective_without_me=True,
            )
        completer, with_me, outside = h.user_ids
        try:
            async with async_session() as session:
                task = await session.get(Task, h.task_id)
                await push.send_completion_event(
                    session, completer_id=completer, participant_ids=[completer], task=task,
                    foyer_id=h.foyer_id,
                )
                solo = _channel_by_token(sent)
                sent.clear()
                await push.send_completion_event(
                    session, completer_id=completer, participant_ids=[completer, with_me], task=task,
                    foyer_id=h.foyer_id,
                )
                collective = _channel_by_token(sent)
        finally:  # the household's cleanup deletes the users: their tokens go first
            async with async_session() as session:
                await session.execute(
                    delete(NotificationToken).where(NotificationToken.user_id.in_(h.user_ids))
                )
                await session.commit()
        assert solo == {tokens[with_me]: ch.ACTIVITY_SOLO, tokens[outside]: ch.ACTIVITY_SOLO}
        assert collective == {
            tokens[with_me]: ch.ACTIVITY_WITH_ME, tokens[outside]: ch.ACTIVITY_WITHOUT_ME,
        }
