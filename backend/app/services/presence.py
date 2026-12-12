"""Service presence — helpers pour le home freeze v2.

Fournit les fonctions de comptage des jours absents depuis la table
presence_days. Utilisees par le calcul d'urgence (suggestions, projection)
pour decaler effective_today.

Convention (decidee le 2026-12-12) : SEUL un jour `confirmed_absent` gele.
Un jour sans ligne compte PRESENT. Avant cette date, un jour sans ligne
comptait absent : un foyer dont plus personne n'enregistrait de presence
voyait ses taches "sur place" repoussees sans fin (draps de 14 j faits il y
a 10 j affiches "dans 13 j"). La question "etiez-vous absents ?" posee a
l'ouverture (services/presence_question.py) sert a declarer les jours
incertains ; une validation de tache qui gele ecrit sa propre journee comme
presente (`record_presence_from_completion`).
"""

from __future__ import annotations

import uuid
from datetime import date, datetime, timedelta, timezone
from typing import Iterable

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.completion import TaskCompletion
from app.models.foyer import Foyer
from app.models.presence_day import PresenceDay
from app.models.task import Task
from app.services.task_flags import task_ids_freezing_when_away
from app.utils.row_lock import lock_key, presence_key

# Timezone de reference pour la granularite jour.
# Hardcode Europe/Paris — app couple FR, pas de multi-timezone.
try:
    from zoneinfo import ZoneInfo
    TZ_LOCAL = ZoneInfo("Europe/Paris")
except (ImportError, KeyError):
    # Fallback UTC+2 (CEST, heure d'ete Paris — acceptable pour un jour calendaire)
    TZ_LOCAL = timezone(timedelta(hours=2))

#: Source of a presence row written because a freezing task was completed.
SOURCE_COMPLETION = "completion"


def today_local() -> date:
    """Date du jour en Europe/Paris."""
    return datetime.now(TZ_LOCAL).date()


def local_day(moment: datetime) -> date:
    """The Europe/Paris calendar day of `moment` (naive datetimes are read as UTC)."""
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.astimezone(TZ_LOCAL).date()


def count_days_between(days: Iterable[date], since_date: date, until_date: date) -> int:
    """How many of `days` fall strictly between since_date and until_date.

    The one counting rule shared by every absence computation (tasks list,
    inferred interval): the window is (since_date, until_date), both excluded.
    """
    start = since_date + timedelta(days=1)
    return sum(1 for d in days if start <= d < until_date)


async def count_absent_days_since(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    since_date: date,
    until_date: date,
) -> int:
    """Compte le nombre de jours confirmed_absent dans presence_days entre
    since_date (exclus) et until_date (exclus).

    Les jours sans ligne (incertains / non resolus) ne comptent PAS : ils sont
    presents tant que personne n'a declare une absence.

    Utilisation typique :
    - since_date = date de la derniere completion de la tache
    - until_date = today
    """
    start = since_date + timedelta(days=1)
    if start >= until_date:
        return 0

    result = await session.execute(
        select(func.count(PresenceDay.id)).where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date >= start,
            PresenceDay.date < until_date,
            PresenceDay.status == "confirmed_absent",
        )
    )
    return result.scalar() or 0


async def get_absent_days_map(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    since_dates: dict[uuid.UUID, date],
    until_date: date,
) -> dict[uuid.UUID, int]:
    """Version batch : compte les jours absents pour plusieurs taches.

    since_dates = {task_id: date_derniere_completion}
    Retourne {task_id: nb_jours_absents} ; seuls les jours confirmed_absent
    comptent (un jour sans ligne est present).

    Optimise pour eviter N queries — charge tous les presence_days pertinents
    en une seule requete.
    """
    if not since_dates:
        return {}

    # Trouver la plus ancienne date de reference
    min_date = min(since_dates.values())
    start = min_date + timedelta(days=1)

    if start >= until_date:
        return {tid: 0 for tid in since_dates}

    # Charger tous les jours absents confirmes dans la fenetre globale
    result = await session.execute(
        select(PresenceDay.date).where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date >= start,
            PresenceDay.date < until_date,
            PresenceDay.status == "confirmed_absent",
        )
    )
    absent_dates: set[date] = {row[0] for row in result.all()}

    return {
        task_id: count_days_between(absent_dates, since, until_date)
        for task_id, since in since_dates.items()
    }


