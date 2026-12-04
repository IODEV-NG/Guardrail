# M6 Reliability Scope Reconciliation — Proposal

**Status:** APPROVED — IMPLEMENTED AS M4.1  
**Date:** 2026-11-18  
**Requested work:** Android protection reliability and lifecycle hardening, referred to in the request as “M6”  
**Decision owner:** Engineering lead / product owner for the Android milestone sequence  
**Implementation status:** Implemented. See [`M4.1-protection-reliability-report.md`](M4.1-protection-reliability-report.md). No manifest, Gradle, backend, schema, policy, or signing artifact was changed.

---

## 1. Why this document exists

The requested reliability scope cannot be applied as a new `M6` without changing an existing milestone definition.

Two existing definitions already use M6:

| Location | Existing M6 definition | Current status |
|---|---|---|
| `docs/m6-plan.md` | Backend **M6 — Heartbeat Authentication and Replay Protection** | `IMPLEMENTED (revision 3)`, recorded as ADR-0016 in `docs/decisions.md` |
| `docs/frontend-implementation/android-milestones.md` §M6 | Android **M6 — Heartbeat, protection state, and recovery** | Planned; depends on M3, M4, M5, M0 scheduling validation, and backend contract fixtures |

The requested reliability work overlaps the Android M6 subject matter, but it is not the same milestone:

- It operates on the current **M4 DNS-only pass-through service**.
- It does not add heartbeat signing, sequence persistence, event queues, policy synchronization, or server state reporting.
- It is primarily lifecycle and evidence hardening.
- It can be scoped without the M5 approvals that currently block Android M6.

Overwriting either existing M6 definition would erase an implemented backend contract or replace an approved Android design with a differently scoped milestone. Neither is acceptable. This proposal records the conflict and recommends a separate identifier and scope.

---

## 2. Evidence inspected

### 2.1 Existing milestone and architecture records

- `docs/m6-plan.md` — backend M6 scope, status, dependencies, and implementation record.
- `docs/decisions.md` — ADR-0016 and related decisions.
- `docs/frontend-implementation/android-milestones.md` — M0–M9 sequence, including M4, M5, M6, and M9.
- `docs/frontend-implementation/android-architecture.md` — state gate, policy boundary, heartbeat and recovery design.
- `docs/frontend-implementation/M0-architecture-decisions.md` — M0-ADR-02 lifecycle/recovery, M0-ADR-03 scheduling, M0-ADR-04 Keystore invalidation.
- `docs/frontend-implementation/M5.1-protection-state-matrix.md` — five-state model and state-test requirements.
- `docs/frontend-implementation/M5.2-MILESTONE-REVIEW.md` and `M5.3-implementation-readiness.md` — M5 approval/readiness state.

### 2.2 Current M4 implementation and evidence

- `docs/frontend-implementation/M4-vpn-dns-implementation.md`
- `docs/frontend-implementation/M4-platform-integration-results.md`
- `docs/frontend-implementation/M4-test-report.md`
- `docs/frontend-implementation/M4-dns-security-review.md`

### 2.3 Prior lifecycle and state-integrity evidence

- `docs/frontend-implementation/M0.2-lifecycle-results.md`
- `docs/frontend-implementation/M0.2-state-integrity.md`
- `docs/frontend-implementation/M0.3-final-review.md`
- `docs/frontend-implementation/M0.3-revocation-and-recovery.md`
- `docs/frontend-implementation/M0.3-platform-coverage.md`
- `docs/frontend-implementation/M0.3-heartbeat-consistency.md`

### 2.4 Current Android source and configuration

- `android/service/vpn/src/main/AndroidManifest.xml`
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/GuardrailVpnService.kt`
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/ProtectionState.kt`
- `android/app/src/main/AndroidManifest.xml`
- `android/app/src/main/java/com/guardrail/android/MainActivity.kt`
- `android/app/src/main/java/com/guardrail/android/AndroidKeystoreDeviceKeyStore.kt`
- `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt`
- `android/app/build.gradle.kts`, `android/service/vpn/build.gradle.kts`, and Gradle catalog files.

### 2.5 Environment observation

