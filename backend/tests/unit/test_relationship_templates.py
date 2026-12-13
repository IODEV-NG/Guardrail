"""Relationship notice templates are fixed text keyed by a known reason."""

from __future__ import annotations

import pytest

from app.models.constants import RELATIONSHIP_NOTICE_REASONS
from app.services.email_templates import render_relationship_notice


@pytest.mark.parametrize("reason", RELATIONSHIP_NOTICE_REASONS)
def test_every_reason_renders_with_the_owner(reason: str) -> None:
    subject, body = render_relationship_notice(reason=reason, owner_email="owner@example.test")
    assert subject == "Guardrail trusted-contact change"
    assert "owner@example.test" in body


def test_unknown_reason_is_refused() -> None:
    with pytest.raises(ValueError):
        render_relationship_notice(reason="anything_else", owner_email="owner@example.test")
