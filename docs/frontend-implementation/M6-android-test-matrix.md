# Android M6 — Heartbeat, Protection State and Recovery: Test Matrix

**Status:** PLANNED — no Android M6 test code exists yet  
**Date:** 2026-11-19  
**Companion documents:** [`M6-android-implementation-readiness.md`](M6-android-implementation-readiness.md) and [`M6-android-implementation-plan.md`](M6-android-implementation-plan.md)  
**Scope:** Test design only. No application or backend test was added or changed by this assessment.

---

## 1. Purpose and evidence classes

This matrix defines the checks required to accept Android M6 without overstating what has been executed. Each row has one evidence class:

| Status | Meaning |
|---|---|
| **PASS (existing)** | An existing repository test was executed and passed during this assessment or is documented as passing in the cited report |
| **NEW** | Test must be written for the M6 implementation |
| **PARTIAL** | Some deterministic evidence exists, but the final M6 path has not been executed |
| **BLOCKED** | Depends on an approval, storage decision, M5 artifact, or unavailable device |
| **NOT RUN** | Required check was not executed here |

The backend focused suite was executed for this assessment:

```text
cd backend
uv run pytest tests/unit/test_heartbeat_schemas.py tests/contract/test_heartbeat_contract.py \
  tests/integration/test_heartbeat.py tests/security/test_replay.py \
  tests/integration/test_m7_events.py -q
exit 0  # 92 tests, 0 failures, 0 errors, 0 skipped
```

That verifies the backend contract and existing event endpoint. It does not verify Android code.

Existing Android evidence relevant to the baseline:

- `./gradlew test` — 188 tests, 0 failures, 5 skipped, from the M4.1 remediation report.
- API 35 targeted instrumentation — 6/6 affected tests passed on the final M4.1 APK.
- The full M4.1 lifecycle matrix remains partially verified; API 26, independent FGS interruption, reboot, and physical/OEM behavior remain open.

These are baseline evidence only. They do not test heartbeat, sequence storage, server acknowledgement, or event delivery.

---

## 2. Backend contract tests

These are existing tests or additions to the existing backend suite. They verify the server, not the Android client.