At the time of this proposal, `adb devices -l` returned no attached devices and `emulator -list-avds` returned no AVDs. Earlier M0/M4 reports were produced in a different environment session. Those reports remain useful historical evidence, but they are not evidence that the current environment can execute device tests.

---

## 3. Conflict analysis

| Dimension | Backend M6 (`docs/m6-plan.md`) | Android M6 (`android-milestones.md` §M6) | Requested reliability scope |
|---|---|---|---|
| Primary subject | Signed heartbeat API, replay protection, status endpoint, staleness sweep | Heartbeat scheduler, sequence store, signer, event queue, recovery/UI | VPN lifecycle, revocation, reboot, FGS, notification, handover, DNS health, Doze, scheduling, API matrix, Keystore interaction |
| State | Implemented | Planned | Assessment and hardening of existing M4 behavior |
| Backend changes | Existing M6 contract | Consumes `POST /protection/heartbeat`, `GET /protection/status`, `POST /protection/events` | Explicitly prohibited |
| Policy dependency | M5 policy version | M3, M4, M5 | None required; must not depend on M5 |
| Filtering dependency | None | Policy application is upstream | None; filtering is prohibited |
| Main risk | Contract/replay correctness | Scheduler and state honesty | False `PROTECTED`, stale evidence, incorrect disabled/offline classification |
| Naming collision | “M6” | “M6” | Requested as “M6” |

The requested work is therefore **not a replacement for either M6**. It is a hardening layer over M4 that should produce evidence the later Android M6 can rely on.

There is one honest qualification: the requested scope can be read as an early subset of Android M6’s “recovery” responsibilities, because M6 also covers recovery behavior. It is not a subset in full, because it omits heartbeat signing, scheduling, sequence persistence, events, and server reporting. If the intent is to **redefine Android M6** as this narrower reliability scope, that is a scope replacement, not a reconciliation. It would remove the heartbeat and state-reporting work from M6, would still depend on M3/M4 identity and lifecycle behavior, and would need an explicit ADR. This proposal does not make that replacement.

### 3.1 Additional M4 documentation inconsistency

`android-milestones.md` §M4 lists a boot receiver in the expected files and requires reboot handling. The current implementation has **no boot receiver**, and `M4-dns-security-review.md` treats “no boot receiver” as a deliberate no-covert-activation control. The current behavior is internally coherent, but the milestone text and security review do not describe the same boot behavior.

This proposal preserves the implemented no-boot-receiver behavior unless a separate product decision authorizes automatic restart after reboot. Reboot can still be tested as: the process is gone, the TUN is gone, the app starts in `UNVERIFIED`, and no stale `PROTECTED` is shown. Auto-start is not required to test honesty.

---

## 4. Current M4 behavior that must be preserved

These are existing constraints, not proposals:

1. **DNS-only pass-through.** The service owns only synthetic DNS routes and forwards valid A/AAAA queries over protected sockets. There is no default route and no content filtering.
2. **No policy in M4.** A healthy M4 tunnel is `DEGRADED / PASS_THROUGH_NO_POLICY`. `PROTECTED` is unreachable without verified policy.
3. **Five states only.** `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE_OR_UNREACHABLE`. No `TAMPERED` state and no tampering claim from silence or unknown conditions.
4. **No stale authority.** A new process starts at `UNVERIFIED / PROCESS_START`; in-memory state is not restored as current evidence.
5. **No server upgrade.** No backend acknowledgement is accepted as local protection evidence. M4 has no heartbeat path, and the evaluator has no server input.
6. **Fail closed.** TUN descriptor loss, reader death, revocation, or service failure clears current evidence and produces `UNVERIFIED` or `DISABLED`, not a false claim.
7. **No covert activation.** The service is non-exported, requires `BIND_VPN_SERVICE`, starts only after app/UI action and system consent, has no boot receiver, no Accessibility service, and no notification listener.
8. **No history or sensitive logging.** No query names, domains, destinations, or per-query outcomes are persisted or logged.
9. **Neutral language.** Revocation and user stop are not described as cheating, bypass, or tampering.
10. **No filtering artifacts.** No blocklist, `.grdpol` artifact, signing key, policy engine, or backend schema change is introduced.

---

## 5. Recommended reconciliation

### 5.1 Recommended name and placement

**`M4.1 — Protection Reliability and Lifecycle Hardening`**

