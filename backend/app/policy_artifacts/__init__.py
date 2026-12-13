"""Signed DNS policy artifacts (`GRDPOL1`), M5.4 synthetic slice.

This package is the *producer* side of the policy contract described in
`docs/frontend-implementation/M5.1-*.md` and `docs/launch/product-owner-decisions.md`
(PO-02, PO-04, PO-05, PO-06). The Android client in `android/core/policy` is the
verifier. Both sides are pinned to the same golden vectors under
`android/core/policy/src/test/resources/grdpol/`.

What is synthetic and what is not
---------------------------------
The *code path* is the production code path. Only two inputs are synthetic in
M5.4 and both are swapped by configuration, not by code changes:

* the rule source: `tests/fixtures/policy/synthetic_source.json` uses
  reserved `.test` domains only (RFC 6761);
* the signing key: tests and `cli.py vectors` generate a throwaway P-256 key
  in memory and discard it. Production signs through a `Signer` backed by an
  HSM/offline host (PO-03), and the app ships the matching public keyring.
"""
