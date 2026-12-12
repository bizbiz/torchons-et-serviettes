"""Modele presence_days — historique jour par jour de la presence au foyer.

Chaque ligne represente un jour calendaire (timezone Europe/Paris) avec un
statut confirme : present ou absent. Les jours sans ligne sont "incertains" :
ils comptent PRESENTS (seul un confirmed_absent gele les taches), et le prompt
RESOLVE_PRESENCE demande a l'utilisateur de declarer ses absences recentes.

Sources (colonne String(20), sans contrainte CHECK : verifie dans pg_constraint
de la base de dev le 2026-12-12) :
- auto_wifi : le client a detecte le WiFi maison au lancement de l'app
  (POST /api/presence/checkin) — signal positif fiable.
- manual : l'utilisateur a resolu le jour via le calendrier interactif.
- foyer_init : presence par defaut posee a la creation du foyer.
- completion : une tache qui gele a ete validee ce jour-la
  (services/presence.record_presence_from_completion).

Note : le PresenceWorker en arriere-plan a ete supprime car les restrictions
Android recentes (Doze, background limits) empechent son execution fiable.
"""

import uuid
from datetime import date, datetime

from sqlalchemy import Date, DateTime, ForeignKey, String, func
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, UUIDMixin


class PresenceDay(Base, UUIDMixin):
    __tablename__ = "presence_days"

    foyer_id: Mapped[uuid.UUID] = mapped_column(
        UUID(as_uuid=True),
        ForeignKey("foyers.id", ondelete="CASCADE"),
        nullable=False,
    )
    date: Mapped[date] = mapped_column(Date, nullable=False)
    # confirmed_present / confirmed_absent
    status: Mapped[str] = mapped_column(String(20), nullable=False)
    # auto_wifi / manual / foyer_init / completion
    source: Mapped[str] = mapped_column(String(20), nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now(), nullable=False
    )
