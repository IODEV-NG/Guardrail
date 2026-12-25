"""Model package.

Importing this package registers every table on `Base.metadata`, which Alembic
autogenerate depends on.
"""

from app.models.accountability import (
    AccountabilityContact,
    NotificationOutbox,
    NotificationQuota,
)
from app.models.audit import AuditLog
from app.models.base import Base
from app.models.devices import Device, DeviceKey
from app.models.identity import PasswordResetCode, RefreshToken, User
from app.models.protection import ProtectionEvent, ProtectionPolicy

__all__ = [
    "AccountabilityContact",
    "AuditLog",
    "Base",
    "Device",
    "DeviceKey",
    "NotificationOutbox",
    "NotificationQuota",
    "PasswordResetCode",
    "ProtectionEvent",
    "ProtectionPolicy",
    "RefreshToken",
    "User",
]
