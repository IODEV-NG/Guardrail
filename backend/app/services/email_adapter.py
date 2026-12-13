"""Operator-configured SMTP adapter.

The adapter is synchronous by design; the worker runs it in a bounded thread.
It never queries the database and never logs a recipient, body, token, host, or
credential.
"""

from __future__ import annotations

import smtplib
import socket
import ssl
from email.message import EmailMessage
from typing import Protocol

from app.config import Settings


class EmailDeliveryError(Exception):
    """Base class with a stable log-only code."""

    code = "email_error"


class TransientEmailError(EmailDeliveryError):
    code = "transient"


class PermanentEmailError(EmailDeliveryError):
    code = "permanent"


class ConfigurationEmailError(EmailDeliveryError):
    code = "configuration"


class EmailAdapter(Protocol):
    def send(
        self,
        *,
        recipient: str,
        subject: str,
        body: str,
        unsubscribe_url: str | None,
    ) -> None: ...


def tls_context() -> ssl.SSLContext:
    """A verifying TLS context for the mail relay.

    Without an explicit context, ``smtplib`` falls back to one that skips
    certificate and hostname checks, so anyone on the path to the relay could
    read the SMTP credentials and every token in transit (review C2).
    """
    context = ssl.create_default_context()
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    return context


def _classify_smtp(exc: Exception) -> EmailDeliveryError:
    if isinstance(exc, smtplib.SMTPAuthenticationError):
        return ConfigurationEmailError()
    if isinstance(exc, ssl.SSLCertVerificationError):
        # A relay whose certificate does not verify is an operator problem: keep
        # retrying slowly instead of dead-lettering, and never send in clear.
        return ConfigurationEmailError()
    if isinstance(exc, smtplib.SMTPRecipientsRefused):
        codes = [code for code, _ in exc.recipients.values()]
        if codes and all(500 <= int(code) < 600 for code in codes):
            return PermanentEmailError()
        return TransientEmailError()
    if isinstance(exc, smtplib.SMTPResponseException):
        code = int(exc.smtp_code)
        if 500 <= code < 600:
            return PermanentEmailError()
        return TransientEmailError()
    if isinstance(exc, (TimeoutError, socket.timeout, ConnectionError, OSError)):
        return TransientEmailError()
    if isinstance(exc, smtplib.SMTPException):
        return TransientEmailError()
    return TransientEmailError()


class SmtpEmailAdapter:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def send(
        self,
        *,
        recipient: str,
        subject: str,
        body: str,
        unsubscribe_url: str | None,
    ) -> None:
        settings = self._settings
        if not settings.smtp_host:
            raise ConfigurationEmailError()
        message = EmailMessage()
        message["From"] = settings.smtp_from_address
        message["To"] = recipient
        message["Subject"] = subject
        if unsubscribe_url:
            message["List-Unsubscribe"] = f"<{unsubscribe_url}>"
        message.set_content(body, subtype="plain", charset="utf-8")

        smtp: smtplib.SMTP | smtplib.SMTP_SSL
        try:
            context = tls_context()
            if settings.smtp_ssl:
                smtp = smtplib.SMTP_SSL(
                    settings.smtp_host,
                    settings.smtp_port,
                    timeout=settings.smtp_connect_timeout_seconds,
                    context=context,
                )
            else:
                smtp = smtplib.SMTP(timeout=settings.smtp_connect_timeout_seconds)
                smtp.connect(settings.smtp_host, settings.smtp_port)
            try:
                smtp.sock.settimeout(settings.smtp_timeout_seconds)  # type: ignore[union-attr]
                if settings.smtp_starttls and not settings.smtp_ssl:
                    smtp.starttls(context=context)
                if settings.smtp_username and settings.smtp_password:
                    smtp.login(
                        settings.smtp_username,
                        settings.smtp_password.get_secret_value(),
                    )
                refused = smtp.sendmail(
                    settings.smtp_from_address, [recipient], message.as_string()
                )
                if refused:
                    raise smtplib.SMTPRecipientsRefused(refused)
            finally:
                try:
                    smtp.quit()
                except Exception:  # noqa: BLE001 - close best effort, preserve outcome
                    smtp.close()
        except EmailDeliveryError:
            raise
        except Exception as exc:  # noqa: BLE001 - adapter boundary classifies all SMTP errors
            raise _classify_smtp(exc) from None
