"""Routes reglages utilisateur."""

from __future__ import annotations

from datetime import datetime, timezone
from uuid import UUID

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import get_current_user
from app.database import get_session
from app.models.user_foyer import UserFoyer
from app.services.rating_cadence import is_due
from app.utils.changelog import record_change
from app.utils.scoping import current_foyer_uuid
from app.utils.user_settings import get_or_create_user_settings

router = APIRouter(prefix="/api/settings", tags=["settings"])


class SettingsResponse(BaseModel):
    notif_daily: bool
    notif_urgent: bool
    # Trois flags orthogonaux pour les completions (remplacent notif_completed).
    notif_solo: bool
    notif_collective_with_me: bool
    notif_collective_without_me: bool
    notif_hour: int
    notif_overdue_hour: int
    affinity_popup_enabled: bool
    affinity_expiry_months: int
    fair_share_tolerance_percent: int
    home_ssids: list[str]
    # Nb de membres du foyer actif : permet a l'app de cacher le toggle
    # "without_me" quand <= 2 (l'option n'a pas de sens a deux).
    foyer_member_count: int
    # v0.32 : toggle global gamification (user-level). Filtrage cote front.
    gamification_enabled: bool
    # Masquer les taches maison de la liste hors WiFi maison (user-level).
    hide_home_tasks_off_wifi: bool
    # « À faire aujourd'hui » reminders at 12/16/20 h Paris time (personal).
    notif_today_reminders: bool = True
    notif_today_announcement: bool = True
    notif_revote: bool = True
    notif_revote_answered: bool = True
    # Read-only: may the automatic rating pop-up show now? Moved by
    # POST /api/rating-prompt/outcome, never by the PUT below.
    rating_prompt_due: bool


class SettingsUpdate(BaseModel):
    notif_daily: bool | None = None
    notif_urgent: bool | None = None
    notif_solo: bool | None = None
    notif_collective_with_me: bool | None = None
    notif_collective_without_me: bool | None = None
    notif_hour: int | None = Field(default=None, ge=0, le=23)
    notif_overdue_hour: int | None = Field(default=None, ge=0, le=23)
    affinity_popup_enabled: bool | None = None
    affinity_expiry_months: int | None = Field(default=None, ge=1, le=24)
    fair_share_tolerance_percent: int | None = Field(default=None, ge=0, le=100)
    home_ssids: list[str] | None = None
    gamification_enabled: bool | None = None
    hide_home_tasks_off_wifi: bool | None = None
    notif_today_reminders: bool | None = None
    notif_today_announcement: bool | None = None
    notif_revote: bool | None = None
    notif_revote_answered: bool | None = None


async def _load_or_create_user_foyer(
    session: AsyncSession, user_id: UUID, foyer_id: UUID
) -> UserFoyer:
    """Charge la ligne user_foyers ou leve si l'user n'est pas membre."""
    result = await session.execute(
        # left_at not needed: the current user on the token's household, which get_current_user checks.
        select(UserFoyer).where(
            UserFoyer.user_id == user_id,
            UserFoyer.foyer_id == foyer_id,
        )
    )
    uf = result.scalar_one_or_none()
    if uf is None:
        raise ValueError(f"User {user_id} not member of foyer {foyer_id}")
    return uf


def _ssids_to_list(raw: str | None) -> list[str]:
    if not raw:
        return []
    return [s for s in raw.split("|") if s]


async def _count_foyer_members(session: AsyncSession, foyer_id: UUID) -> int:
    """Nombre de membres actifs du foyer (utilise pour gater l'UI without_me)."""
    result = await session.execute(
        select(func.count(UserFoyer.user_id)).where(UserFoyer.foyer_id == foyer_id, UserFoyer.left_at.is_(None))
    )
    return int(result.scalar_one() or 0)


