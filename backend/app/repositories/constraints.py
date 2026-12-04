"""PostgreSQL constraint classification for savepoint-guarded inserts.

A savepoint-guarded insert can fail for reasons that have nothing to do with the
uniqueness it is guarding: a foreign key, a NOT NULL, a CHECK. Treating every
``IntegrityError`` as "the row already exists" converts a real defect into a
plausible business response, so only SQLSTATE ``23505`` on the *expected*
constraint is reported as a duplicate (SEC-M4-02).
"""

from __future__ import annotations

from sqlalchemy.exc import IntegrityError

UNIQUE_VIOLATION = "23505"


def _sqlstate(exc: IntegrityError) -> str | None:
    orig = exc.orig
    state = getattr(orig, "sqlstate", None)
    if state is None:
        state = getattr(getattr(orig, "diag", None), "sqlstate", None)
    return str(state) if state is not None else None


def _constraint_name(exc: IntegrityError) -> str | None:
    name = getattr(getattr(exc.orig, "diag", None), "constraint_name", None)
    return str(name) if name else None


def is_unique_violation(exc: IntegrityError, constraint: str) -> bool:
    """True only for a 23505 on `constraint` (by name, or by driver message)."""
    if _sqlstate(exc) != UNIQUE_VIOLATION:
        return False
    name = _constraint_name(exc)
    if name is None:
        return constraint in str(exc.orig)
    return name == constraint
