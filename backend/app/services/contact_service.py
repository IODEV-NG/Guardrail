"""Trusted-contact lifecycle and owner preferences.

Owner actions are authenticated by the account bearer token and always scoped by
``user_id``. Contact actions are token-authenticated only; there is no contact
account or read surface. Invitation tokens are stored as hashes and are never
returned by the API or written to logs.
"""

from __future__ import annotations

import hashlib
import hmac
from collections.abc import Sequence
from datetime import UTC, datetime, timedelta
from uuid import UUID, uuid4

from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import RATE_LIMITED, ApiError
from app.logging import get_logger
from app.models.accountability import AccountabilityContact
from app.models.constants import CONTACT_CONSENT_DEFAULTS
from app.models.identity import User
from app.repositories.contacts import ContactRepository
from app.repositories.notifications import NotificationRepository
from app.repositories.users import UserRepository
from app.schemas.contacts import (
    AcceptRequest,
    ContactInviteRequest,
    DeliveryStatusItem,
    PreferencesUpdateRequest,
)
from app.security.contact_tokens import (
    encrypt_token,
    generate_token,
    invitation_purpose,
    token_hash,
    unsubscribe_purpose,
)
from app.security.rate_limit import RateLimiter
from app.services.notification_planner import NotificationPlanner

logger = get_logger(__name__)

CONTACT_NOT_FOUND_MESSAGE = "Contact not found."
INVALID_TOKEN_MESSAGE = "This link is not valid or has expired."
_MAX_TOKEN_ATTEMPTS_WINDOW = 300


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def _digest(value: UUID) -> str:
    return hashlib.sha256(str(value).encode("utf-8")).hexdigest()[:12]


def _invalid_token() -> ApiError:
    # The same answer for unknown, expired, reused, and wrong-token cases.
    return ApiError(status_code=400, code="invalid_token", message=INVALID_TOKEN_MESSAGE)


