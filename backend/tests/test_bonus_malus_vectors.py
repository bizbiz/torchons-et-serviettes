"""The bonus/malus formula says the same thing on the server and in the app.

The app keeps its own copy (`BonusMalus.kt`) because the points line must be right offline.
Both sides are checked against one table, `shared/test-vectors/bonus_malus.json`;
`BonusMalusTest.kt` reads the same file on the JVM.

Not covered: the database reads of `compute_bonus_malus_for_completion` (which completions
count, soft-deleted ones skipped) and `compute_base_points_for_task`; this file checks the
formula only, from the values those reads would hand it.
"""

from __future__ import annotations

import json
import math
from datetime import date, datetime as real_datetime, timezone
from pathlib import Path

import pytest

from app.models.enums import TaskTolerance
from app.models.foyer_bonus_config import FoyerBonusConfig
from app.services import recurrence
from app.services.bonus_malus import (
    apply_multiplier_to_points,
    compute_multiplier,
    resolve_stored_reason_and_mult,
)

VECTORS = (
    Path(__file__).resolve().parents[2] / "shared/test-vectors/bonus_malus.json"
)
TABLE = json.loads(VECTORS.read_text(encoding="utf-8"))
CASES = TABLE["cases"]
DEFAULT_CONFIG = TABLE["default_config"]


def _dt(iso: str | None) -> real_datetime | None:
    return None if iso is None else real_datetime.fromisoformat(iso)


def _frozen_datetime(now: date):
    """`datetime` as the recurrence module sees it, with `now()` pinned to `now` (UTC midnight).

    `isinstance` must keep answering for real datetimes: compute_due_date tests its result.
    """

    class _Meta(type):
        def __instancecheck__(cls, obj):
            return isinstance(obj, real_datetime)

    class _Frozen(real_datetime, metaclass=_Meta):
        @classmethod
        def now(cls, tz=None):
            return real_datetime(now.year, now.month, now.day, tzinfo=tz or timezone.utc)

    return _Frozen


def _config(overrides: dict | None) -> FoyerBonusConfig:
    return FoyerBonusConfig(**{**DEFAULT_CONFIG, **(overrides or {})})


def test_default_config_is_the_model_defaults():
    """The table's defaults, the model's column defaults and Kotlin's BonusConfig() agree."""
    columns = FoyerBonusConfig.__table__.c
    for name, expected in DEFAULT_CONFIG.items():
        assert columns[name].default.arg == pytest.approx(expected), name


@pytest.mark.parametrize("case", CASES, ids=lambda c: c["name"])
def test_server_formula_matches_table(case, monkeypatch):
    now = date.fromisoformat(case["now"])
    monkeypatch.setattr(recurrence, "datetime", _frozen_datetime(now))

    result = compute_multiplier(
        recurrence_rule=case["rule"],
        tolerance=TaskTolerance(case["tolerance"]),
        last_completed_before_this=_dt(case["last_before"]),
        first_completed_before_this=_dt(case["first_before"]),
        completion_count_before_this=case["count_before"],
        completed_at=_dt(case["completed_at"]),
        config=_config(case.get("config")),
    )

    # What `completion_preview` does with the result.
    base = case["base_points"]
    reason, multiplier = resolve_stored_reason_and_mult(base, result)
    effective = apply_multiplier_to_points(base, result)
    n = max(1, case["participants"])
    final = math.ceil(effective / n) if effective > 0 else 0

    expect = case["expect"]
    assert reason.value == expect["reason"]
    assert multiplier == pytest.approx(expect["multiplier"], abs=1e-9)
    assert result.days_early == expect["days_early"]
    assert result.days_late == expect["days_late"]
    assert final == expect["final_points"]


def test_table_covers_every_living_rule_type():
    seen = {c["rule"]["type"] for c in CASES if c["rule"]}
    assert seen == set(recurrence.LIVING_RULE_TYPES)
