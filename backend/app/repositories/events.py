"""Protection-event persistence.

Identity is adjudicated by the unique ``(device_id, client_event_id)`` index, not
by a prior SELECT. On conflict the inserted row is not returned; the caller reads
the committed digest and classifies duplicate versus conflict.
"""

from __future__ import annotations

import hmac
from datetime import datetime
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.protection import ProtectionEvent


class EventRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def find(self, *, device_id: UUID, client_event_id: UUID) -> ProtectionEvent | None:
        statement = select(ProtectionEvent).where(
            ProtectionEvent.device_id == device_id,
            ProtectionEvent.client_event_id == client_event_id,
        )
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def insert(
        self,
        *,
        device_id: UUID,
        client_event_id: UUID,
        payload_digest: bytes,
        event_type: str,
        severity: str,
        event_timestamp: datetime,
        metadata_json: dict[str, Any],
    ) -> ProtectionEvent | None:
        """Insert once; ``None`` means the event id already exists."""
        statement = (
            pg_insert(ProtectionEvent)
            .values(
                id=uuid4(),
                device_id=device_id,
                client_event_id=client_event_id,
                payload_digest=payload_digest,
                event_type=event_type,
                severity=severity,
                event_timestamp=event_timestamp,
                metadata_json=metadata_json,
                notification_status="suppressed",
            )
            .on_conflict_do_nothing(index_elements=["device_id", "client_event_id"])
            .returning(ProtectionEvent.id)
        )
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return await self._session.get(ProtectionEvent, row.id)

    async def same_digest(self, *, event_id: UUID, digest: bytes) -> bool:
        stored = await self._session.execute(
            select(ProtectionEvent.payload_digest).where(ProtectionEvent.id == event_id)
        )
        value = stored.scalar_one_or_none()
        return value is not None and hmac.compare_digest(bytes(value), digest)