async def compute_absent_days_for_tasks(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    tasks: Iterable[Task],
    until_date: date | None = None,
) -> dict[uuid.UUID, int]:
    """Calcule en batch le nombre de jours absents par tache pour la
    propagation du home freeze v2 cote client.

    Pour chaque tache :
    - Renvoie 0 si foyer.home_freeze_enabled = False
    - Renvoie 0 si aucun contexte de la tache ne la fait geler
    - Sinon, compte les jours confirmed_absent entre la derniere completion
      (ou created_at si jamais faite) et `until_date` (exclus). Les jours
      sans ligne presence_day comptent comme presents.

    Utilise pour exposer `absent_days_since_last_completion` sur les reponses
    GET /api/tasks afin que le frontend Android decale `today` localement
    dans TaskUrgencyCalculator.
    """
    if until_date is None:
        from datetime import datetime, timezone
        until_date = datetime.now(timezone.utc).date()

    task_list = list(tasks)
    result_map: dict[uuid.UUID, int] = {t.id: 0 for t in task_list}
    if not task_list:
        return result_map

    # 1. Foyer freeze activated ?
    foyer_r = await session.execute(
        select(Foyer.home_freeze_enabled).where(Foyer.id == foyer_id)
    )
    if not bool(foyer_r.scalar() or False):
        return result_map

    # 2. Quelles taches gelent ? Resolu depuis leurs CONTEXTES : il faut de la
    # presence, et le besoin ne doit pas monter tout seul. Cf task_flags.
    gelantes = await task_ids_freezing_when_away(session, [t.id for t in task_list])
    eligible_tasks = [t for t in task_list if t.id in gelantes]
    if not eligible_tasks:
        return result_map

    # 3. Last completion date per task (fallback: created_at.date())
    task_ids = [t.id for t in eligible_tasks]
    comp_r = await session.execute(
        select(
            TaskCompletion.task_id,
            func.max(TaskCompletion.completed_at).label("last_at"),
        )
        .where(
            TaskCompletion.task_id.in_(task_ids),
            TaskCompletion.deleted_at.is_(None),
        )
        .group_by(TaskCompletion.task_id)
    )
    last_completion_by_task: dict[uuid.UUID, date] = {}
    for row in comp_r.all():
        last_completion_by_task[row[0]] = row[1].date()

    since_dates: dict[uuid.UUID, date] = {}
    for t in eligible_tasks:
        since = last_completion_by_task.get(t.id)
        if since is None:
            # Jamais faite : on part de created_at.date()
            since = t.created_at.date() if t.created_at else until_date
        since_dates[t.id] = since

    # 4. Batch absent count via get_absent_days_map
    absent_map = await get_absent_days_map(
        session, foyer_id, since_dates, until_date
    )
    for tid, n in absent_map.items():
        if n > 0:
            result_map[tid] = n

    return result_map


async def load_freeze_context(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    tasks: Iterable[Task],
    last_completion_map: dict[uuid.UUID, datetime | None],
    today: date,
) -> tuple[bool, dict[uuid.UUID, bool], dict[uuid.UUID, int]]:
    """Charge le contexte home freeze v2 partage par /suggestions et /retard.

    Retourne (freeze_enabled, freezes_by_task, absent_days_map) pour que les
    deux surfaces appliquent compute_effective_today de facon strictement
    identique. Centralise la logique auparavant dupliquee dans gamification et
    projection : c'est la source unique de la definition "en retard" cote foyer.

    `last_completion_map` = {task_id: derniere completion (datetime) ou None}.
    Le fallback pour une tache jamais faite est created_at.date().
    """
    task_list = list(tasks)
    foyer_result = await session.execute(select(Foyer).where(Foyer.id == foyer_id))
    foyer = foyer_result.scalar_one_or_none()
    freeze_enabled = foyer.home_freeze_enabled if foyer else False
    if not freeze_enabled:
        return False, {}, {}

    # Quelles taches gelent, par ID. L'ancien map etait indexe par category_id
    # et chaque appelant devait refaire `map.get(task.category_id)` : une
    # indirection de plus, et une occasion de plus de se tromper de cle.
    gelantes = await task_ids_freezing_when_away(session, [t.id for t in task_list])
    freezes_by_task: dict[uuid.UUID, bool] = {t.id: t.id in gelantes for t in task_list}

    since_dates: dict[uuid.UUID, date] = {}
    for t in task_list:
        if freezes_by_task.get(t.id, False):
            lc = last_completion_map.get(t.id)
            since = lc.date() if lc else (t.created_at.date() if t.created_at else today)
            since_dates[t.id] = since

    absent_days_map: dict[uuid.UUID, int] = {}
    if since_dates:
        absent_days_map = await get_absent_days_map(session, foyer_id, since_dates, today)

    return freeze_enabled, freezes_by_task, absent_days_map


