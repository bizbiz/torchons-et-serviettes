"""Regles ancrees sur le calendrier : `anniversary` et `calendar`.

Extrait de recurrence.py (pure reorganisation). Fonctions pures, sans horloge :
la fenetre orange et `now` arrivent en parametres, car ils dependent de
`compute_nominal_interval_days` et du `datetime` que recurrence.py porte.
Mirrored in TaskUrgencyCalculator.kt.
"""

from __future__ import annotations

import calendar as _calendar
from datetime import date, datetime, timedelta, timezone


def add_months(d: date, months: int) -> date:
    """`d` plus `months` calendar months, the day clamped to the month's end.

    Same semantics as `LocalDate.plusMonths` in Kotlin: 31 Jan + 1 -> 28/29 Feb.
    """
    y, m = divmod(d.month - 1 + months, 12)
    year, month = d.year + y, m + 1
    return date(year, month, min(d.day, _calendar.monthrange(year, month)[1]))


def anniversary_due(n: int, window_days: int, first: date, last: date) -> date:
    """Due date of an `anniversary` rule: anchored on the FIRST completion.

    Occurrences are `first + k * every_n_months` (k >= 1), each computed from
    the anchor so a 31st does not decay to the 28th. The due one is the
    earliest occurrence the LAST completion has not honoured; a completion
    honours an occurrence when made on or after its orange window opens, i.e.
    while the task is shown orange or red. Doing it late therefore never moves
    the next one: no drift, which `interval: 365` cannot promise.

    Pure, no clock. Mirrored by `nextAnniversaryDue` in TaskUrgencyCalculator.kt.
    """
    window = timedelta(days=window_days)
    # Start near the last completion rather than at k=1: a monthly rule
    # anchored ten years ago would otherwise walk 120 occurrences.
    months_between = (last.year - first.year) * 12 + (last.month - first.month)
    k = max(1, months_between // n)
    while k > 1 and add_months(first, (k - 1) * n) - window > last:
        k -= 1
    while add_months(first, k * n) - window <= last:
        k += 1
    return add_months(first, k * n)


def calendar_due(
    rule: dict,
    last_completed: datetime | None,
    now: datetime,
    window_days: int,
) -> datetime | None:
    """Due date of a `calendar` rule (the body of `next_due` for that type)."""
    # Ancrage CALENDAIRE : l'echeance ne depend pas de la derniere
    # completion, c'est toute sa raison d'etre. Faire ses impots en juin
    # ne deplace pas l'echeance de l'an prochain.
    months = rule.get("months") or [1]
    day = rule.get("day", 1)
    # now.year + 2: a deadline honoured early may push to the year after next
    # (yearly task done on 30 Dec for 1 Jan).
    candidates = sorted(
        datetime(y, m, day, tzinfo=timezone.utc)
        for y in range(now.year - 1, now.year + 3)
        for m in months
    )
    # La derniere echeance PASSEE fait foi tant qu'elle n'est pas honoree ;
    # une fois honoree, on vise la suivante. Sans ca, une tache faite le
    # jour meme repasserait due immediatement.
    # A completion honours a deadline as soon as its orange window is open,
    # i.e. while the task is shown orange: done on 10 May for the 15th, it
    # must not turn red on the 16th. Same rule as next_anniversary_due.
    window = timedelta(days=window_days)
    past = [d for d in candidates if d <= now]
    start = max(past) if past else now
    for d in candidates:
        if d < start:
            continue
        if last_completed is None or last_completed < d - window:
            return d
    return None
