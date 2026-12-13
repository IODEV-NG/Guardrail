"""Policy publication and retrieval rules.

Three properties are load-bearing and tested:

1. Publication is serialised per device by locking the `devices` row, so two
   publishers cannot compute the same next version, and a revoked device is
   refused before any row is written.
2. A read never returns a document that fails validation, and a conditional
   request never short-circuits authentication, account status, ownership, or
   revocation.
3. Identical content is a no-op, so a republish does not invalidate every
   device's cache for nothing. Rolling back still creates a new version, because
   the content differs from the *latest* version.
"""

from __future__ import annotations

import hashlib
from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import RATE_LIMITED, ApiError
from app.logging import get_logger
from app.policy_artifacts.descriptor import (
    ArtifactCatalog,
    ArtifactDescriptor,
    required_categories,
)
from app.repositories.devices import DeviceRepository
from app.repositories.policies import PolicyRepository
from app.repositories.users import UserRepository
from app.schemas.policy import (
    PolicyContent,
    PolicyResponse,
    PolicyValidationError,
    document_hash,
    if_none_match_satisfies,
    make_etag,
    validate_document,
)
from app.security.rate_limit import RateLimiter

logger = get_logger(__name__)

DEVICE_NOT_FOUND_MESSAGE = "Device not found."
DEVICE_REVOKED_MESSAGE = "This device has been revoked."
POLICY_NOT_FOUND_MESSAGE = "No policy is available for this device."


