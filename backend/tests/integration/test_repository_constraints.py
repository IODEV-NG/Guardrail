"""Constraint classification at the repository layer (SEC-M4-02).

Only the guarded unique violation may become "already exists". A foreign-key
violation must stay a genuine failure, and a handled duplicate must leave the
surrounding transaction usable.
"""

from __future__ import annotations

import uuid
from collections.abc import AsyncIterator

import pytest
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.repositories.devices import DeviceRepository
from app.repositories.users import UserRepository
from tests.conftest import new_p256_spki_b64


@pytest.fixture
async def session_factory(test_db_url: str) -> AsyncIterator[async_sessionmaker[AsyncSession]]:
    engine = create_async_engine(test_db_url)
    yield async_sessionmaker(engine, expire_on_commit=False)
    await engine.dispose()


def _device(user_id: uuid.UUID, public_key: str, name: str = "Pixel") -> dict[str, object]:
    return {
        "user_id": user_id,
        "device_name": name,
        "platform": "android",
        "os_version": None,
        "app_version": None,
        "enrollment_mode": "consumer",
        "algorithm": "ES256-DER",
        "canonical_public_key": public_key,
    }


async def test_duplicate_key_returns_none_and_keeps_transaction_usable(
    session_factory: async_sessionmaker[AsyncSession],
) -> None:
    async with session_factory() as session:
        users = UserRepository(session)
        user = await users.create(
            email=f"repo-{uuid.uuid4().hex[:12]}@example.test", password_hash="x"
        )
        assert user is not None
        await session.commit()

        devices = DeviceRepository(session)
        key = new_p256_spki_b64()
        assert await devices.create_with_key(**_device(user.id, key)) is not None
        await session.commit()

        # The guarded race: same canonical key, same account.
        assert await devices.create_with_key(**_device(user.id, key, "Dup")) is None

        # The savepoint rolled back, so the outer transaction still works.
        assert await devices.count_active(user.id) == 1
        assert await devices.create_with_key(**_device(user.id, new_p256_spki_b64())) is not None
        await session.commit()
        assert await devices.count_active(user.id) == 2


async def test_foreign_key_violation_is_reraised(
    session_factory: async_sessionmaker[AsyncSession],
) -> None:
    async with session_factory() as session:
        devices = DeviceRepository(session)

        # No such user: SQLSTATE 23503, which is not a duplicate key.
        with pytest.raises(IntegrityError):
            await devices.create_with_key(**_device(uuid.uuid4(), new_p256_spki_b64()))

        await session.rollback()


async def test_duplicate_email_returns_none(
    session_factory: async_sessionmaker[AsyncSession],
) -> None:
    email = f"repo-{uuid.uuid4().hex[:12]}@example.test"
    async with session_factory() as session:
        users = UserRepository(session)
        assert await users.create(email=email, password_hash="x") is not None
        await session.commit()

        assert await users.create(email=email, password_hash="x") is None

        count = (
            await session.execute(
                text("SELECT count(*) FROM users WHERE email = :email"), {"email": email}
            )
        ).scalar_one()
        assert count == 1