| ID | Layer | Scenario | Expected | Existing evidence / new test | Status |
|---|---|---|---|---|---|
| BT-01 | Backend contract | Valid signed heartbeat for an owned, active device | `200`; exact six response keys; state/sequence stored | `test_valid_heartbeat_updates_state_and_sequence`, `test_heartbeat_response_shape` | **PASS (existing)** |
| BT-02 | Backend unit | Exact canonical bytes for a fixed vector including `network_state` | Fixed ASCII/LF bytes, no trailing newline | `test_canonical_bytes_are_fixed` | **PASS (existing)** |
| BT-03 | Backend unit | UUID, integer, timestamp and enum canonicalisation | Lowercase UUID, base-10 integers, exact timestamp, closed enums | `test_device_signature.py` and schema tests | **PASS (existing)** |
| BT-04 | Backend security | Signature over changed bytes | `401 invalid_signature`; sequence unchanged | `test_signature_over_different_bytes_is_refused` | **PASS (existing)** |
| BT-05 | Backend security | Unknown/revoked/out-of-window/other-device key | One `401 invalid_signature`; no key-existence oracle | `test_unknown_key_id_is_invalid_signature`, `test_revoked_key_is_invalid_signature`, `test_key_from_another_device_is_invalid_signature` | **PASS (existing)** |
| BT-06 | Backend integration | Foreign or unknown device | `404 device_not_found`; identical bodies; no quota spent | `test_foreign_and_unknown_devices_are_404`, `test_foreign_device_does_not_consume_rate_limit` | **PASS (existing)** |
| BT-07 | Backend integration | Revoked device | `404 device_revoked`; no write | `test_revoked_device_is_404`, `test_revoked_device_does_not_consume_rate_limit` | **PASS (existing)** |
| BT-08 | Backend integration | Disabled account | `403 account_disabled`; no state/sequence write | `test_disabled_account_is_403` | **PASS (existing)** |
| BT-09 | Backend integration | Identical retry of accepted sequence | `200 duplicate: true`; no write | `test_duplicate_sequence_is_idempotent_200`, `test_same_sequence_same_payload_is_duplicate` | **PASS (existing)** |
| BT-10 | Backend integration | Same sequence, different bytes | `409 sequence_conflict`; state/digest unchanged | `test_same_sequence_different_payload_is_refused` | **PASS (existing)** |
| BT-11 | Backend integration | Older sequence | `409 sequence_replayed`; state unchanged | `test_older_sequence_is_refused`, `test_replayed_sequence_is_refused` | **PASS (existing)** |
| BT-12 | Backend security | Equal sequence without stored digest | `409 sequence_replayed`, not an unproven duplicate | `test_equal_sequence_without_stored_digest_is_not_a_duplicate` | **PASS (existing)** |
| BT-13 | Backend security | Stale and future timestamps outside ±120 s | `409 timestamp_out_of_window`; no write | `test_stale_and_future_timestamps_refused` | **PASS (existing)** |
| BT-14 | Backend security | Identical accepted payload retried after the skew window | `200 duplicate`, not a timestamp error | `test_retry_outside_skew_window_is_still_duplicate` | **PASS (existing)** |
| BT-15 | Backend contract | Rate limit exceeded | `429 rate_limited`, `Retry-After: 60` | `test_heartbeat_is_rate_limited`, `test_rate_limit_contract` | **PASS (existing)** |
| BT-16 | Backend integration | Database unavailable | `503 service_unavailable`; never 4xx auth/protocol | `test_database_failure_is_not_reported_as_auth_failure` | **PASS (existing)** |
| BT-17 | Backend integration | Status read is ownership-scoped and read-only | Correct effective state; no sequence/state write | `test_status_is_read_only`, `test_status_is_ownership_scoped`, `test_status_staleness_is_evaluated_without_writing` | **PASS (existing)** |
| BT-18 | Backend contract | Response never exposes signature, digest, key material, or policy body | Exact key set; no sensitive text | `test_no_key_material_or_digest_is_ever_returned` | **PASS (existing)** |
| BT-19 | Backend integration | Concurrent identical requests | Exactly one write; one duplicate response | `test_concurrent_identical_sequence_writes_once` | **PASS (existing)** |
| BT-20 | Backend integration | Concurrent different bytes with same sequence | One `200`, one `409 sequence_conflict`; one write | `test_concurrent_different_payload_same_sequence_conflicts` | **PASS (existing)** |
| BT-21 | Backend unit | `MAX_SEQUENCE` and overflow | Max accepted once; reuse with new bytes conflicts; `MAX+1` is `422` | `test_sequence_exhaustion_is_explicit` | **PASS (existing)** |
| BT-22 | Backend integration | Event canonical bytes and idempotency | Vectors match; duplicate does not double-enqueue; conflict is `409` | `test_m7_events.py` | **PASS (existing)** |
| BT-23 | Backend docs/contract | Current `m6-plan` Q-51 text vs implementation | Documented 503 behavior matches code/tests, or is corrected by owner | Review item | **OPEN — documentation drift** |

> Do not edit `docs/m6-plan.md` or backend behavior as part of Android M6. The 503 drift is recorded for the backend owner.

---

## 3. Android unit tests

These are JVM tests. They must not call the network or a live backend.

### 3.1 Canonicalisation and signing

| ID | Scenario | Expected | New test |
|---|---|---|---|
| UT-01 | Golden heartbeat vector generated by Android | Byte-for-byte equal to the backend vector; no trailing newline | `HeartbeatCanonicalizationTest.goldenVectorMatchesBackend` |
| UT-02 | UUID input with uppercase/braces/URN spelling | Normalised to lowercase 36-character hyphenated form before signing | `HeartbeatCanonicalizationTest.normalisesUuids` |
| UT-03 | Timestamp with offset, fractional seconds, lowercase `z`, space | Rejected before signing | `HeartbeatCanonicalizationTest.rejectsNonCanonicalTimestamp` |
| UT-04 | Unknown `protection_state`, `vpn_state`, or `network_state` | Rejected; never mapped to a safe-looking value | `HeartbeatCanonicalizationTest.rejectsUnknownEnums` |
| UT-05 | Sequence `0`, negative, or `MAX+1` | Rejected; no request | `HeartbeatCanonicalizationTest.rejectsInvalidSequence` |
| UT-06 | `OFFLINE_OR_UNREACHABLE` as a claim | Rejected; local mapper never emits it | `HeartbeatClaimMapperTest.offlineNeverSent` |
| UT-07 | Android Keystore signature | DER shape accepted; standard base64 emitted; no JOSE raw form | `DeviceSignatureTest` extension |
| UT-08 | Non-ASCII value | Rejected | Existing canonical test extension |
| UT-09 | Policy version `-1` or `> 2^31-1` | Rejected | Claim mapper test |

