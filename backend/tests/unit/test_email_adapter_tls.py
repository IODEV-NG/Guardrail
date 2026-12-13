"""Review C2: outbound SMTP must verify the relay's certificate and hostname.

``smtplib`` without an explicit context uses one with ``CERT_NONE`` and no
hostname check. These tests capture the context the adapter hands to both TLS
paths (implicit TLS and STARTTLS) and assert it verifies.
"""

from __future__ import annotations

import smtplib
import ssl
from typing import Any

import pytest

from app.config import Settings
from app.services import email_adapter
from app.services.email_adapter import (
    ConfigurationEmailError,
    SmtpEmailAdapter,
    _classify_smtp,
    tls_context,
)


class _FakeSock:
    def settimeout(self, _value: float) -> None:
        return None


class _FakeSMTP:
    """Records the TLS context passed in; sends nothing."""

    instances: list[_FakeSMTP] = []

    def __init__(self, *args: Any, **kwargs: Any) -> None:
        self.init_context: ssl.SSLContext | None = kwargs.get("context")
        self.starttls_context: ssl.SSLContext | None = None
        self.sock = _FakeSock()
        _FakeSMTP.instances.append(self)

    def connect(self, *_args: Any) -> None:
        return None

    def starttls(self, *, context: ssl.SSLContext | None = None) -> None:
        self.starttls_context = context

    def login(self, *_args: Any) -> None:
        return None

    def sendmail(self, *_args: Any) -> dict[str, Any]:
        return {}

    def quit(self) -> None:
        return None

    def close(self) -> None:
        return None


def _assert_verifying(context: ssl.SSLContext | None) -> None:
    assert context is not None, "a TLS context must be passed explicitly"
    assert context.verify_mode == ssl.CERT_REQUIRED
    assert context.check_hostname is True


def _send(settings: Settings) -> None:
    SmtpEmailAdapter(settings).send(
        recipient="contact@example.test",
        subject="s",
        body="b",
        unsubscribe_url=None,
    )


@pytest.fixture(autouse=True)
def _fake_smtp(monkeypatch: pytest.MonkeyPatch) -> None:
    _FakeSMTP.instances = []
    monkeypatch.setattr(email_adapter.smtplib, "SMTP", _FakeSMTP)
    monkeypatch.setattr(email_adapter.smtplib, "SMTP_SSL", _FakeSMTP)


def test_tls_context_verifies_certificates() -> None:
    context = tls_context()
    _assert_verifying(context)
    assert context.minimum_version >= ssl.TLSVersion.TLSv1_2


def test_starttls_uses_verifying_context(settings: Settings) -> None:
    configured = settings.model_copy(
        update={"smtp_host": "relay.example.test", "smtp_starttls": True, "smtp_ssl": False}
    )
    _send(configured)
    [smtp] = _FakeSMTP.instances
    _assert_verifying(smtp.starttls_context)


def test_implicit_tls_uses_verifying_context(settings: Settings) -> None:
    configured = settings.model_copy(
        update={"smtp_host": "relay.example.test", "smtp_ssl": True, "smtp_port": 465}
    )
    _send(configured)
    [smtp] = _FakeSMTP.instances
    _assert_verifying(smtp.init_context)


def test_certificate_failure_is_a_configuration_error() -> None:
    error = ssl.SSLCertVerificationError("certificate verify failed")
    assert isinstance(_classify_smtp(error), ConfigurationEmailError)


def test_other_smtp_errors_are_unchanged() -> None:
    # The certificate branch must not swallow ordinary transient failures.
    assert not isinstance(
        _classify_smtp(smtplib.SMTPServerDisconnected("gone")), ConfigurationEmailError
    )
