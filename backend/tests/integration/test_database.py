"""Migration and constraint tests against a real PostgreSQL database.

These assert the guarantees the schema is supposed to provide, rather than that
the models merely import: unique keys, cascades, and closed-set checks.
"""

from __future__ import annotations

import uuid
from collections.abc import Iterator

import pytest
from alembic import command
from alembic.config import Config
from sqlalchemy import create_engine, inspect, text
from sqlalchemy.engine import Engine
from sqlalchemy.exc import IntegrityError

from tests.conftest import TEST_DATABASE_URL

EXPECTED_TABLES = {
    "users",
    "devices",
    "device_keys",
    "refresh_tokens",
    "protection_policies",
    "protection_events",
    "accountability_contacts",
    "notification_outbox",
    "notification_quotas",
    "audit_logs",
}


def _alembic_config(url: str) -> Config:
    config = Config("alembic.ini")
    config.set_main_option("script_location", "migrations")
    config.set_main_option("sqlalchemy.url", url)
    config.attributes["configure_logger"] = False
    return config


@pytest.fixture(scope="session")
def engine() -> Iterator[Engine]:
    created = create_engine(TEST_DATABASE_URL, poolclass=None)
    try:
        with created.connect() as conn:
            conn.execute(text("SELECT 1"))
    except Exception as exc:  # noqa: BLE001 - surfaced as a skip reason, not swallowed
        pytest.skip(f"PostgreSQL not reachable at {TEST_DATABASE_URL}: {exc}")
    finally:
        created.dispose()

    eng = create_engine(TEST_DATABASE_URL)
    yield eng
    eng.dispose()


@pytest.fixture(scope="session")
def migrated(engine: Engine) -> Iterator[Engine]:
    config = _alembic_config(TEST_DATABASE_URL)
    command.downgrade(config, "base")
    command.upgrade(config, "head")
    yield engine


def _tables(engine: Engine) -> set[str]:
    return set(inspect(engine).get_table_names())


def test_upgrade_creates_expected_tables(migrated: Engine) -> None:
    present = _tables(migrated)
    assert EXPECTED_TABLES.issubset(present)
    assert "alembic_version" in present


def test_upgrade_is_idempotent(migrated: Engine) -> None:
    command.upgrade(_alembic_config(TEST_DATABASE_URL), "head")
    assert EXPECTED_TABLES.issubset(_tables(migrated))


def test_downgrade_removes_all_application_tables(engine: Engine) -> None:
    config = _alembic_config(TEST_DATABASE_URL)
    command.downgrade(config, "base")

    assert not (EXPECTED_TABLES & _tables(engine))

    command.upgrade(config, "head")


def _seed_user_device(conn: object, email: str) -> tuple[uuid.UUID, uuid.UUID]:
    user_id, device_id = uuid.uuid4(), uuid.uuid4()
    conn.execute(  # type: ignore[attr-defined]
        text(
            "INSERT INTO users (id, email, password_hash) "
            "VALUES (:id, :email, 'not-a-real-hash')"
        ),
        {"id": user_id, "email": email},
    )
    conn.execute(  # type: ignore[attr-defined]
        text(
            "INSERT INTO devices (id, user_id, device_name, platform) "
            "VALUES (:id, :user_id, 'Test device', 'android')"
        ),
        {"id": device_id, "user_id": user_id},
    )
    return user_id, device_id


def test_email_is_unique(migrated: Engine) -> None:
    with migrated.begin() as conn:
        _seed_user_device(conn, "unique@example.com")
        with pytest.raises(IntegrityError):
            _seed_user_device(conn, "unique@example.com")


def test_protection_state_is_a_closed_set(migrated: Engine) -> None:
    with migrated.begin() as conn:
        user_id, device_id = _seed_user_device(conn, "state@example.com")
        with pytest.raises(IntegrityError):
            conn.execute(
                text(
                    "INSERT INTO devices (id, user_id, device_name, platform, protection_state) "
                    "VALUES (:id, :user_id, 'Bad state', 'android', 'ON')"
                ),
                {"id": uuid.uuid4(), "user_id": user_id},
            )


def test_policy_version_is_unique_per_device(migrated: Engine) -> None:
    with migrated.begin() as conn:
        _, device_id = _seed_user_device(conn, "policy@example.com")
        insert = text(
            "INSERT INTO protection_policies (id, device_id, version, policy_json) "
            "VALUES (:id, :device_id, 1, '{}'::jsonb)"
        )
        conn.execute(insert, {"id": uuid.uuid4(), "device_id": device_id})
        with pytest.raises(IntegrityError):
            conn.execute(insert, {"id": uuid.uuid4(), "device_id": device_id})


def test_event_idempotency_key_is_unique(migrated: Engine) -> None:
    with migrated.begin() as conn:
        _, device_id = _seed_user_device(conn, "event@example.com")
        client_event_id = uuid.uuid4()
        insert = text(
            "INSERT INTO protection_events "
            "(id, device_id, client_event_id, payload_digest, event_type, event_timestamp) "
            "VALUES (:id, :device_id, :client_event_id, :digest, 'PROTECTION_DISABLED', now())"
        )
        params = {
            "device_id": device_id,
            "client_event_id": client_event_id,
            "digest": b"\x00" * 32,
        }
        conn.execute(insert, {"id": uuid.uuid4(), **params})
        with pytest.raises(IntegrityError):
            conn.execute(insert, {"id": uuid.uuid4(), **params})


def test_notification_dedup_key_is_unique(migrated: Engine) -> None:
    with migrated.begin() as conn:
        _, device_id = _seed_user_device(conn, "dedup@example.com")
        event_id = uuid.uuid4()
        contact_id = uuid.uuid4()
        conn.execute(
            text(
                "INSERT INTO protection_events "
                "(id, device_id, client_event_id, payload_digest, event_type, event_timestamp) "
                "VALUES (:id, :device_id, :client_event_id, :digest, 'VPN_DISCONNECTED', now())"
            ),
            {
                "id": event_id,
                "device_id": device_id,
                "client_event_id": uuid.uuid4(),
                "digest": b"\x00" * 32,
            },
        )
        conn.execute(
            text(
                "INSERT INTO accountability_contacts "
                "(id, user_id, contact_name, contact_email, contact_email_normalized) "
                "VALUES (:id, (SELECT user_id FROM devices WHERE id = :device_id), "
                "'Contact', 'contact@example.com', 'contact@example.com')"
            ),
            {"id": contact_id, "device_id": device_id},
        )
        insert = text(
            "INSERT INTO notification_outbox "
            "(id, kind, event_id, device_id, contact_id, channel, recipient, dedup_key) "
            "VALUES (:id, 'event_alert', :event_id, :device_id, :contact_id, 'email', "
            "'contact@example.com', 'same-window-key')"
        )
        params = {
            "event_id": event_id,
            "device_id": device_id,
            "contact_id": contact_id,
        }
        conn.execute(insert, {"id": uuid.uuid4(), **params})
        with pytest.raises(IntegrityError):
            conn.execute(insert, {"id": uuid.uuid4(), **params})


def test_deleting_user_cascades_to_devices(migrated: Engine) -> None:
    with migrated.begin() as conn:
        user_id, device_id = _seed_user_device(conn, "cascade@example.com")
        conn.execute(text("DELETE FROM users WHERE id = :id"), {"id": user_id})
        remaining = conn.execute(
            text("SELECT count(*) FROM devices WHERE id = :id"), {"id": device_id}
        ).scalar_one()

    assert remaining == 0
