"""Policy artifact descriptor (PO-04) and the version-to-container catalog.

The descriptor is an *untrusted hint* added to the authenticated policy
response. The signed manifest is authoritative; the client checks every field
here against it (DT-01..DT-28) before activation.

M5.4 seam: the catalog is a JSON file named by `POLICY_ARTIFACT_CATALOG_PATH`,
mapping a policy version to the descriptor of its signed container. In
production the publisher writes this mapping when it publishes a policy
version (Model A, PO-02), and the URL points at the approved artifact host.
Unset path = no catalog = no `artifact` field, exactly as before M5.4.
"""

from __future__ import annotations

import ipaddress
import json
from collections.abc import Iterable
from pathlib import Path
from typing import Annotated, Literal
from urllib.parse import urlsplit

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from app.policy_artifacts.format import (
    CATEGORY_ORDER,
    KEY_ID_RE,
    MAX_PAYLOAD_BYTES,
    MAX_POLICY_VERSION,
    SHA256_HEX_RE,
    parse_timestamp,
)

CategoryId = Literal[
    "malware_phishing", "adult_content", "adult_ads", "ads_trackers", "known_proxies"
]
MAX_URL_BYTES = 2048
MAX_CATALOG_BYTES = 1024 * 1024


class CatalogError(ValueError):
    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


class ArtifactDescriptor(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    schema_version: Literal[1]
    url: Annotated[str, Field(max_length=MAX_URL_BYTES)]
    sha256: str
    size: Annotated[int, Field(ge=1, le=MAX_PAYLOAD_BYTES)]
    key_id: str
    expires_at: str
    categories: Annotated[list[CategoryId], Field(min_length=1, max_length=len(CATEGORY_ORDER))]

    @field_validator("sha256")
    @classmethod
    def _sha(cls, value: str) -> str:
        if not SHA256_HEX_RE.match(value):
            raise ValueError("sha256")
        return value

    @field_validator("key_id")
    @classmethod
    def _key_id(cls, value: str) -> str:
        if not KEY_ID_RE.match(value):
            raise ValueError("key_id")
        return value

    @field_validator("expires_at")
    @classmethod
    def _expiry(cls, value: str) -> str:
        parse_timestamp(value)
        return value

    @field_validator("categories")
    @classmethod
    def _unique(cls, value: list[str]) -> list[str]:
        if len(set(value)) != len(value):
            raise ValueError("duplicate_category")
        return value


def check_artifact_url(url: str, allowed_hosts: Iterable[str]) -> None:
    """DT-16/17/18: HTTPS, allowlisted host, no identity in the URL."""
    if len(url.encode("utf-8")) > MAX_URL_BYTES:
        raise CatalogError("url_length")
    parts = urlsplit(url)
    if parts.scheme != "https":
        raise CatalogError("url_scheme")
    if parts.username is not None or parts.password is not None or "@" in parts.netloc:
        raise CatalogError("url_userinfo")
    if parts.query or parts.fragment or url.endswith(("?", "#")):
        raise CatalogError("url_query")
    host = (parts.hostname or "").lower()
    try:
        ipaddress.ip_address(host.strip("[]"))
    except ValueError:
        pass
    else:
        raise CatalogError("url_ip_literal")
    if parts.port not in (None, 443):
        raise CatalogError("url_port")
    if host not in {h.lower() for h in allowed_hosts}:
        raise CatalogError("url_host")


def required_categories(*, adult_content: str, adult_ads: str) -> set[str]:
    """§2.2 flag mapping: which signed categories a policy needs.

    `safe_search` and `youtube_restricted_mode` have no DNS category and are
    never claimed as enforced; `known_proxies` needs a separately approved
    source and is reported as unsupported rather than required.
    """
    required: set[str] = set()
    if adult_content == "block":
        required.add("adult_content")
    if adult_ads == "block":
        required.add("adult_ads")
    return required


class ArtifactCatalog:
    """Immutable `policy_version -> descriptor` map, validated at load time."""

    def __init__(self, entries: dict[int, ArtifactDescriptor]) -> None:
        self._entries = dict(entries)

    def __len__(self) -> int:
        return len(self._entries)

    def descriptor_for(self, policy_version: int) -> ArtifactDescriptor | None:
        return self._entries.get(policy_version)

    @classmethod
    def from_document(cls, document: object, allowed_hosts: Iterable[str]) -> ArtifactCatalog:
        hosts = list(allowed_hosts)
        if not isinstance(document, dict) or set(document) != {"schema_version", "entries"}:
            raise CatalogError("catalog_shape")
        if document["schema_version"] != 1:
            raise CatalogError("catalog_version")
        raw_entries = document["entries"]
        if not isinstance(raw_entries, list):
            raise CatalogError("catalog_shape")
        entries: dict[int, ArtifactDescriptor] = {}
        for raw in raw_entries:
            if not isinstance(raw, dict) or set(raw) != {"policy_version", "descriptor"}:
                raise CatalogError("catalog_entry_shape")
            version = raw["policy_version"]
            if (
                not isinstance(version, int)
                or isinstance(version, bool)
                or not 1 <= version <= MAX_POLICY_VERSION
            ):
                raise CatalogError("catalog_policy_version")
            if version in entries:
                raise CatalogError("catalog_duplicate_version")
            try:
                descriptor = ArtifactDescriptor.model_validate(raw["descriptor"], strict=True)
            except ValidationError:
                raise CatalogError("catalog_descriptor") from None
            check_artifact_url(descriptor.url, hosts)
            entries[version] = descriptor
        return cls(entries)

    @classmethod
    def load(cls, path: str | Path, allowed_hosts: Iterable[str]) -> ArtifactCatalog:
        data = Path(path).read_bytes()
        if len(data) > MAX_CATALOG_BYTES:
            raise CatalogError("catalog_too_large")
        try:
            document = json.loads(data)
        except (json.JSONDecodeError, UnicodeDecodeError):
            raise CatalogError("catalog_json") from None
        return cls.from_document(document, allowed_hosts)