class ContactService:
    def __init__(
        self,
        *,
        session: AsyncSession,
        settings: Settings,
        rate_limiter: RateLimiter | None = None,
    ) -> None:
        self._session = session
        self._settings = settings
        self._limiter = rate_limiter
        self._users = UserRepository(session)
        self._contacts = ContactRepository(session)
        self._outbox = NotificationRepository(session)
        self._planner = NotificationPlanner(session, settings)

    # --- Owner operations -------------------------------------------------

    async def list(self, user_id: UUID) -> Sequence[AccountabilityContact]:
        await self._active_user(user_id)
        return await self._contacts.list_for_user(user_id)

    async def invite(
        self, *, user_id: UUID, payload: ContactInviteRequest
    ) -> tuple[AccountabilityContact, datetime]:
        user = await self._users.get_by_id(user_id, for_update=True)
        if user is None:
            raise self._unauthorised()
        if user.account_status != "active":
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot manage trusted contacts.",
            )
        normalized = payload.contact_email.strip().lower()
        if await self._contacts.find_normalized(user_id, normalized) is not None:
            raise ApiError(
                status_code=409,
                code="contact_exists",
                message="This contact is already invited.",
            )
        if await self._contacts.count_for_user(user_id) >= self._settings.max_contacts_per_account:
            raise ApiError(
                status_code=409,
                code="contact_limit_reached",
                message="This account cannot add another trusted contact.",
            )

        contact_id = uuid4()
        now = (await self._session.execute(select(func.now()))).scalar_one()
        expires_at = _as_utc(now) + timedelta(hours=self._settings.invitation_token_ttl_hours)
        token = generate_token()
        token_ciphertext = encrypt_token(
            self._settings,
            token,
            purpose=invitation_purpose(contact_id),
        )
        permissions = dict(CONTACT_CONSENT_DEFAULTS)
        try:
            contact = await self._contacts.create(
                contact_id=contact_id,
                user_id=user_id,
                contact_name=payload.contact_name,
                contact_email=payload.contact_email.strip(),
                contact_email_normalized=normalized,
                contact_consents=dict(CONTACT_CONSENT_DEFAULTS),
                owner_permissions=permissions,
                invite_token_hash=token_hash(token),
                invite_expires_at=expires_at,
            )
        except IntegrityError:
            await self._session.rollback()
            raise ApiError(
                status_code=409,
                code="contact_exists",
                message="This contact is already invited.",
            ) from None

        enqueued = await self._planner.enqueue_invitation(
            contact=contact,
            invite_token_hash=contact.invite_token_hash or "",
            invite_token_ciphertext=token_ciphertext,
            expires_at=expires_at,
        )
        if not enqueued:
            await self._session.rollback()
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many invitations. Try again later.",
                headers={"Retry-After": "3600"},
            )
        await self._session.commit()
        logger.info("contact.invited", contact_digest=_digest(contact.id))
        return contact, expires_at

    async def revoke(self, *, user_id: UUID, contact_id: UUID) -> None:
        await self._active_user(user_id)
        contact = await self._contacts.get_for_user(contact_id, user_id, for_update=True)
        if contact is None:
            raise ApiError(
                status_code=404, code="contact_not_found", message=CONTACT_NOT_FOUND_MESSAGE
            )
        if contact.verification_status == "revoked":
            await self._session.commit()
            return
        # Tell an accepted contact they were removed before the change makes
        # them ineligible (review H1). A pending invitee is not told.
        await self._planner.enqueue_relationship_notice(
            owner_id=user_id,
            contacts=[contact],
            reason="contact_revoked",
            subject_id=contact.id,
            anchor=await self._now(),
        )
        contact.verification_status = "revoked"
        contact.revoked_at = func.now()
        contact.invite_token_hash = None
        contact.invite_expires_at = None
        contact.unsubscribe_token_hash = None
        contact.unsubscribe_token_expires_at = None
        contact.unsubscribe_token_ciphertext = None
        await self._outbox.clear_token_material_for_contact(contact.id)
        await self._outbox.delete_queued_for_contact(contact.id)
        await self._session.commit()
        logger.info("contact.revoked", contact_digest=_digest(contact.id))

    async def remove(self, *, user_id: UUID, contact_id: UUID) -> None:
        await self._active_user(user_id)
        contact = await self._contacts.get_for_user(contact_id, user_id, for_update=True)
        if contact is None:
            raise ApiError(
                status_code=404, code="contact_not_found", message=CONTACT_NOT_FOUND_MESSAGE
            )
        # The notice row keeps no reference to the contact, so the hard delete
        # below does not cascade it away (review H1).
        await self._planner.enqueue_relationship_notice(
            owner_id=user_id,
            contacts=[contact],
            reason="contact_removed",
            subject_id=contact.id,
            anchor=await self._now(),
        )
        await self._session.delete(contact)
        await self._session.commit()
        logger.info("contact.removed", contact_digest=_digest(contact_id))

    # --- Contact-token operations ----------------------------------------

    async def accept(self, *, contact_id: UUID, payload: AcceptRequest) -> None:
        await self._token_limit(payload.token)
        contact = await self._valid_pending(contact_id, payload.token)
        consents: dict[str, object] = dict(CONTACT_CONSENT_DEFAULTS)
        consents.update(
            {key: bool(value) for key, value in (contact.contact_consents or {}).items()}
        )
        consents.update(payload.consents)
        contact.contact_consents = consents
        contact.verification_status = "accepted"
        contact.consent_timestamp = func.now()
        contact.invite_token_hash = None
        contact.invite_expires_at = None
        now = (await self._session.execute(select(func.now()))).scalar_one()
        unsubscribe_token = generate_token()
        contact.unsubscribe_token_hash = token_hash(unsubscribe_token)
        contact.unsubscribe_token_expires_at = _as_utc(now) + timedelta(
            days=self._settings.contact_unsubscribe_token_ttl_days
        )
        contact.unsubscribe_token_ciphertext = encrypt_token(
            self._settings,
            unsubscribe_token,
            purpose=unsubscribe_purpose(contact.id),
        )
        await self._outbox.clear_token_material_for_contact(contact.id)
        await self._session.commit()
        logger.info("contact.accepted", contact_digest=_digest(contact.id))

    async def decline(self, *, contact_id: UUID, token: str) -> None:
        await self._token_limit(token)
        contact = await self._valid_pending(contact_id, token)
        contact.verification_status = "revoked"
        contact.revoked_at = func.now()
        contact.invite_token_hash = None
        contact.invite_expires_at = None
        contact.unsubscribe_token_hash = None
        contact.unsubscribe_token_expires_at = None
        contact.unsubscribe_token_ciphertext = None
        await self._outbox.clear_token_material_for_contact(contact.id)
        await self._outbox.delete_queued_for_contact(contact.id)
        await self._session.commit()
        logger.info("contact.declined", contact_digest=_digest(contact.id))

    async def withdraw(self, *, token: str) -> None:
        await self._token_limit(token)
        contact = await self._contacts.get_by_unsubscribe_hash(
            token_hash(token), for_update=True
        )
        if contact is None or contact.verification_status != "accepted":
            raise _invalid_token()
        now = (await self._session.execute(select(func.now()))).scalar_one()
        if contact.unsubscribe_token_expires_at is None or _as_utc(
            contact.unsubscribe_token_expires_at
        ) < _as_utc(now):
            raise _invalid_token()
        contact.verification_status = "revoked"
        contact.revoked_at = func.now()
        contact.invite_token_hash = None
        contact.invite_expires_at = None
        contact.unsubscribe_token_hash = None
        contact.unsubscribe_token_expires_at = None
        contact.unsubscribe_token_ciphertext = None
        await self._outbox.clear_token_material_for_contact(contact.id)
        await self._outbox.delete_queued_for_contact(contact.id)
        await self._session.commit()
        logger.info("contact.withdrawn", contact_digest=_digest(contact.id))

    # --- Preferences and status ------------------------------------------

    async def preferences(
        self, user_id: UUID
    ) -> tuple[bool, Sequence[AccountabilityContact]]:
        user = await self._active_user(user_id)
        return user.notifications_paused, await self._contacts.list_for_user(user_id)

    async def update_preferences(
        self, *, user_id: UUID, payload: PreferencesUpdateRequest
    ) -> tuple[bool, Sequence[AccountabilityContact]]:
        # Lock the account before contacts so a concurrent handoff gate (which
        # locks account -> contact -> outbox) cannot deadlock with this update.
        user = await self._active_user(user_id, for_update=True)
        for preference in payload.contacts:
            contact = await self._contacts.get_for_user(preference.contact_id, user_id)
            if contact is None:
                raise ApiError(
                    status_code=404,
                    code="contact_not_found",
                    message=CONTACT_NOT_FOUND_MESSAGE,
                )
            permissions = dict(contact.owner_permissions or {})
            permissions.update(preference.permissions)
            contact.owner_permissions = permissions
        if payload.paused is not None:
            if payload.paused and not user.notifications_paused:
                # Pausing silences every alert, so contacts are told (review H1).
                await self._planner.enqueue_relationship_notice(
                    owner_id=user_id,
                    contacts=await self._contacts.list_for_user(user_id),
                    reason="notifications_paused",
                    subject_id=user_id,
                    anchor=await self._now(),
                )
            user.notifications_paused = payload.paused
        await self._session.commit()
        return user.notifications_paused, await self._contacts.list_for_user(user_id)

    async def delivery_status(self, user_id: UUID) -> Sequence[DeliveryStatusItem]:
        await self._active_user(user_id)
        rows = await self._outbox.list_status(user_id=user_id)
        items: list[DeliveryStatusItem] = []
        for row in rows:
            class_ = str((row.payload_json or {}).get("class", "unknown"))
            items.append(
                DeliveryStatusItem.model_validate(
                    {
                        "contact_id": row.contact_id,
                        "class": class_,
                        "status": row.status,
                        "attempts": row.attempt_count,
                        "created_at": row.created_at,
                        "last_error_code": row.last_error,
                    }
                )
            )
        return items

    # --- Internals --------------------------------------------------------

    async def _now(self) -> datetime:
        return _as_utc((await self._session.execute(select(func.now()))).scalar_one())

    async def _active_user(self, user_id: UUID, *, for_update: bool = False) -> User:
        user = await self._users.get_by_id(user_id, for_update=for_update)
        if user is None:
            raise self._unauthorised()
        if user.account_status != "active":
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot manage trusted contacts.",
            )
        return user

    async def _valid_pending(self, contact_id: UUID, token: str) -> AccountabilityContact:
        contact = await self._contacts.get(contact_id, for_update=True)
        if (
            contact is None
            or contact.verification_status != "pending"
            or contact.revoked_at is not None
            or contact.invite_token_hash is None
            or contact.invite_expires_at is None
        ):
            raise _invalid_token()
        supplied = token_hash(token)
        if not hmac.compare_digest(contact.invite_token_hash, supplied):
            raise _invalid_token()
        now = (await self._session.execute(select(func.now()))).scalar_one()
        if _as_utc(contact.invite_expires_at) < _as_utc(now):
            raise _invalid_token()
        return contact

    async def _token_limit(self, token: str) -> None:
        if self._limiter is None:
            return
        key = "contact_token:" + token_hash(token)
        try:
            allowed = await self._limiter.hit(
                key,
                limit=self._settings.invitation_rate_limit_per_hour,
                window_seconds=_MAX_TOKEN_ATTEMPTS_WINDOW,
            )
        except Exception as exc:  # noqa: BLE001 - documented fail-open policy
            logger.warning("rate_limit_unavailable", reason=type(exc).__name__)
            return
        if not allowed:
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many requests. Try again later.",
                headers={"Retry-After": str(_MAX_TOKEN_ATTEMPTS_WINDOW)},
            )

    def _unauthorised(self) -> ApiError:
        return ApiError(
            status_code=401,
            code="invalid_token",
            message="Authentication required.",
            headers={"WWW-Authenticate": "Bearer"},
        )