Place it after M4 and before M5/M6 in the Android sequence. It is a hardening increment over the existing M4 service, not a new product milestone.

Why this name:

- It accurately describes the work: lifecycle reliability, state honesty, and evidence.
- It avoids both existing M6 definitions.
- It avoids implying that M5 policy or M6 heartbeat work has started.
- It makes the dependency explicit: M4.1 must not require M5 approvals or M6 backend work.
- It leaves M9 free for final release hardening; lifecycle honesty is too foundational to defer to M9.

### 5.2 Relationship to existing milestones

| Milestone | Relationship to M4.1 |
|---|---|
| M4 | M4.1 tests and hardens the implemented M4 DNS-only service. It does not change DNS pass-through behavior. |
| M5 | M4.1 does not depend on M5 and does not approve, download, or apply policy. M5 remains blocked by its existing approvals. |
| Android M6 | M4.1 supplies lifecycle and state-integrity evidence. Android M6 remains “Heartbeat, protection state, and recovery” and still owns scheduling, signing, sequence persistence, events, and server reporting. |
| Backend M6 | Unchanged. No route, schema, migration, or contract change. |
| M9 | M4.1 does not replace M9 accessibility, OEM, or release-hardening work; it reduces the lifecycle risk that M9 would otherwise inherit. |

### 5.3 Options considered

| Option | Result | Recommendation |
|---|---|---|
| **A. Add `M4.1`** | Preserves both M6 definitions; keeps work on current M4; no M5 dependency. | **Recommended** |
| B. Add `M6R` or a parallel “M6 reliability” track | Avoids renumbering but still creates a second M6-family identifier and implies heartbeat scope. | Not recommended |
| C. Replace Android M6 with the reliability scope | Destroys the approved heartbeat/state/recovery milestone and its dependency map. | Rejected |
| D. Move the work into M9 | Delays foundational lifecycle evidence until release hardening and mixes it with accessibility/OEM work. | Not recommended |
| E. Implement under “M4 maintenance” with no identifier | Loses traceability and makes acceptance/reporting ambiguous. | Not recommended |

---

## 6. Proposed scope

### 6.1 In scope (after approval)

M4.1 may:

1. Add or strengthen automated tests for the existing five-state evaluator and service lifecycle.
2. Reproduce and fix defects that violate existing M4 invariants: false `PROTECTED`, stale current evidence, missing ownership evidence, incorrect revocation handling, or disabled/offline confusion.
3. Validate process death, force-stop, service restart, OS revocation, reboot, FGS interruption, notification permission denial, network handover, DNS upstream failure/recovery, Doze/battery saver, and Keystore invalidation/re-enrollment.
4. Validate API 26, 29, 31, 33, and 35 behavior where runnable; explicitly report untested levels.
5. Improve lifecycle robustness without changing the DNS forwarding contract, adding filtering, or adding product capabilities.
6. Improve neutral in-app messaging only where current text could confuse `DEGRADED`, `UNVERIFIED`, `DISABLED`, or `OFFLINE_OR_UNREACHABLE`.
7. Record platform guarantees separately from observed emulator behavior.
8. Produce an M4.1 verification report with exact commands, devices, API levels, and unverified items.

### 6.2 Out of scope (hard boundaries)

M4.1 must not:

- implement filtering, blocklists, safe search, category policy, or NXDOMAIN blocking;
- download or bundle policy/blocklist artifacts;
- create `.grdpol` files or any signing key;
- change M4 DNS pass-through behavior, resolver policy, route shape, or packet handling except to fix a reproduced correctness defect;
- add TLS interception, Accessibility service, notification listener, VPN surveillance, or content inspection;
- modify backend APIs, schemas, migrations, workers, or M6 heartbeat code;
- add contacts, alerts, notifications-as-product, accounts, billing, or other product capabilities;
- rename or add protection states;
- add persistent `PROTECTED` state or treat any cache as current authority;
- add a boot receiver or promise automatic protection after reboot without separate approval;
- add WorkManager or another dependency without approval;
- add exact alarms, wake-lock loops, hidden processes, or OEM-specific background hacks;
- edit the original specification PDF or brand guide;
- stage, commit, push, or deploy anything.

### 6.3 Change-control rule

