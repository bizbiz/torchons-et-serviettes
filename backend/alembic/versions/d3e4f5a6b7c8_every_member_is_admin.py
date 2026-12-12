"""Every active member of a household is admin.

Decided 2026-12-12: everyone in a household manages it (household settings, the absence freeze,
invitations). Joining by pairing and coming back after leaving now write "admin"; this promotes
the active "member" rows written before. Measured in prod the same day: 22 active memberships,
all already admin, so 0 rows there; other instances (beta, self-hosting) may have some.

Revision ID: d3e4f5a6b7c8
Revises: c2d3e4f5a6b7
"""

from typing import Sequence, Union

from alembic import op

revision: str = "d3e4f5a6b7c8"
down_revision: Union[str, None] = "c2d3e4f5a6b7"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.alter_column("user_foyers", "role", server_default=None)
    op.execute(
        "UPDATE user_foyers SET role = 'admin' "
        "WHERE role = 'member' AND left_at IS NULL"
    )


def downgrade() -> None:
    # The promoted rows are not told apart from the admins they joined: nothing to undo.
    pass
