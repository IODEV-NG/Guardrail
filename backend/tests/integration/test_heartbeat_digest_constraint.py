"""M6-DB-1: the digest column is 32 bytes exactly, enforced by the database."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.exc import IntegrityError

from tests.conftest import access_token_headers, enroll_test_device, unique_email


def test_digest_length_is_enforced_by_the_database(
    client: TestClient, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, _key = enroll_test_device(client, headers)

    with pytest.raises(IntegrityError), db_engine.begin() as conn:
        conn.execute(
            text("UPDATE devices SET last_heartbeat_digest = :digest WHERE id = :id"),
            {"digest": b"\x00" * 31, "id": device["device_id"]},
        )

    # NULL remains valid: it means "no heartbeat accepted under M6".
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE devices SET last_heartbeat_digest = NULL WHERE id = :id"),
            {"id": device["device_id"]},
        )