This is an assessment-and-hardening milestone, not permission for a redesign. If a fix requires any of the following, stop and request a separate decision:

- a new runtime permission or manifest component;
- a new dependency;
- a change to DNS behavior or the synthetic route model;
- a change to the five-state model or state precedence;
- automatic start after reboot;
- a new user-facing capability;
- any backend or policy contract change.

---

## 7. Required reliability areas and current position

The table below separates what is implemented, what prior evidence suggests, and what still needs M4.1 evidence. “Prior evidence” is historical and does not become current acceptance evidence by being cited.

| Area | Current implementation / evidence | M4.1 position |
|---|---|---|
| VPN process death | `START_STICKY`; in-memory state resets on process start; service lifecycle JVM tests exist. M4 platform report leaves final-APK process death unverified. | Reproduce on final build; verify no stale `PROTECTED`, no orphaned tunnel claim, and honest `UNVERIFIED`/`DISABLED`. |
| OS revocation / Settings removal | `onRevoke()` exists and maps to disabled state; watchdog covers descriptor/reader loss. M0.3 API 35 evidence exists for an earlier evidence build; M4 final-build revocation is unverified. | Test system revocation and app-op revocation on API 26/35; verify callback, DESCRIPTOR loss, and no-callback/watchdog path. |
| Force-stop | Process and TUN are removed by the OS; prior harness showed persisted state could remain while process was gone. Production M4 has no persisted protection state. | Test final APK; confirm process-start reset, no stale authority, and neutral UI after relaunch. |
| Reboot while enabled | No boot receiver; no auto-start. Prior reboot evidence is incomplete or from another build. | Test no auto-start, no stale `PROTECTED`, and `UNVERIFIED` on next launch. Auto-start remains out of scope. |
| FGS interruption | Foreground service with `specialUse` type; API 26 historically had a startup crash that was not fully root-caused; M4 final-build interruption unverified. | Test FGS start, restart, notification removal, task removal, and API 26/35 restrictions; fix only reproduced invariant violations. |
| Notification permission/behavior | App requests `POST_NOTIFICATIONS` on API 33+ before VPN consent; service uses a low-importance private channel. Denial behavior is unverified. | Test grant/deny; confirm the service still fails honestly and the UI does not imply protection when none exists. Avoid nag loops. |
| Wi-Fi/mobile handover | Network callback exists; resolver selection follows current network; M4 handover unverified. | Test handover during active DNS traffic; verify upstream sockets are protected, stale resolvers are not reused as current, and state recovers honestly. |
| DNS upstream failure/recovery | Bounded UDP/TCP forwarding, health probe, degraded state on failure; prior M0.3 evidence exists. | Test failure and recovery on final build; verify `DEGRADED` during failure and no false `PROTECTED` after recovery while policy is absent. |
| Doze / battery optimization | FGS is used; no exact-alarm or wake-lock loop. Prior Doze evidence was harness-level and is not final-APK evidence. | Test Doze/battery saver where possible; separately record platform guarantees and observed behavior. No promise of uninterrupted background execution. |
| WorkManager scheduling/retry | **Not present.** No WorkManager dependency was found in Gradle files. M6 owns the scheduler design. | Assessment only by default. Implementing WorkManager is a dependency change and belongs to M6 unless separately approved. |
| API 26–35 | M4 instrumentation reported API 26 and 35. API 29/31/33 are untested. | Re-run final-build checks on available levels; mark 29/31/33 as untested if no images are available. |
| Keystore invalidation / re-enrollment | Keystore invalidation is detected and requires explicit re-enrollment; M3 instrumentation covers key operations. VPN/Keystore interaction is not a protection dependency in M4. | Verify invalidation does not create a false protection claim or silent re-enrollment. Do not couple DNS pass-through to key validity. |
| Restart while enabled | `START_STICKY`; no persisted authority. Prior process-kill recovery evidence exists but not on final M4 build. | Test service restart and process restart; verify honest state and no stale tunnel ownership. |
| Persisted state after termination | Production state is in memory; no persistence. M0.1’s stale-file hazard belonged to a disposable harness. | Verify absence of stale authority. If persistence is later added by M6, it must remain diagnostic and be reset before evaluation. |

---

## 8. Protection-state invariants and proposed evidence