@router.get("", response_model=SettingsResponse)
async def get_settings(
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
):
    """Recupere les reglages : partie per-user-global (user_settings) +
    partie per-foyer (user_foyers.home_ssids) pour le foyer actif.
    """
    user_id = UUID(current["user_id"])
    foyer_uuid = current_foyer_uuid(current)

    settings = await get_or_create_user_settings(session, user_id)
    await session.commit()

    # Home SSIDs : per-foyer depuis v0.7.2. On lit la row user_foyers.
    uf = await _load_or_create_user_foyer(session, user_id, foyer_uuid)
    member_count = await _count_foyer_members(session, foyer_uuid)

    return SettingsResponse(
        notif_daily=settings.notif_daily,
        notif_urgent=settings.notif_urgent,
        notif_solo=settings.notif_solo,
        notif_collective_with_me=settings.notif_collective_with_me,
        notif_collective_without_me=settings.notif_collective_without_me,
        notif_hour=settings.notif_hour,
        notif_overdue_hour=settings.notif_overdue_hour,
        affinity_popup_enabled=settings.affinity_popup_enabled,
        affinity_expiry_months=settings.affinity_expiry_months,
        fair_share_tolerance_percent=settings.fair_share_tolerance_percent,
        home_ssids=_ssids_to_list(uf.home_ssids),
        foyer_member_count=member_count,
        gamification_enabled=settings.gamification_enabled,
        hide_home_tasks_off_wifi=settings.hide_home_tasks_off_wifi,
        notif_today_reminders=settings.notif_today_reminders,
        notif_today_announcement=settings.notif_today_announcement,
        notif_revote=settings.notif_revote,
        notif_revote_answered=settings.notif_revote_answered,
        rating_prompt_due=is_due(settings, datetime.now(timezone.utc)),
    )


@router.put("", response_model=SettingsResponse)
async def update_settings(
    body: SettingsUpdate,
    session: AsyncSession = Depends(get_session),
    current: dict = Depends(get_current_user),
):
    """Met a jour les reglages. home_ssids est stocke par foyer (user_foyers),
    les autres champs restent per-user global (user_settings).
    """
    user_id = UUID(current["user_id"])
    foyer_uuid = current_foyer_uuid(current)

    settings = await get_or_create_user_settings(session, user_id)

    updates = body.model_dump(exclude_unset=True)

    # Home SSIDs : per-foyer. On update la row user_foyers separement.
    home_ssids_new = updates.pop("home_ssids", None)
    if home_ssids_new is not None:
        uf = await _load_or_create_user_foyer(session, user_id, foyer_uuid)
        uf.home_ssids = "|".join(home_ssids_new)

    for key, val in updates.items():
        setattr(settings, key, val)

    # The Wi-Fi names never enter change_log: its rows are served to every member's phone by
    # /api/sync and outlive the setting itself (privacy decision 3, 2026-11-15).
    journaled = body.model_dump(mode="json", exclude_unset=True, exclude={"home_ssids"})
    if journaled:
        await record_change(
            session, "user_settings", settings.user_id, "UPDATE", current["user_id"],
            foyer_id=current["foyer_id"], new_data=journaled,
        )
    await session.commit()
    await session.refresh(settings)

    # Re-read home_ssids depuis user_foyers pour la reponse
    uf = await _load_or_create_user_foyer(session, user_id, foyer_uuid)
    member_count = await _count_foyer_members(session, foyer_uuid)

    return SettingsResponse(
        notif_daily=settings.notif_daily,
        notif_urgent=settings.notif_urgent,
        notif_solo=settings.notif_solo,
        notif_collective_with_me=settings.notif_collective_with_me,
        notif_collective_without_me=settings.notif_collective_without_me,
        notif_hour=settings.notif_hour,
        notif_overdue_hour=settings.notif_overdue_hour,
        affinity_popup_enabled=settings.affinity_popup_enabled,
        affinity_expiry_months=settings.affinity_expiry_months,
        fair_share_tolerance_percent=settings.fair_share_tolerance_percent,
        home_ssids=_ssids_to_list(uf.home_ssids),
        foyer_member_count=member_count,
        gamification_enabled=settings.gamification_enabled,
        hide_home_tasks_off_wifi=settings.hide_home_tasks_off_wifi,
        notif_today_reminders=settings.notif_today_reminders,
        notif_today_announcement=settings.notif_today_announcement,
        notif_revote=settings.notif_revote,
        notif_revote_answered=settings.notif_revote_answered,
        rating_prompt_due=is_due(settings, datetime.now(timezone.utc)),
    )
