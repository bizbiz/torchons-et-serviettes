"""Routes presence — systeme hybride WiFi auto + resolution manuelle (v2).

Convention : un jour SANS ligne est PRESENT ; seul un confirmed_absent gele
(services/presence.py). Les jours "incertains" (sans ligne, apres le dernier
jour connu) sont soumis a l'utilisateur par la question RESOLVE_PRESENCE
(services/presence_question.py) pour qu'il declare ses absences.

Le client Android appelle POST /api/presence/checkin quand il detecte le WiFi
maison au lancement de l'app (signal positif uniquement). Le backend :
1. Insere un confirmed_present dans presence_days pour aujourd'hui.
2. Detecte les jours incertains (fenetre de 30 jours).
3. S'il y a des jours incertains, insere un prompt RESOLVE_PRESENCE (priority
   max) pour chaque user du foyer.

POST /api/presence/open-check fait les etapes 2 et 3 sans WiFi, a l'ouverture
de l'app, quand le gel du foyer est actif.

Note : le PresenceWorker en arriere-plan a ete supprime car les restrictions
Android recentes (Doze, background limits) empechent son execution fiable.
"""

from __future__ import annotations

import uuid
from datetime import date, timedelta

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel
from sqlalchemy import and_, func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import get_current_user
from app.database import get_session
from app.utils.errors import LocalizedHTTPException
from app.models.completion import TaskCompletion
from app.models.foyer import Foyer
from app.models.presence_day import PresenceDay
from app.models.task import Task
from app.models.user_foyer import UserFoyer
from app.services.module_discovery import propose_module
from app.services.modules import is_module_enabled
from app.services.presence import count_absent_days_since, today_local as _today_local
from app.services.presence_question import (
    close_stale_presence_prompts,
    ensure_resolve_prompt,
    find_uncertain_days,
)
from app.utils.row_lock import lock_key, presence_key
from app.utils.scoping import current_foyer_uuid, visible_to

#: Nombre de jours absents sur les 15 derniers qui declenche la proposition
#: du module Absences. Trois jours, c'est le seuil ou "on etait partis" cesse
#: d'etre une exception et commence a peser sur les taches.
ABSENCE_PROPOSAL_THRESHOLD_DAYS = 3

router = APIRouter(prefix="/api", tags=["presence"])

# Plage maximale pour GET /presence — borne anti-abus (un foyer ne peut pas
# demander des annees de donnees d'un coup).
PRESENCE_RANGE_MAX_DAYS = 400


# --- Schemas ---


class PresenceDayOut(BaseModel):
    """Une ligne presence_days exposee au client (calendrier partage)."""

    date: date
    status: str  # confirmed_present / confirmed_absent
    source: str  # auto_wifi / manual / foyer_init / completion

    model_config = {"from_attributes": True}


class PresenceDayPut(BaseModel):
    """Un jour a poser via PUT /presence.

    status :
    - "present" -> confirmed_present
    - "absent"  -> confirmed_absent
    - "clear"   -> supprime la ligne (le jour redevient incertain)
    """

    date: date
    status: str


@router.get("/presence", response_model=list[PresenceDayOut])
async def get_presence(
    from_date: date = Query(..., alias="from"),
    to_date: date = Query(..., alias="to"),
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
) -> list[PresenceDayOut]:
    """Jours de presence du foyer courant dans la plage [from, to] (inclus).

    Foyer-scope via get_current_user. Sert le calendrier partage (ecran Foyer
    + prompt RESOLVE_PRESENCE). Les jours sans ligne sont "incertains" et
    n'apparaissent simplement pas dans la reponse (le client les rend gris).
    """
    if from_date > to_date:
        raise LocalizedHTTPException(status_code=400, error_code="PRESENCE_FROM_GT_TO")
    if (to_date - from_date).days > PRESENCE_RANGE_MAX_DAYS:
        raise LocalizedHTTPException(
            status_code=400,
            error_code="PRESENCE_RANGE_TOO_LARGE_FORMAT",
            format_args={"max_days": PRESENCE_RANGE_MAX_DAYS},
        )

    foyer_uuid = current_foyer_uuid(current)
    result = await session.execute(
        select(PresenceDay)
        .where(
            PresenceDay.foyer_id == foyer_uuid,
            PresenceDay.date >= from_date,
            PresenceDay.date <= to_date,
        )
        .order_by(PresenceDay.date)
    )
    rows = result.scalars().all()
    return [PresenceDayOut.model_validate(r) for r in rows]


class ActivityDaysOut(BaseModel):
    """Jours d'activite d'un membre (couche etoile/streak du calendrier)."""

    days: list[date]