| Requirement | Current design | Proposed M4.1 evidence |
|---|---|---|
| Stale persisted `PROTECTED` cannot be current evidence | `LocalProtectionStatus.processStart()` is `UNVERIFIED`; no persisted protection state. | JVM process-start test; instrumentation process restart; review that no UI/worker reads a cache as authority. |
| Missing VPN ownership/tunnel evidence cannot claim `PROTECTED` | `ProtectionEvaluator` requires `freshTun`; descriptor/reader loss calls `tunnelLost()`/fail-closed. State is `UNVERIFIED`. | Descriptor-close test; reader-death test; no-`onRevoke` watchdog test; assert not `PROTECTED`. |
| Backend heartbeat acknowledgement cannot upgrade local protection | M4 has no heartbeat; evaluator accepts no server argument. | State-machine test that feeds an acknowledgement signal and asserts no upgrade; document as an invariant for M6. |
| Revocation produces accurate state | `onRevoke()` maps to `DISABLED / VPN_REVOKED`; watchdog covers missed callback. | System revocation and app-op revocation on API 26/35; assert disabled, not degraded or tampered. |
| Unknown conditions do not become tampering claims | Five states contain no tamper state; revocation and stop are neutral. | Fault-injection tests for unexpected exceptions and missing callbacks; assert `UNVERIFIED`/`DEGRADED`/`DISABLED`, never a tamper claim. |
| Offline is not confused with user-disabled protection | `networkUnavailable()` uses `OFFLINE_OR_UNREACHABLE`; user stop/revocation use `DISABLED`. | Airplane mode, network loss, and user stop tests; assert distinct states and reasons. |
| Neutral, non-judgmental messaging | Existing reasons distinguish permission denied, user stopped, revoked, upstream failure, and process start. | UI/copy review plus denied-consent/revocation scenarios; no accusatory language. |

The proposed tests must use the existing five states. They must not add a sixth state or reinterpret `DEGRADED` as a failure to obey.

---

## 9. Proposed test matrix

Identifiers are new and do not reuse M5.1 `ST-*` identifiers.

| ID | Scenario | Proposed class | Current executability |
|---|---|---|---|
| RL-01 | New process starts with no service; state is `UNVERIFIED / PROCESS_START`. | JVM + instrumentation | JVM available in project; device depends on environment |
| RL-02 | Force-stop with active tunnel; relaunch shows no stale protection. | Instrumentation / emulator | Requires device |
| RL-03 | Service process killed while enabled; restart/relaunch is honest. | Instrumentation / emulator | Requires device |
| RL-04 | User or OS revokes VPN consent; state becomes `DISABLED`. | Instrumentation / emulator | Requires device |
| RL-05 | App-op revocation or Settings removal without a clean callback; watchdog still clears ownership. | Instrumentation / emulator | Requires device; prior limitation |
| RL-06 | Reboot while enabled; no auto-start and no stale `PROTECTED`. | Emulator / manual device | Requires reboot-capable device |
| RL-07 | FGS interruption/restart restriction; service does not claim protection when not running. | Instrumentation / emulator | Requires API-specific device |
| RL-08 | Notification permission granted and denied on API 33+; UI/service behavior is truthful. | Instrumentation + UI review | Requires API 33+ device |
| RL-09 | Wi-Fi to mobile handover during DNS traffic; no leak and honest recovery. | Emulator / manual device | Requires controllable networks |
| RL-10 | Network loss and return; `OFFLINE_OR_UNREACHABLE` then honest re-evaluation. | Instrumentation / emulator | Requires device |
| RL-11 | Upstream DNS failure; `DEGRADED / UPSTREAM_FAILURE`. | JVM + instrumentation | Partly JVM |
| RL-12 | Upstream recovery without policy; remains `DEGRADED / PASS_THROUGH_NO_POLICY`. | JVM + instrumentation | Partly JVM |
| RL-13 | Doze/battery saver; observed behavior recorded, no unsupported guarantee. | Emulator / manual device | Requires device |
| RL-14 | WorkManager absence/design decision; no scheduler test claimed. | Documentation | No dependency present |
| RL-15 | API 26 baseline lifecycle and FGS behavior. | Emulator | No AVD currently attached |
| RL-16 | API 29/31/33/35 coverage. | Emulator | No AVD currently attached; 29/31/33 previously untested |
| RL-17 | Keystore invalidation and explicit re-enrollment; no false protection. | Instrumentation + JVM | Partly available |
| RL-18 | Stale persisted `PROTECTED` is ignored after termination. | JVM + instrumentation | Partly available |
| RL-19 | Missing ownership/no callback; state cannot become `PROTECTED`. | JVM + instrumentation | Partly available |
| RL-20 | Backend acknowledgement does not upgrade local state. | JVM | Available |
| RL-21 | Offline versus user-disabled distinction. | JVM + instrumentation | Partly available |
| RL-22 | Unknown/exception path does not produce a tampering claim. | JVM | Available |
| RL-23 | Neutral messaging for denied consent, revocation, and user stop. | UI review | Requires build/device for visual check |