### 3.2 Sequence store

| ID | Scenario | Expected | New test |
|---|---|---|---|
| UT-10 | First reservation for an enrolled device | Returns `1`; persists before send | `SequenceStoreTest.firstReservation` |
| UT-11 | Repeated reservation | Strictly increases; never returns a prior value | `SequenceStoreTest.monotonic` |
| UT-12 | Persistence failure (`commit` false) | No sequence returned; no request sent; recovery error | `SequenceStoreTest.commitFailureFailsClosed` |
| UT-13 | Corrupt/missing record with active identity | `SEQUENCE_UNAVAILABLE`; never resets to 1 | `SequenceStoreTest.corruptRecordFailsClosed` |
| UT-14 | Record for a different `device_id` | Rejected; no cross-device reuse | `SequenceStoreTest.rejectsOtherDevice` |
| UT-15 | `MAX_SEQUENCE` | Exhaustion state; no wrap | `SequenceStoreTest.exhaustion` |
| UT-16 | Crash after reserve before send | Next process reserves the next value; gap allowed | `SequenceStoreTest.crashGap` |
| UT-17 | Crash after send before acknowledgement metadata | Next process reserves next value; no reuse | `SequenceStoreTest.crashAfterSend` |
| UT-18 | Acknowledged metadata write failure | Heartbeat result remains accepted; local storage warning; sequence not decreased | `SequenceStoreTest.ackMetadataFailure` |

### 3.3 State ownership and claim mapping

| ID | Scenario | Expected | New test |
|---|---|---|---|
| UT-19 | `PROTECTED` with `FRESH` health and all local evidence, but no M5 policy | Not mapped to `protected`; remains `degraded`/`unverified` | `HeartbeatClaimMapperTest.noPolicyNeverProtected` |
| UT-20 | `PROTECTED` with `STALE`/`MISSING`/`INVALID` health | `displayState` is `UNVERIFIED`; claim is not `protected` | Existing `ProtectionSnapshotTest` plus mapper test |
| UT-21 | Local `DEGRADED / PASS_THROUGH_NO_POLICY` | Claim `degraded`; `vpn_state=connected`; `policy_version=0` | `HeartbeatClaimMapperTest.passThrough` |
| UT-22 | Local `UNVERIFIED` with no tunnel | Claim `unverified`; `vpn_state=unknown`/`disconnected` | `HeartbeatClaimMapperTest.unverified` |
| UT-23 | Local `DISABLED / USER_STOPPED` | Claim `disabled`; `vpn_state=disconnected` | `HeartbeatClaimMapperTest.disabled` |
| UT-24 | Local `OFFLINE_OR_UNREACHABLE` | No heartbeat emitted | `HeartbeatClaimMapperTest.offlineSkipped` |
| UT-25 | Server returns `PROTECTED` while local is `DEGRADED` | Local state unchanged; server fact stored separately | `HeartbeatCoordinatorTest.ackDoesNotUpgrade` |
| UT-26 | Server returns a lower state while local is `PROTECTED`/M5 valid | Local state unchanged; server fact displayed separately | `HeartbeatCoordinatorTest.ackDoesNotDowngrade` |
| UT-27 | `backendAcknowledged` | Cannot satisfy `ProtectionSnapshot.displayState` | `ProtectionSnapshotTest` extension |
| UT-28 | Process start with cached `PROTECTED` | `UNVERIFIED / PROCESS_START`; no persisted authority | Existing `ProtectionSnapshotTest` extension |
| UT-29 | Applied policy version | Only the version actually applied is sent; never latest/downloaded | `HeartbeatClaimMapperTest.policyVersionIsApplied` (M5 gated) |

### 3.4 Response and error mapping

