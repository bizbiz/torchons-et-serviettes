"""`monthly_variable`: the delay is the one of the month of the LAST completion.

Decided 2026-12-14. Perimeter: `monthly_variable_days` and the `monthly_variable`
branch of `next_due` / `compute_due_date` (pure functions, no database).

Paths by which the invariant "delay = month of the last completion" can break:
- the branch reads `now.month` instead: covered by the first two tests (June
  completion, July clock; the same due date before and after the month change);
- the month is read in local time, not UTC: covered by `test_month_is_read_in_utc`;
- the month has no entry: covered by the mean and the 30-day fallback tests;
- the old fallback "1st of the next listed month" comes back: same two tests
  (a missing month must give last + mean, never a 1st-of-month date);
- `compute_multiplier` cycle interval: not covered here, covered by
  shared/test-vectors/bonus_malus.json (test_bonus_malus_vectors.py);
- Kotlin twins: not covered here, covered by BonusMalusTest.kt and the same table;
- `interval_hours` (maintenance rate) keeps the current month on purpose: not
  covered, unchanged by this rule.
"""

from datetime import date, datetime, timedelta, timezone

from app.services import recurrence
from app.services.recurrence import compute_due_date, monthly_variable_days

RULE = {
    "type": "monthly_variable",
    "days_per_month": {**{str(m): 30 for m in range(1, 13)}, "6": 14, "7": 3},
}


def _utc(y, m, d, h=12):
    return datetime(y, m, d, h, tzinfo=timezone.utc)


def test_due_date_uses_the_month_of_the_last_completion():
    # Done 25 June (14 days in June, 3 in July): due 9 July.
    assert compute_due_date(RULE, _utc(2026, 6, 25)) == date(2026, 7, 9)


def test_due_date_does_not_jump_at_the_month_change(monkeypatch):
    last = _utc(2026, 6, 25)

    class _Meta(type):
        # compute_due_date tests its result with isinstance(nd, datetime).
        def __instancecheck__(cls, obj):
            return isinstance(obj, datetime)

    class _Clock(datetime, metaclass=_Meta):
        current = datetime(2026, 6, 28, 9, tzinfo=timezone.utc)

        @classmethod
        def now(cls, tz=None):
            return cls.current

    monkeypatch.setattr(recurrence, "datetime", _Clock)
    before = compute_due_date(RULE, last)
    _Clock.current = datetime(2026, 7, 2, 9, tzinfo=timezone.utc)
    assert compute_due_date(RULE, last) == before == date(2026, 7, 9)


def test_completion_in_july_uses_the_july_delay():
    assert compute_due_date(RULE, _utc(2026, 7, 5)) == date(2026, 7, 8)


def test_month_is_read_in_utc():
    # 23:30 on 30 June at UTC-2 is 01:30 UTC on 1 July: the July delay applies.
    local = datetime(2026, 6, 30, 23, 30, tzinfo=timezone(timedelta(hours=-2)))
    assert monthly_variable_days(RULE, local) == 3


def test_missing_month_falls_back_on_the_integer_mean():
    rule = {"type": "monthly_variable", "days_per_month": {"6": 10, "7": 21}}
    assert monthly_variable_days(rule, _utc(2026, 5, 25)) == 15  # floor of 15.5
    assert compute_due_date(rule, _utc(2026, 5, 25)) == date(2026, 6, 9)


def test_no_entry_at_all_is_30_days():
    rule = {"type": "monthly_variable", "days_per_month": {}}
    assert monthly_variable_days(rule, _utc(2026, 5, 25)) == 30
    assert compute_due_date(rule, _utc(2026, 5, 25)) == date(2026, 6, 24)