### 9.1 Evidence classes

Every final M4.1 report must separate:

- **Automated unit/JVM** — actually run with the project test task.
- **Instrumentation** — actually run on an attached emulator/device.
- **Emulator** — observed platform behavior on a named API/image.
- **Physical device** — observed OEM/hardware behavior; none available at proposal time.
- **Unverified** — not executed; never described as passing.

Prior M0/M4 results may be cited as historical context but must not be presented as M4.1 acceptance evidence.

---

## 10. Platform guarantees versus observed behavior

M4.1 must keep these categories distinct:

- **Platform guarantee:** documented Android behavior, such as OS revocation calling `onRevoke()` in the normal path, or force-stop removing the process.
- **Observed behavior:** what happened on a specific emulator image, API level, and build.
- **Product limitation:** what Guardrail does not promise, such as uninterrupted background execution under OEM battery management, automatic restart after reboot, or protection after revocation.

The report must not promote an emulator observation into a platform guarantee. In particular:

- Doze and OEM battery management cannot be guaranteed by an app.
- `START_STICKY` is a request for restart, not a guarantee.
- A missing `onRevoke()` callback is not proof of user tampering.
- A healthy DNS tunnel is not `PROTECTED` in M4.
- WorkManager periodic work is not exact and is not present today.

---

## 11. Known gaps and defects to investigate

These are candidates for M4.1, not pre-approved fixes:

1. **Final-M4 platform evidence is incomplete.** The M4 platform report leaves revocation, force-stop, reboot, FGS interruption, Wi-Fi/mobile handover, and physical-device behavior unverified.
2. **No boot receiver, but M4 milestone text mentions one.** The implementation and security review agree on no auto-start; the milestone text is ambiguous. Resolve by documenting the no-auto-start decision, not by adding a receiver.
3. **API 26 FGS crash history.** A foreground-service startup crash occurred in M0.3 and was not fully root-caused. It must be retested on the final build.
4. **No-callback ownership loss.** M0.3 found a false `PROTECTED` after interface loss without `onRevoke()`; the watchdog corrected the design, but the no-callback path was not reproduced on the final v5 build.
5. **No physical hardware.** OEM background management, hardware-backed Keystore, real Settings revocation, and battery behavior cannot be claimed from emulators.
6. **API 29/31/33 untested.** The M4 matrix covered 26 and 35 only.
7. **Notification denial unverified.** The app requests permission but the denied path and its UI/service consequences are not in the M4 evidence.
8. **WorkManager absent.** No dependency, no periodic work, no cadence or retry evidence. This is consistent with M4 but does not satisfy a scheduler requirement.
9. **State evaluator granularity.** `LocalProtectionStatus` tracks service/foreground/ownership separately, while `ProtectionEvaluator` evaluates four evidence booleans. Review whether any path can set `freshTun` without current ownership; do not redesign unless a test demonstrates a violation.
10. **Current environment has no attached device or AVD.** Execution of RL-02 through RL-17 is blocked here until a runnable device is provided.

---

## 12. Proposed execution sequence after approval