async def get_absent_dates(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    since_date: date,
    until_date: date,
) -> set[date]:
    """Retourne les dates explicitement confirmed_absent (foyer-level) dans
    la fenetre [since_date, until_date] inclusive.

    Meme convention que count_absent_days_since / get_absent_days_map : les
    jours sans ligne presence_day ne sont PAS absents. Sert au gel des
    streaks, ou un jour incertain casse le streak comme un jour ordinaire
    sans completion (incite l'user a resoudre via la question de presence).
    """
    if since_date > until_date:
        return set()
    result = await session.execute(
        select(PresenceDay.date).where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date >= since_date,
            PresenceDay.date <= until_date,
            PresenceDay.status == "confirmed_absent",
        )
    )
    return {row[0] for row in result.all()}


async def seed_initial_presence(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    days: int = 360,
    today: date | None = None,
) -> int:
    """Pre-remplit `presence_days` avec `days` jours confirmed_present a la
    creation d'un foyer (today inclus, en remontant).

    Historique : tant qu'un jour sans ligne comptait absent, un foyer neuf
    qui n'avait jamais fait de check-in WiFi voyait ses taches requires_home
    paraitre jamais en retard (dogfood 2026-05-16, "Aspirateur dans 6j"), et
    cette presence par defaut etait la rustine. Depuis le 2026-12-12 un jour
    sans ligne compte present : le seed n'est plus necessaire au calcul, il
    reste pour que le calendrier d'un foyer neuf soit rempli et que
    `_find_uncertain_days` (qui s'arrete sans historique) ait un point de
    depart.

    Source dediee "foyer_init" (vs "manual"/"auto_wifi") pour l'audit.
    Idempotent : n'insere pas un (foyer, date) deja present.
    Retourne le nombre de lignes inserees.
    """
    if days <= 0:
        return 0
    ref = today or date.today()
    start = ref - timedelta(days=days - 1)
    existing = {
        row[0]
        for row in (
            await session.execute(
                select(PresenceDay.date).where(
                    PresenceDay.foyer_id == foyer_id,
                    PresenceDay.date >= start,
                    PresenceDay.date <= ref,
                )
            )
        ).all()
    }
    inserted = 0
    for offset in range(days):
        d = ref - timedelta(days=offset)
        if d in existing:
            continue
        session.add(
            PresenceDay(
                foyer_id=foyer_id,
                date=d,
                status="confirmed_present",
                source="foyer_init",
            )
        )
        inserted += 1
    return inserted


async def record_presence_from_completion(
    session: AsyncSession,
    foyer_id: uuid.UUID,
    task_id: uuid.UUID,
    completed_at: datetime,
) -> bool:
    """Someone did a task that needs a presence: that day, the household was home.

    Called by both completion writers (REST `complete` / `complete-collective`
    and the /sync INSERT, which can be offline and backdated). Writes the
    Europe/Paris day of `completed_at` as `confirmed_present`, source
    `completion`, but only for a task that freezes during an absence
    (task_flags.task_ids_freezing_when_away): a task that does not need anyone
    on site proves nothing about presence.

    Existing row of that day:
    - `confirmed_present`: left alone, source included (nothing is gained by
      rewriting it, and a manual or Wi-Fi source is the better evidence);
    - `confirmed_absent`: switched to present. A completion of a task that
      needs somebody on site is a better proof than an absence declared (or
      guessed) for the same day, and the freeze must not swallow a day on
      which the work was visibly done.

    A day later than today (a clock ahead of the server, a wrong date) is not
    written. Returns True when a row was inserted or changed.
    """
    day = local_day(completed_at)
    if day > today_local():
        return False
    if task_id not in await task_ids_freezing_when_away(session, [task_id]):
        return False

    # Same lock as PUT /presence, check-in and the prompt answer: one writer per foyer.
    await lock_key(session, presence_key(foyer_id))
    row = (await session.execute(
        select(PresenceDay).where(
            PresenceDay.foyer_id == foyer_id,
            PresenceDay.date == day,
        )
    )).scalar_one_or_none()
    if row is None:
        session.add(PresenceDay(
            foyer_id=foyer_id,
            date=day,
            status="confirmed_present",
            source=SOURCE_COMPLETION,
        ))
        return True
    if row.status == "confirmed_absent":
        row.status = "confirmed_present"
        row.source = SOURCE_COMPLETION
        return True
    return False