@router.get("/activity-days", response_model=ActivityDaysOut)
async def get_activity_days(
    user_id: uuid.UUID = Query(...),
    from_date: date = Query(..., alias="from"),
    to_date: date = Query(..., alias="to"),
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
) -> ActivityDaysOut:
    """Jours ou `user_id` a fait >=1 tache du foyer courant dans [from, to].

    Couche etoile/streak du calendrier partage (decision 5/6 du design) : la
    presence reste foyer-globale, seule cette couche depend du membre
    selectionne. Un jour "actif" = au moins une completion NON supprimee d'une
    tache appartenant au foyer courant, completed_by = user_id.

    Bucketage par `func.date(completed_at)` — identique aux autres aggregats
    de completions (stats/long-term, couple-totals) pour rester coherent. Le
    parametre `user_id` doit etre membre du foyer courant (sinon liste vide,
    pas de fuite cross-foyer). Plage bornee comme GET /presence (anti-abus).
    """
    if from_date > to_date:
        raise LocalizedHTTPException(status_code=400, error_code="PRESENCE_FROM_GT_TO")
    if (to_date - from_date).days > PRESENCE_RANGE_MAX_DAYS:
        raise LocalizedHTTPException(
            status_code=400,
            error_code="PRESENCE_RANGE_TOO_LARGE_FORMAT",
            format_args={"max_days": PRESENCE_RANGE_MAX_DAYS},
        )

    foyer_uuid = current_foyer_uuid(current)

    # Garde-fou isolation : user_id doit etre (ou avoir ete) membre du foyer
    # courant. On n'exclut PAS les former_member ici : l'historique d'activite
    # d'un ancien membre reste consultable dans le calendrier du foyer.
    member_check = await session.execute(
        # left_at deliberately NOT filtered: a former member's past activity stays readable.
        select(UserFoyer.user_id).where(
            UserFoyer.foyer_id == foyer_uuid,
            UserFoyer.user_id == user_id,
        )
    )
    if member_check.scalar_one_or_none() is None:
        # Non-membre : pas de fuite, on renvoie une liste vide.
        return ActivityDaysOut(days=[])

    # Jours distincts avec >=1 completion non supprimee de ce membre sur une
    # tache du foyer courant (scope transitif via JOIN tasks).
    day_col = func.date(TaskCompletion.completed_at).label("d")
    result = await session.execute(
        select(day_col)
        .join(Task, Task.id == TaskCompletion.task_id)
        .where(
            TaskCompletion.completed_by == user_id,
            TaskCompletion.deleted_at.is_(None),
            Task.foyer_id == foyer_uuid,
            # A day whose only completion is someone else's solo task does not show.
            visible_to(Task.id, current),
            day_col >= from_date,
            day_col <= to_date,
        )
        .group_by("d")
        .order_by("d")
    )
    return ActivityDaysOut(days=[row[0] for row in result.all()])


@router.put("/presence", response_model=list[PresenceDayOut])
async def put_presence(
    days: list[PresenceDayPut],
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
) -> list[PresenceDayOut]:
    """Pose / efface des jours de presence du foyer courant (edition manuelle).

    Pour chaque jour :
    - present -> upsert confirmed_present, source=manual
    - absent  -> upsert confirmed_absent, source=manual
    - clear   -> delete la ligne (retour a "incertain")

    Dates futures permises (planifier une absence a l'avance). Idempotent :
    rejouer le meme PUT laisse la base dans le meme etat. Source forcee a
    "manual" — precedence d'ecriture manual > auto_wifi > foyer_init : un
    check-in WiFi ulterieur ne pourra plus ecraser ces jours (cf checkin).

    Retourne l'etat des jours touches (apres upsert ; les jours "clear" ne
    sont pas renvoyes puisque supprimes).
    """
    foyer_uuid = current_foyer_uuid(current)
    touched: list[PresenceDay] = []
    # One writer at a time per foyer: two copies of one edit must not both insert a day.
    await lock_key(session, presence_key(foyer_uuid))

    for item in days:
        if item.status not in ("present", "absent", "clear"):
            raise LocalizedHTTPException(
                status_code=400,
                error_code="PRESENCE_INVALID_STATUS_FORMAT",
                format_args={"status": item.status},
            )

        existing = await session.execute(
            select(PresenceDay).where(
                PresenceDay.foyer_id == foyer_uuid,
                PresenceDay.date == item.date,
            )
        )
        row = existing.scalar_one_or_none()

        if item.status == "clear":
            # Effacer => le jour redevient incertain (gris cote client).
            if row is not None:
                await session.delete(row)
            continue

        new_status = (
            "confirmed_present" if item.status == "present" else "confirmed_absent"
        )
        # Select-then-update/insert (meme pattern que checkin / resolve_prompt).
        if row is None:
            row = PresenceDay(
                foyer_id=foyer_uuid,
                date=item.date,
                status=new_status,
                source="manual",
            )
            session.add(row)
        else:
            row.status = new_status
            row.source = "manual"
        touched.append(row)

    await session.flush()

    # L'edition manuelle du calendrier est le chemin par lequel l'utilisateur
    # remplit REELLEMENT ses jours — et c'est celui qui ne refermait rien. Le
    # prompt reclamait donc indefiniment des jours deja renseignes.
    if not await find_uncertain_days(session, foyer_uuid, _today_local()):
        await close_stale_presence_prompts(session, foyer_uuid)

    await session.commit()
    return [PresenceDayOut.model_validate(r) for r in touched]