1. **Baseline.** Record branch, working tree, final M4 build, existing JVM/instrumentation results, and available API images. Do not alter dependencies.
2. **State tests first.** Add failing tests for the invariants in §8 where coverage is missing, beginning with RL-18 through RL-22.
3. **Lifecycle reproduction.** Run the smallest device scenarios that can reproduce a real defect: process start, force-stop, revocation, no-callback ownership loss, restart.
4. **Minimal fixes.** Fix only reproduced invariant violations. Preserve DNS pass-through and the five-state model.
5. **Platform matrix.** Execute available API levels; record unavailable levels as unverified. Do not substitute emulator output for physical-device claims.
6. **Messaging review.** Check that denied, revoked, offline, degraded, and stopped states use neutral language.
7. **Final verification.** Run the project’s actual Gradle checks and focused tests against the final diff; review the diff for scope.
8. **Report and stop.** Produce the M4.1 report, including exact files, commands, exit codes, API levels, devices, failures, and unverified items. Do not begin M5 or M6.

### 12.1 Definition of done for M4.1

- Reproduced lifecycle defects are fixed or explicitly reported as unresolved.
- State invariants in §8 have evidence, or are marked unverified.
- No stale `PROTECTED` can be shown from persisted or server data.
- Revocation and user stop are distinct from offline and unknown conditions.
- No filtering, backend, schema, artifact, or policy change exists in the diff.
- The final report separates automated, instrumentation, emulator, physical-device, and unverified evidence.
- M6 heartbeat/state/recovery work remains unstarted and its definitions remain intact.

---

## 13. Decisions required before implementation

| ID | Decision | Recommendation |
|---|---|---|
| D1 | Approve the identifier **`M4.1 — Protection Reliability and Lifecycle Hardening`** and leave both existing M6 definitions unchanged. | Approve. |
| D2 | Confirm **no boot receiver / no automatic protection after reboot** for this increment. | Approve preservation of current behavior. Auto-start would be a separate product change. |
| D3 | Decide whether WorkManager is (a) assessed only and deferred to Android M6, or (b) added now with explicit dependency approval. | Choose (a). M4.1 can document the absence and platform constraints without a new dependency. |
| D4 | Decide notification-denied behavior: allow the service to run with a neutral in-app warning, or block start when notifications are denied. | Allow the service and show a neutral warning; blocking protection because a notification is hidden would reduce safety. This is a product-copy decision and must be approved before UI changes. |
| D5 | Provide a runnable emulator/device set for the proposed matrix, or explicitly accept that those rows will be reported unverified. | Provide at least API 26 and 35 first; add 29/31/33 where available. |

Until D1–D5 are resolved, implementation is **BLOCKED FOR REVIEW**. No runtime or test change should be made under this proposal.

### 13.1 Approval record — 2026-11-18

The user authorized **M4.1 — Protection Reliability and Lifecycle Hardening** with the boundaries in §6 and the following decisions:

- **D1 approved:** use M4.1; leave both existing M6 definitions unchanged.
- **D2 approved:** no boot receiver and no automatic protection after reboot.
- **D3(a) approved:** defer WorkManager to Android M6; no dependency added.
- **D4 approved:** allow the service to run when notifications are denied and show neutral in-app messaging; do not block protection solely for a hidden notification.
- **D5 accepted with no device available:** complete JVM and build evidence, and mark device-dependent rows **NOT VERIFIED** rather than claiming runtime verification.

Implementation is recorded in [`M4.1-protection-reliability-report.md`](M4.1-protection-reliability-report.md).

---

## 14. Impact if approved

- Android milestone sequence gains a small hardening stage between M4 and M5.
- M5 remains blocked by its existing 19 `AWAITING` approvals; M4.1 does not unblock or bypass them.
- Android M6 remains the heartbeat/state/recovery milestone and can later consume M4.1 lifecycle evidence.
- Backend M6 remains implemented and untouched.
- The product remains a DNS-only pass-through preview; no filtering or protection claim is added.

---

## 15. Current disposition

**Approved and implemented as M4.1.**

The implementation changed Android runtime code and JVM tests only, within the approved scope. No manifest, Gradle, dependency, backend route, schema, migration, policy artifact, signing key, or deployment configuration was changed. No Git staging, commit, push, or deployment was performed.

The authoritative implementation evidence, commands, API/device matrix, and unverified scenarios are in [`M4.1-protection-reliability-report.md`](M4.1-protection-reliability-report.md). Device-dependent scenarios remain **NOT VERIFIED** because this environment has no attached device or AVD.
