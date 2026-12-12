"""The presence question: « were you away on these days? ».

A day without a `presence_days` row is PRESENT for every computation
(services/presence.py), so the freeze only bites on a day somebody declared
absent. This module finds the recent days nobody said anything about
("uncertain days") and hands them to the household as a RESOLVE_PRESENCE
prompt; the answer is written by `api/prompts._handle_resolve_presence`
(`days` map: present / absent), the one mechanism there is.

Two callers create the prompt: the home Wi-Fi check-in
(POST /presence/checkin) and the app opening, Wi-Fi or not
(POST /presence/open-check), which is the only way to ask a household that
has no readable home Wi-Fi.

Moved out of api/presence.py on 2026-12-12 (size ceiling), with one change:
the window.
"""

from __future__ import annotations

import uuid
from datetime import date, datetime, timedelta, timezone

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.enums import PromptResolution, PromptType
from app.models.presence_day import PresenceDay
from app.models.user_foyer import UserFoyer
from app.models.user_prompt import UserPrompt

#: How far back the question looks: the last 30 days (yesterday included), the
#: size of the calendar the prompt can show. Older gaps stay present; nobody is
#: asked about last spring, and a day that old can only freeze a task whose
#: last completion is older still. With it the question is always in calendar
#: mode; the "simplified" mode of `ensure_resolve_prompt` is kept for prompts
#: already stored.
UNCERTAIN_WINDOW_DAYS = 30

# Above this many days the prompt carries a count, not the list of days.
CALENDAR_MAX_DAYS = 30


async def find_uncertain_days(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    today: date,
    window_days: int = UNCERTAIN_WINDOW_DAYS,
) -> list[date]:
    """Days without a presence row between the last known day and yesterday.

    Bounded to the `window_days` days before `today`. [] when the foyer has no
    presence history at all (nobody is asked to account for the dawn of time)
    or no gap.
    """
    yesterday = today - timedelta(days=1)

    last_confirmed_result = await session.execute(
        select(PresenceDay.date)
        .where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date < today,
        )
        .order_by(PresenceDay.date.desc())
        .limit(1)
    )
    last_confirmed_date = last_confirmed_result.scalar_one_or_none()
    if last_confirmed_date is None:
        return []

    start = max(last_confirmed_date + timedelta(days=1), today - timedelta(days=window_days))
    if start > yesterday:
        return []

    resolved_result = await session.execute(
        select(PresenceDay.date).where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date >= start,
            PresenceDay.date <= yesterday,
        )
    )
    resolved_dates = {row[0] for row in resolved_result.all()}

    uncertain = []
    cursor = start
    while cursor <= yesterday:
        if cursor not in resolved_dates:
            uncertain.append(cursor)
        cursor += timedelta(days=1)
    return uncertain


async def close_stale_presence_prompts(
    session: AsyncSession,
    foyer_id: uuid.UUID,
) -> int:
    """Close the presence prompts that no longer have an object.

    Called ONLY when `find_uncertain_days` returns nothing: it closes on the
    measure that says the question no longer arises, never on a guess.
    Without it a prompt created while days were missing survived their being
    filled in, and the app showed it at every opening.
    """
    pending = (await session.execute(
        select(UserPrompt).where(
            UserPrompt.foyer_id == foyer_id,
            UserPrompt.type == PromptType.RESOLVE_PRESENCE,
            UserPrompt.resolved_at.is_(None),
        )
    )).scalars().all()

    now = datetime.now(timezone.utc)
    for prompt in pending:
        prompt.resolved_at = now
        # ANSWERED, not DISMISSED: the days WERE filled in, by another path.
        # DISMISSED would say the user refused.
        prompt.resolution = PromptResolution.ANSWERED
    if pending:
        await session.flush()
    return len(pending)


async def ensure_resolve_prompt(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    uncertain_days: list[date],
    today: date,
) -> None:
    """One RESOLVE_PRESENCE prompt per active member (unless one is pending).

    A pending prompt is updated with the current uncertain days instead.
    """
    nb = len(uncertain_days)
    mode = "simplified" if nb > CALENDAR_MAX_DAYS else "calendar"

    last_confirmed_date = uncertain_days[0] - timedelta(days=1)

    context = {
        "mode": mode,
        "last_confirmed_date": last_confirmed_date.isoformat(),
    }
    if mode == "calendar":
        context["uncertain_days"] = [d.isoformat() for d in uncertain_days]
    else:
        context["uncertain_days_count"] = nb

    # Active members only (a former member used to receive the question too)
    foyer_users = await session.execute(
        select(UserFoyer.user_id).where(
            UserFoyer.foyer_id == foyer_id, UserFoyer.left_at.is_(None),
        )
    )
    user_ids = [row[0] for row in foyer_users.all()]

    for uid in user_ids:
        existing = (await session.execute(
            select(UserPrompt).where(
                UserPrompt.user_id == uid,
                UserPrompt.foyer_id == foyer_id,
                UserPrompt.type == PromptType.RESOLVE_PRESENCE,
                UserPrompt.resolved_at.is_(None),
            ).limit(1)
        )).scalar_one_or_none()

        if existing is not None:
            # The uncertain days may have changed since the prompt was made.
            existing.context = context
        else:
            session.add(UserPrompt(
                user_id=uid,
                foyer_id=foyer_id,
                type=PromptType.RESOLVE_PRESENCE,
                priority=10,  # max priority
                context=context,
            ))

    await session.flush()
