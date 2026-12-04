# Guardrail — Engineering Specification (index and transcription status)

**Status:** Phase 0. Navigational document. It does **not** replace the specification.

## 1. Canonical source

`Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft, 30 pages) at the
repository root is the **source of truth** for product requirements, architecture,
platform behaviour, schema, API surface, security requirements, deployment, and milestones.

This file exists so that engineering work can cite the specification consistently and so
that transcription gaps are visible instead of being silently filled in. If this document
and the PDF disagree, **the PDF wins**; fix this document and record the correction in
[`decisions.md`](decisions.md).

The PDF is preserved unmodified. Renaming, replacing, or regenerating it is a product
decision, not an engineering convenience.

## 2. How the specification was read

The PDF uses subset-embedded CID fonts with `FlateDecode` streams, and no PDF tooling was
installed in this environment (installing one would require dependency approval under
`AGENTS.md` §11). The text was therefore extracted read-only with a standard-library parser.

All 30 pages were recovered. Two categories of loss are known:

| Loss | Effect | Handling |
|---|---|---|
| Typographic ligatures (`ﬁ`, `ﬂ`) | Occasional malformed words | Meaning unaffected; quoted text is paraphrased rather than copied |
| Table and multi-column layout | Dense listings (endpoint tables, column definitions) merged into runs of text | Marked **INFERRED** everywhere they appear; must be checked against the PDF before they become contracts |

**No page numbers are cited in this documentation set**, because the extraction did not
preserve them reliably. Cite sections or quote the text instead.

## 3. Topic map

Section numbers below are as extracted and are believed correct for the sections used
heavily during Phase 0; section boundaries elsewhere are approximate.

| Topic | Specification section (as extracted) | Transcription status |
|---|---|---|
| Product definition, purpose, positioning | Product overview | Reliable (prose) |
| Goals, target users, platform strategy | Goals / strategy | Reliable (prose) |
| Technology stack per platform | §4 (incl. §4.1) | Reliable |
| Repository structure | §5 | Reliable |
| Filtering design, layers, pipeline | §6 (incl. §6.1, §6.2) | Reliable for prose; code sample is Python and conflicts with native enforcement — see ADR-0003 |
| Policy document fields | §6.4 | Transcribed; **confirm field-by-field** |
| API surface | §10 | **Partially recovered (Phase 1).** Base URL, auth paths, `/devices/register`, and the six accountability paths are confirmed; method↔path pairing for §10.2 and all §10.3/§10.5 paths are **UNRECOVERED** |
| Database tables | §11 | **Six** tables (11.1–11.6) confirmed; columns recovered for all six. No audit table exists in the specification |
| Security requirements | §12 (incl. §12.2, §12.3) | Reliable |
| Deployment | §13 | Reliable |
| Testing and acceptance | §14 (incl. §14.4) | Reliable for intent; **acceptance-test labels not reproduced** |
| Milestones | §15 | Reliable |
| Engineering rules (no overclaiming, no surveillance, document limits) | §17 | Reliable |
| Immediate next actions | §18 | Reliable |

Where a requirement identifier (`FR-…`, `NFR-…`) was recovered, this documentation refers
to it by number only when the number was unambiguous. Identifiers are otherwise described
by content. **No requirement identifiers are invented**, and no requirement is added to
fill a gap — gaps are recorded as open questions.

## 4. Requirement themes carried into engineering

Restated in engineering terms, for traceability. These are not new requirements.

**Functional.** Account and device enrollment; policy distribution with versioning;
protection status reporting; heartbeat-based monitoring; protection event ingestion;
accountability contacts with invitation, acceptance, and revocation; notification delivery
to contacts and device holders; sync of policy and state; Android enforcement through a
local DNS filter inside `VpnService`; optional managed (enterprise/supervised) mode; iOS
enforcement where platform capability permits.

**Non-functional.**

| Theme | Requirement as understood |
|---|---|
| Offline enforcement | Filtering must continue with the backend unreachable (NFR-005) |
| Honest state | Protection state must be distinguishable from "app installed" (NFR-007) |
| Idempotency | Repeated reports must not create duplicate events or duplicate alerts (NFR-009) |
| Policy versioning | Devices converge on a versioned policy; stale versions are detectable (NFR-010) |
| Privacy | No browsing history, no content inspection, no surveillance capability |
| Self-hosting | Deployable with Docker Compose on modest infrastructure, free for users |
| Extensibility | Platform and layer additions without schema breaks |

Anything in this table that a reader cannot find in the PDF is a transcription error:
report it rather than treating it as a requirement.

## 5. Known conflicts and ambiguities

1. **Worker queue.** **Resolved (Phase 1, X1):** the specification names no worker framework —
   the Phase 0 claim that it named Celery was an extraction artifact. ARQ stands as a free
   choice (ADR-0002), not a deviation.
2. **Filtering language.** §6.2 shows a Python decision function while §4.1 places
   enforcement in native Kotlin. Resolved by ADR-0003 (shared schema + conformance vectors
   + native implementations + Python reference).
3. **API route table.** Method-to-path mapping for §10.2 is UNRECOVERED, and §10.3/§10.5 paths
   do not appear in the PDF text at all. Routes marked PROPOSED in
   [`api-contracts.md`](api-contracts.md) are engineering design, not transcribed requirements.

4. **Wire token case and policy value types (X6, X7).** Heartbeat values recover as lowercase
   (`"protected"`), and policy category fields as `"block"` strings rather than booleans. The
   recovered value lists are column-scrambled; confirm per field before freezing either
   contract.
4. **Policy scope.** Whether policies attach to a user or to a device is not resolved by
   the extracted text; recorded as an open question.
5. **Device signing algorithm.** The specification requires device-bound credentials but
   does not fix the algorithm; the kickoff requires evaluating ECDSA P-256 against Keystore
   and Keychain/Secure Enclave before finalizing. Recorded as ADR-0004, status
   REQUIRES VALIDATION.

## 6. Change procedure

Changes to product requirements happen in the specification, not in this documentation
set. When the specification changes:

1. Update the PDF (product owner) and bump its version.
2. Re-read the affected sections; do not edit documents from memory of the previous version.
3. Update this index, the affected `docs/` files, and `decisions.md` in one change.
4. Record anything newly inferred as INFERRED until confirmed against the new text.

Documentation must never quietly become the de facto specification by accumulating
invented detail.