| ID | Scenario | Expected | New test |
|---|---|---|---|
| UT-30 | `200 duplicate=true` | Treated as success; no event, no state change | `HeartbeatResultTest.duplicateIsSuccess` |
| UT-31 | `409 sequence_conflict` | One controlled recovery path; no tight loop | `HeartbeatResultTest.conflictRecovery` |
| UT-32 | `409 sequence_replayed` | Reporting recovery; explicit re-enrollment required | `HeartbeatResultTest.replayRequiresRecovery` |
| UT-33 | `409 timestamp_out_of_window` | Clock recovery; one retry policy | `HeartbeatResultTest.timestampRecovery` |
| UT-34 | `401 invalid_token` | Existing session refresh; no local state change | Integration test, not JVM unit |
| UT-35 | `401 invalid_signature` | Stop reporting; key/re-enrollment recovery | `HeartbeatResultTest.invalidSignature` |
| UT-36 | `429` | Honor `Retry-After`; no immediate retry | `HeartbeatResultTest.rateLimited` |
| UT-37 | `503` | Retryable; local protection preserved; no re-enrollment | `HeartbeatResultTest.serviceUnavailable` |
| UT-38 | `404 device_revoked` | Stop; mark identity revoked in app state; no new key | `HeartbeatResultTest.revoked` |

---

## 4. Android integration tests

These run in JVM with fakes, a local HTTP server, or a local backend. They must not use production credentials.

| ID | Scenario | Expected | New test |
|---|---|---|---|
| IT-01 | Valid heartbeat through `AuthSessionManager.authorized` | Bearer token used; canonical bytes signed; response mapped | `HeartbeatIntegrationTest.valid` |
| IT-02 | Expired access token followed by successful refresh | One refresh; original heartbeat replayed once | `HeartbeatIntegrationTest.refreshAndReplay` |
| IT-03 | Refresh transient failure (`503`/network) | No heartbeat success claim; local state unchanged; bounded retry | `HeartbeatIntegrationTest.refreshTransient` |
| IT-04 | Refresh invalid/reused | Session ends; heartbeat stops; local protection continues | `HeartbeatIntegrationTest.sessionEnded` |
| IT-05 | `503` from heartbeat | Retry classification; no sequence reuse; no re-enrollment | `HeartbeatIntegrationTest.backendUnavailable` |
| IT-06 | Connect/read timeout after request may have arrived | Same-process exact retry can return duplicate; no new bytes for same sequence | `HeartbeatIntegrationTest.uncertainOutcome` |
| IT-07 | `429` with `Retry-After` | Next attempt no earlier than header | `HeartbeatIntegrationTest.rateLimited` |
| IT-08 | Duplicate accepted retry | `duplicate=true`; local last-check-in updated; no state upgrade | `HeartbeatIntegrationTest.duplicate` |
| IT-09 | Same sequence, changed local state before retry | Do not re-sign same sequence; reserve next; one report | `HeartbeatIntegrationTest.noSameSequenceMutation` |
| IT-10 | Conflict then next sequence | One controlled recovery; success or terminal recovery; no loop | `HeartbeatIntegrationTest.conflictRecovery` |
| IT-11 | Replay | Terminal recovery; no guess/reset | `HeartbeatIntegrationTest.replayRecovery` |
| IT-12 | Timestamp rejection with refreshed `Date` offset | One retry; success or time-recovery state | `HeartbeatIntegrationTest.clockRecovery` |
| IT-13 | Local offline → online | No queued old heartbeat; one fresh heartbeat | `HeartbeatIntegrationTest.offlineReconnect` |
| IT-14 | User stops service | Best-effort final `disabled`; stop not blocked; no later loop | `HeartbeatIntegrationTest.finalDisabled` |
| IT-15 | Device revoked during runtime | Stop; enrollment revoked; local state not relabelled tampered | `HeartbeatIntegrationTest.deviceRevoked` |
| IT-16 | Key invalidated before signing | Stop; `KeyInvalidated`; no new key | `HeartbeatIntegrationTest.keyInvalidated` |
| IT-17 | Local sign-out | Heartbeat stops; local VPN continues; server token revocation result is separate | `HeartbeatIntegrationTest.localLogout` |
| IT-18 | Sequence record cleared while identity remains | Fail closed; no sequence 1; recovery/re-enrollment path | `HeartbeatIntegrationTest.sequenceLoss` |
| IT-19 | Server acknowledgement storage failure | Report success remains fact; UI shows storage warning; state unchanged | `HeartbeatIntegrationTest.ackStoreFailure` |
| IT-20 | Status read after heartbeat | Status is not used to set local state; `last_heartbeat_at` can be displayed separately | `HeartbeatIntegrationTest.statusRead` |
| IT-21 | No server response, no local credential | No report; local state remains; UI says no check-in | `HeartbeatIntegrationTest.noSession` |
| IT-22 | Backend contract with generated test key | Real request accepted against local backend; no production data | `HeartbeatBackendIntegrationTest` (opt-in) |

