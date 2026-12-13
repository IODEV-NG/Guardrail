"""Command line entry points.

    python -m app.policy_artifacts.cli vectors --source S --out DIR
        Regenerate the golden conformance corpus with a fresh throwaway key.

Building a production artifact is deliberately not exposed here: production
signing runs on the offline host / HSM (PO-03) with a reviewed source.
"""

from __future__ import annotations

import argparse
from pathlib import Path

from app.policy_artifacts.vectors import write_corpus


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="policy-artifacts")
    sub = parser.add_subparsers(dest="command", required=True)
    vectors = sub.add_parser("vectors", help="regenerate the golden corpus")
    vectors.add_argument("--source", type=Path, required=True)
    vectors.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)
    if args.command == "vectors":
        index = write_corpus(args.source, args.out)
        print(f"wrote {len(index['rejections'])} rejection vectors and 1 valid artifact")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