class PolicyPublishError(Exception):
    """Publication refused. `reason` is for logs and tests, never for clients."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class PublishResult:
    device_id: UUID
    version: int
    created: bool


@dataclass(frozen=True)
class PolicyView:
    status_code: int
    etag: str
    document: PolicyResponse | None


def _account_key(user_id: UUID) -> str:
    """Rate-limit key: a digest, so the limiter store holds no identity."""
    return hashlib.sha256(str(user_id).encode("utf-8")).hexdigest()


class PolicyService:
    def __init__(
        self,
        *,
        session: AsyncSession,
        settings: Settings,
        rate_limiter: RateLimiter | None = None,
        artifact_catalog: ArtifactCatalog | None = None,
    ) -> None:
        self._artifact_catalog = artifact_catalog
        self._session = session
        self._settings = settings
        self._devices = DeviceRepository(session)
        self._users = UserRepository(session)
        self._policies = PolicyRepository(session)
        self._limiter = rate_limiter

    # --- Publication (internal only; no HTTP route) -----------------------

    async def publish(
        self, *, device_id: UUID, document: Mapping[str, Any]
    ) -> PublishResult:
        content = self._validated(document)
        incoming_hash = document_hash(content.model_dump(mode="json"))

        # Serialise per device: version computation and revocation must not race.
        device = await self._devices.get_by_id(device_id, for_update=True)
        if device is None:
            await self._session.rollback()
            raise PolicyPublishError("device_not_found")
        if device.revoked_at is not None:
            await self._session.rollback()
            logger.info(
                "policy.publish_rejected",
                device_id=str(device_id),
                reason="device_revoked",
            )
            raise PolicyPublishError("device_revoked")

        latest = await self._policies.latest_for_device(device_id)
        if latest is not None and document_hash(latest.policy_json) == incoming_hash:
            await self._session.commit()
            logger.info("policy.publish_noop", device_id=str(device_id), version=latest.version)
            return PublishResult(device_id=device_id, version=latest.version, created=False)

        version = (latest.version if latest else 0) + 1
        created = await self._policies.create(
            device_id=device_id,
            version=version,
            policy_json=content.model_dump(mode="json"),
        )
        if created is None:
            # Backstop only: the device lock should have serialised this. One
            # retry, never a loop that could invent versions.
            logger.warning(
                "policy.publish_retried",
                device_id=str(device_id),
                attempt=1,
                reason="unique_violation",
            )
            latest = await self._policies.latest_for_device(device_id)
            if latest is not None and document_hash(latest.policy_json) == incoming_hash:
                await self._session.commit()
                logger.info("policy.publish_noop", device_id=str(device_id), version=latest.version)
                return PublishResult(
                    device_id=device_id, version=latest.version, created=False
                )
            version = (latest.version if latest else 0) + 1
            created = await self._policies.create(
                device_id=device_id,
                version=version,
                policy_json=content.model_dump(mode="json"),
            )
        if created is None:
            await self._session.rollback()
            raise PolicyPublishError("version_conflict")

        await self._session.commit()
        logger.info(
            "policy.published",
            device_id=str(device_id),
            version=version,
            document_hash_prefix=incoming_hash[:12],
        )
        return PublishResult(device_id=device_id, version=version, created=True)

    # --- Retrieval --------------------------------------------------------

    async def get_for_device(
        self, *, user_id: UUID, device_id: UUID, if_none_match: str | None
    ) -> PolicyView:
        await self._enforce_read_limit(user_id)

        user = await self._users.get_by_id(user_id)
        if user is None:
            raise ApiError(
                status_code=401,
                code="invalid_token",
                message="Authentication required.",
                headers={"WWW-Authenticate": "Bearer"},
            )
        if user.account_status != "active":
            logger.info("policy.read_refused", reason="account_disabled")
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot access device policy.",
            )

        device = await self._devices.get_for_user(device_id, user_id)
        if device is None:
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )
        if device.revoked_at is not None:
            logger.info("policy.not_found", device_id=str(device_id), reason="revoked")
            raise ApiError(
                status_code=404, code="device_revoked", message=DEVICE_REVOKED_MESSAGE
            )

        policy = await self._policies.latest_for_device(device_id)
        if policy is None:
            logger.info("policy.not_found", device_id=str(device_id), reason="no_policy")
            raise ApiError(
                status_code=404, code="policy_not_found", message=POLICY_NOT_FOUND_MESSAGE
            )

        # Q-47: validate the stored document *before* the conditional decision.
        # Otherwise a corrupted row would be reported as "unchanged" (304) to a
        # client that already holds a valid copy, hiding the corruption instead
        # of failing closed. One extra parse; no new dependency.
        content = self._validated_stored(policy.policy_json, device_id=device_id)
        artifact = self._artifact_for(policy.version, content, device_id=device_id)
        etag = make_etag(
            device_id, policy.version, artifact.sha256 if artifact is not None else None
        )
        if if_none_match_satisfies(if_none_match, etag):
            logger.info(
                "policy.served",
                device_id=str(device_id),
                version=policy.version,
                conditional=True,
            )
            return PolicyView(status_code=304, etag=etag, document=None)
        response = PolicyResponse.model_validate(
            {
                **content.model_dump(),
                "policy_version": policy.version,
                # Publication time, not row-mutation time: a no-op UPDATE must not
                # make an unchanged document look newer.
                "updated_at": policy.created_at,
                "artifact": artifact,
            }
        )
        logger.info(
            "policy.served",
            device_id=str(device_id),
            version=policy.version,
            conditional=False,
        )
        return PolicyView(status_code=200, etag=etag, document=response)

    # --- Internals --------------------------------------------------------

    def _artifact_for(
        self, version: int, content: PolicyContent, *, device_id: UUID
    ) -> ArtifactDescriptor | None:
        """The mapped descriptor, or None. Never a guess or a default.

        A descriptor whose categories cannot satisfy this policy's required
        flags (PO-04 §2.2) is withheld: serving it would only make the client
        reject it, and withholding keeps the response honest.
        """
        if self._artifact_catalog is None:
            return None
        descriptor = self._artifact_catalog.descriptor_for(version)
        if descriptor is None:
            return None
        required = required_categories(
            adult_content=content.adult_content, adult_ads=content.adult_ads
        )
        if not required <= set(descriptor.categories):
            logger.error(
                "policy.artifact_withheld",
                device_id=str(device_id),
                version=version,
                reason="missing_required_category",
            )
            return None
        return descriptor

    def _validated(self, document: Mapping[str, Any]) -> PolicyContent:
        try:
            return validate_document(document)
        except PolicyValidationError as exc:
            # Only the reason is logged; a document may describe a household's
            # configuration and must never be echoed.
            logger.info("policy.publish_rejected", reason=exc.reason)
            raise PolicyPublishError(exc.reason) from None

    def _validated_stored(
        self, policy_json: Mapping[str, Any], *, device_id: UUID
    ) -> PolicyContent:
        """Re-validate on read so a bad row cannot reach a device."""
        try:
            return validate_document(policy_json)
        except PolicyValidationError as exc:
            logger.error(
                "policy.row_invalid", device_id=str(device_id), reason=exc.reason
            )
            raise ApiError(
                status_code=500,
                code="internal_error",
                message="The policy could not be served.",
            ) from exc

    async def _enforce_read_limit(self, user_id: UUID) -> None:
        if self._limiter is None:
            return
        try:
            allowed = await self._limiter.hit(
                f"policy_read:account:{_account_key(user_id)}",
                limit=self._settings.policy_read_limit_per_account,
                window_seconds=self._settings.auth_rate_limit_window_seconds,
            )
        except Exception as exc:  # noqa: BLE001 - documented fail-open policy (ADR-0012)
            logger.warning("rate_limit_unavailable", reason=type(exc).__name__)
            return
        if not allowed:
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many requests. Try again later.",
                headers={"Retry-After": str(self._settings.auth_rate_limit_window_seconds)},
            )