Integration tests with a real backend must be opt-in (like the existing `*BackendIntegrationTest` pattern), skipped by default, and use a disposable database and test account.

---

## 5. Android instrumentation and lifecycle tests

These require an emulator or device. They are **NOT RUN** for M6.

| ID | Scenario | Expected | Environment |
|---|---|---|---|
| IN-01 | Android Keystore produces a signature accepted by the backend test fixture | Cross-platform canonical bytes and DER signature accepted | API 26 and API 35 |
| IN-02 | VPN service starts; local state becomes `DEGRADED / PASS_THROUGH_NO_POLICY`; heartbeat is sent | Server accepts `degraded`, sequence stored; local state remains degraded | API 35 |
| IN-03 | Five-minute in-service cadence | Reports at approximately 300 s with jitter; no tighter loop | Emulator with controllable time or test clock |
| IN-04 | State transition triggers one immediate report | No duplicate storm; one per debounced transition | API 35 |
| IN-05 | Screen off / Doze / battery saver | Actual observed cadence recorded; no five-minute guarantee claimed | API 26/35, if available |
| IN-06 | Process death and relaunch | No stale `PROTECTED`; fresh sequence; no old heartbeat replay | API 35 |
| IN-07 | Force-stop and relaunch | No heartbeat while stopped; next launch `UNVERIFIED`, no auto-report from stale state | API 35 |
| IN-08 | Reboot while enabled | No boot receiver; no heartbeat until user starts; local state not restored | API 35, reboot-capable |
| IN-09 | FGS interruption/restriction | Service stops reporting honestly; no false `PROTECTED` | API 35 |
| IN-10 | OS VPN revocation | `DISABLED / VPN_REVOKED`; heartbeat loop stops | API 35 |
| IN-11 | Airplane mode / Wi-Fi to mobile | Offline state, no queued heartbeat, fresh report on recovery | API 35 |
| IN-12 | Backend 503 / backend down | Local protection continues; retry message; no re-enrollment | API 35 |
| IN-13 | Device revoked from another client | Heartbeat stops on next attempt; enrollment revoked UI | API 35 |
| IN-14 | Keystore key invalidation | Signing fails; re-enrollment required; no silent new key | API 35 |
| IN-15 | Notification permission denied | Existing M4.1 behavior; heartbeat does not depend on notification visibility | API 33+ |
| IN-16 | API 26 baseline | App starts, Keystore signs, service state honest; no crash | API 26 if image available |
| IN-17 | Physical device/OEM | No unsupported cadence/lifecycle claim; observed behavior recorded | Physical device, not available |

Instrumentation must record the exact APK SHA-256 and distinguish final-APK results from earlier builds.

---

## 6. UI and state-presentation tests

| ID | Scenario | Expected | New test |
|---|---|---|---|
| UI-01 | Healthy M4 tunnel | `Partly protected` + `Live` (or current M4.1 semantics); no `Protected` | Existing Compose tests + M6 assertion |
| UI-02 | `DEGRADED` + no recent heartbeat | Last check-in absent/stale; protection state still local; no “current enforcement” claim | `GuardrailAppTest` addition |
| UI-03 | Server `PROTECTED` while local degraded | Card remains local state; server fact labelled separately | Compose test |
| UI-04 | Server state unavailable | “No recent check-in” / “Last check-in” copy; no tamper wording | Compose test |
| UI-05 | Device revoked | Neutral enrollment-revoked state; no server success claim; explicit re-enroll | Compose test |
| UI-06 | Key invalidated | Recovery state; no automatic replacement or protection claim | Compose test |
| UI-07 | Local `DISABLED` | `Protection off`; no heartbeat-success claim; final report best effort | Compose test |
| UI-08 | Stale/invalid health | No `Live`; existing 180-second explanation; no `Protected` | Existing M4.1 tests |
| UI-09 | Error copy | No server message, token, signature, key, or domain; stable local strings | String/log review |
| UI-10 | Accessibility | Heartbeat status announced without false protection; timestamps accessible | TalkBack/manual |

---

## 7. Event reporting tests — conditional

These are not part of the heartbeat-only phase. They remain **BLOCKED** until the event contract owner and storage/dependency decisions are resolved.

