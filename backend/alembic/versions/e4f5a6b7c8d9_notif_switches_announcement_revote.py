"""Three notification switches: assigned task, re-vote request, re-vote answer.

Until now the grouped « À faire aujourd'hui » announcement and the two re-vote pushes could not
be muted. Each gets its own personal switch, on by default (no behaviour change until a member
turns one off in the app's Notifications screen).

Revision ID: e4f5a6b7c8d9
Revises: d3e4f5a6b7c8
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

revision: str = "e4f5a6b7c8d9"
down_revision: Union[str, None] = "d3e4f5a6b7c8"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

_COLUMNS = ("notif_today_announcement", "notif_revote", "notif_revote_answered")


def upgrade() -> None:
    for name in _COLUMNS:
        op.add_column(
            "user_settings",
            sa.Column(name, sa.Boolean(), server_default="true", nullable=False),
        )


def downgrade() -> None:
    for name in reversed(_COLUMNS):
        op.drop_column("user_settings", name)