@router.post("/presence/checkin")
async def checkin(
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
):
    """Signal positif : l'user est a la maison (WiFi maison detecte).

    Insere confirmed_present pour aujourd'hui, detecte les jours incertains,
    et genere un prompt RESOLVE_PRESENCE si besoin. Retourne {"ok": true}.
    """
    foyer_uuid = current_foyer_uuid(current)
    today = _today_local()

    # 1. Upsert confirmed_present pour aujourd'hui (same lock as PUT /presence)
    await lock_key(session, presence_key(foyer_uuid))
    existing = await session.execute(
        select(PresenceDay).where(
            PresenceDay.foyer_id == foyer_uuid,
            PresenceDay.date == today,
        )
    )
    day_row = existing.scalar_one_or_none()
    if day_row is None:
        session.add(PresenceDay(
            foyer_id=foyer_uuid,
            date=today,
            status="confirmed_present",
            source="auto_wifi",
        ))
    elif day_row.source == "manual":
        # Precedence d'ecriture : manual > auto_wifi > foyer_init. Un jour
        # pose explicitement a la main (calendrier / prompt) n'est jamais
        # ecrase par un check-in WiFi automatique, meme si le signal WiFi
        # contredit le statut manuel. On laisse la ligne intacte.
        pass
    elif day_row.status != "confirmed_present":
        # Source non-manuelle (auto_wifi / foyer_init) marquee absent :
        # un signal WiFi positif est fiable, la presence l'emporte.
        day_row.status = "confirmed_present"
        day_row.source = "auto_wifi"

    await session.flush()

    # 2. Detecter les jours incertains
    uncertain = await find_uncertain_days(session, foyer_uuid, today)

    # 3. Generer un prompt RESOLVE_PRESENCE si des jours sont incertains —
    # et le refermer s'il n'y en a plus. La branche `else` est le defaut
    # corrige le 2026-08-23 : sans elle, un prompt survivait au remplissage
    # des jours qu'il reclamait.
    if uncertain:
        await ensure_resolve_prompt(session, foyer_uuid, uncertain, today)
    else:
        await close_stale_presence_prompts(session, foyer_uuid)

    # 4. P4 — proposer le module Absences si le foyer revient d'une absence.
    #
    # Le declenchement se fait AU RETOUR et non pendant : proposer une
    # fonctionnalite de gestion d'absence a quelqu'un qui est justement absent,
    # c'est l'interruption en vacances que tout le chantier cherche a eviter.
    # Le check-in WiFi est precisement le signal "on est rentres".
    #
    # Les jours de presence continuent d'etre enregistres module eteint — c'est
    # une donnee qui s'accumule, pas une interruption (decision 1). C'est ce
    # qui rend la detection possible ici.
    try:
        absent_days = await count_absent_days_since(
            session, foyer_uuid, today - timedelta(days=15), today
        )
        if absent_days >= ABSENCE_PROPOSAL_THRESHOLD_DAYS:
            await propose_module(
                session, foyer_uuid, "presence", reason="absence_detected"
            )
    except Exception:  # noqa: BLE001 - une proposition ne casse jamais un check-in
        pass

    await session.commit()
    return {"ok": True}


@router.post("/presence/open-check")
async def open_check(
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
):
    """App opening, with or without the home Wi-Fi: ask about the uncertain days.

    Writes no presence row. When the household's freeze is on and recent days
    (last 30, yesterday included) have no row after the last known day, makes
    sure each member has a pending RESOLVE_PRESENCE prompt, the same one the
    Wi-Fi check-in creates; answering it writes `confirmed_absent` or
    `confirmed_present` through the prompt resolution. Without the freeze the
    days weigh on nothing, so nobody is asked.

    Returns {"ok": true, "uncertain_days": n}.
    """
    foyer_uuid = current_foyer_uuid(current)
    freeze_enabled = bool((await session.execute(
        select(Foyer.home_freeze_enabled).where(Foyer.id == foyer_uuid)
    )).scalar() or False)
    # The question is served only while the « Absences et présence » module is on
    # (PROMPT_TYPE_MODULE): not generating what would be muted anyway.
    if not freeze_enabled or not await is_module_enabled(session, foyer_uuid, "presence"):
        return {"ok": True, "uncertain_days": 0}

    today = _today_local()
    uncertain = await find_uncertain_days(session, foyer_uuid, today)
    if uncertain:
        await ensure_resolve_prompt(session, foyer_uuid, uncertain, today)
    else:
        await close_stale_presence_prompts(session, foyer_uuid)
    await session.commit()
    return {"ok": True, "uncertain_days": len(uncertain)}
