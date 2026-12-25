"""ADR-0017: password reset with an emailed one-time code."""

from __future__ import annotations

import asyncio
import hashlib
import re

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from tests.conftest import STRONG_PASSWORD, access_token_headers, unique_email
from tests.integration.test_m7_delivery import FakeAdapter, _run

REQUEST = "/api/v1/auth/password-reset/request"
CONFIRM = "/api/v1/auth/password-reset/confirm"
LOGIN = "/api/v1/auth/login"
REFRESH = "/api/v1/auth/refresh"
NEW_PASSWORD = "a-brand-new-passphrase-77"
_CODE = re.compile(r"code is (\d{4}) (\d{4})")


@pytest.fixture(autouse=True)
def clean_outbox(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM password_reset_codes"))


def _register(client: TestClient) -> str:
    email = unique_email()
    access_token_headers(client, email)
    return email


def _mailed_code(settings: Settings) -> tuple[str, FakeAdapter]:
    adapter = FakeAdapter()
    asyncio.run(_run(settings, adapter))
    assert len(adapter.calls) == 1, adapter.calls
    match = _CODE.search(adapter.calls[0]["body"])
    assert match is not None
    return match.group(1) + match.group(2), adapter


def _reset_rows(engine: Engine) -> list[dict[str, object]]:
    with engine.connect() as conn:
        return [
            dict(row)
            for row in conn.execute(
                text(
                    "SELECT status, last_error, recipient, token_ciphertext "
                    "FROM notification_outbox WHERE kind = 'password_reset' "
                    "ORDER BY created_at"
                )
            ).mappings()
        ]


def _confirm(client: TestClient, email: str, code: str, password: str = NEW_PASSWORD):  # type: ignore[no-untyped-def]
    return client.post(CONFIRM, json={"email": email, "code": code, "new_password": password})


def test_request_answers_the_same_for_unknown_and_known_addresses(
    client: TestClient, db_engine: Engine
) -> None:
    email = _register(client)

    known = client.post(REQUEST, json={"email": email})
    unknown = client.post(REQUEST, json={"email": "nobody-here@example.test"})

    assert known.status_code == unknown.status_code == 202
    assert known.json() == unknown.json() == {"status": "accepted"}
    rows = _reset_rows(db_engine)
    assert len(rows) == 1
    assert rows[0]["recipient"] == email


def test_code_sets_a_new_password_and_ends_every_session(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    old_session = client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD})
    refresh_token = old_session.json()["refresh_token"]
    assert client.post(REQUEST, json={"email": email.upper()}).status_code == 202

    code, adapter = _mailed_code(api_settings)
    assert adapter.calls[0]["recipient"] == email
    assert adapter.calls[0]["unsubscribe_url"] is None
    assert "http" not in adapter.calls[0]["body"]

    response = _confirm(client, email, code)

    assert response.status_code == 204, response.text
    assert client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).status_code == 401
    assert client.post(LOGIN, json={"email": email, "password": NEW_PASSWORD}).status_code == 200
    assert client.post(REFRESH, json={"refresh_token": refresh_token}).status_code == 401
    # Delivered: the encrypted copy of the code is gone from the outbox.
    assert _reset_rows(db_engine)[0]["token_ciphertext"] is None


def test_code_works_once(client: TestClient, api_settings: Settings) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)
    assert _confirm(client, email, code).status_code == 204

    again = _confirm(client, email, code, password="yet-another-passphrase-88")

    assert again.status_code == 400
    assert again.json()["error"]["code"] == "invalid_reset_code"


def test_spaces_and_hyphens_in_the_typed_code_are_accepted(
    client: TestClient, api_settings: Settings
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)

    assert _confirm(client, email, f" {code[:4]}-{code[4:]} ").status_code == 204


def test_wrong_codes_lock_the_code_after_the_attempt_cap(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)
    wrong = "00000000" if code != "00000000" else "11111111"

    for _ in range(api_settings.password_reset_max_attempts):
        response = _confirm(client, email, wrong)
        assert response.status_code == 400
        assert response.json()["error"]["code"] == "invalid_reset_code"

    assert _confirm(client, email, code).status_code == 400
    assert client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).status_code == 200


def test_every_failure_has_the_same_answer(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    no_code = _confirm(client, email, "12345678")
    unknown = _confirm(client, "nobody-here@example.test", "12345678")
    client.post(REQUEST, json={"email": email})
    malformed = _confirm(client, email, "not-a-code")

    for response in (no_code, unknown, malformed):
        assert response.status_code == 400
        assert response.json() == {
            "error": {
                "code": "invalid_reset_code",
                "message": "That code is wrong or has expired. Request a new code.",
            }
        }


def test_expired_code_is_refused(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE password_reset_codes SET expires_at = now() - interval '1 minute'")
        )

    assert _confirm(client, email, code).status_code == 400


def test_a_new_request_replaces_the_old_code_and_its_unsent_email(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    client.post(REQUEST, json={"email": email})

    code, adapter = _mailed_code(api_settings)

    rows = _reset_rows(db_engine)
    assert [row["status"] for row in rows] == ["dead", "sent"]
    assert rows[0]["last_error"] == "reset_obsolete"
    assert len(adapter.calls) == 1
    assert _confirm(client, email, code).status_code == 204


def test_new_password_must_meet_the_policy(
    client: TestClient, api_settings: Settings
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)

    response = _confirm(client, email, code, password="short")

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "invalid_password"
    # The code was not spent by a rejected password.
    assert _confirm(client, email, code).status_code == 204


def test_storage_never_holds_the_code(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = _register(client)
    client.post(REQUEST, json={"email": email})
    code, _ = _mailed_code(api_settings)

    with db_engine.connect() as conn:
        stored = conn.execute(text("SELECT code_hash FROM password_reset_codes")).scalar_one()
        payload = conn.execute(
            text("SELECT payload_json::text FROM notification_outbox")
        ).scalar_one()
    assert code not in stored
    assert stored != hashlib.sha256(code.encode()).hexdigest()
    assert code not in payload


def test_disabled_account_gets_no_email(client: TestClient, db_engine: Engine) -> None:
    email = _register(client)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = 'disabled' WHERE email = :email"),
            {"email": email},
        )

    assert client.post(REQUEST, json={"email": email}).status_code == 202
    assert _reset_rows(db_engine) == []