| ID | Scenario | Expected | Status |
|---|---|---|---|
| EV-01 | Event canonical bytes vs backend vectors | Byte-for-byte match | **BLOCKED** — no Android event signer |
| EV-02 | Stable `client_event_id` retry | `duplicate=true`; no duplicate notification | **BLOCKED** |
| EV-03 | Same event ID, different bytes | `409 event_conflict`; no retry loop | **BLOCKED** |
| EV-04 | Event response | Never changes local or server protection state | **BLOCKED** |
| EV-05 | Event queue persistence across process death | Queue survives; no new ID; bounded retry | **BLOCKED** — no approved storage |
| EV-06 | Queue overflow | Defined drop policy; never silent loss of integrity event | **BLOCKED** |
| EV-07 | Evidence allowlist | No domains, URLs, free text, or unknown keys | **BLOCKED** |
| EV-08 | `policy_tampered` without M5 evidence | Not emitted; server would downgrade | **BLOCKED** by M5 |
| EV-09 | Notification side effect | No real email in tests; event endpoint behavior not redefined | **BLOCKED** by M7 ownership |

`docs/m7-plan.md` and the implemented `/protection/events` code disagree on implementation status. That discrepancy must be resolved by the backend/M7 owner before Android event work is accepted.

---

## 8. M5 gate tests — blocked

These tests are required before a policy-backed `PROTECTED` claim or non-zero policy acknowledgement can be accepted. They are intentionally not implemented in M6.

| ID | Scenario | Expected | Gate |
|---|---|---|---|
| M5-01 | No policy | `DEGRADED / PASS_THROUGH_NO_POLICY`; heartbeat `degraded`, version `0` | Current M4 baseline |
| M5-02 | Fresh verified policy, all categories | `PROTECTED`; heartbeat `protected`, applied version | APV-03/04/05/06/07/13/14/15/16/19 |
| M5-03 | Expired policy | `DEGRADED`; never `PROTECTED` | APV-05/07 |
| M5-04 | Missing category | Not `PROTECTED`; no category claim | APV-04/16 |
| M5-05 | Invalid signature/payload | Not applied; LKG or degraded | APV-13 |
| M5-06 | Clock rollback/untrusted time | `DEGRADED / POLICY_TIME_UNTRUSTED`; no `PROTECTED` | APV-06/07 |
| M5-07 | Applied version acknowledgement | Only installed version; unknown non-zero not sent | APV-03/16 |
| M5-08 | UI category/limitations copy | No unsupported flag claim; scoped categories | APV-16 |
| M5-09 | Source/attribution | Approved source and attribution only | APV-01/17/19 |

All M5.3 approvals are `AWAITING`; these tests cannot be accepted yet.

---

## 9. Security and privacy tests

| ID | Check | Expected |
|---|---|---|
| SEC-01 | Log capture during heartbeat | No token, signature, canonical bytes, digest, public/private key, or full payload |
| SEC-02 | Event/error logs | No domain, URL, query, page title, SSID, or IP |
| SEC-03 | Transport | Production HTTPS; debug cleartext only for localhost |
| SEC-04 | Storage inspection | Sequence/last-check-in contain no credentials; refresh token remains encrypted |
| SEC-05 | Manifest diff | No new permission, boot receiver, Accessibility, notification listener, or exported component |
| SEC-06 | Dependency diff | No WorkManager/Room/database added without approval |
| SEC-07 | Backend outage | Local VPN continues; no `PROTECTED` from cached/server data |
| SEC-08 | Revocation wording | No tamper, bypass, or misconduct claim |
| SEC-09 | Response handling | Unknown enum/field rejected; no server state upgrade |
| SEC-10 | Test hygiene | Generated keys, test account, no real user data, no production endpoint |

---

## 10. Exit criteria

M6 heartbeat-only acceptance requires:

1. BT-01..BT-22 pass on the checkout (already verified for the backend contract).
2. UT-01..UT-38 pass on JVM, including exact golden bytes and fail-closed sequence behavior.
3. IT-01..IT-22 pass with fakes and at least the opt-in local-backend contract test.
4. IN-01..IN-14 pass on API 35; API 26 and physical-device rows are reported separately, not assumed.
5. UI-01..UI-08 pass without a false `PROTECTED` or server upgrade.
6. SEC-01..SEC-10 pass, with no new permissions or storage mechanism.
7. No backlog item is marked complete if its M5 gate is `AWAITING`.

Full M6 acceptance additionally requires M5-01..M5-09 and the approved policy artifact path. Until then the only valid result is **partially verified**, not “protected.”
