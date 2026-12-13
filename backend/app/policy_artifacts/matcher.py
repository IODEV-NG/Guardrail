"""Reference matcher (M5.1-PREC §4). The Kotlin `PolicyIndex` mirrors it.

Per category: among all matching block and allow rules, the most specific wins
(label depth first, exact before suffix at equal depth); at identical
specificity block wins. Categories vote independently; any block blocks, and
the reported category is the first in the fixed order.

Query names are matched by label suffix. A query whose labels fall outside the
rule grammar (for example `_dmarc.x`) is still matched against its parent
names, so an odd leading label can never step around a suffix block.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass

from app.policy_artifacts.format import CATEGORY_ORDER


@dataclass(frozen=True)
class Decision:
    blocked: bool
    category: str | None = None


_FORWARD = Decision(False)


class PolicyMatcher:
    def __init__(
        self, rules: Mapping[str, Mapping[str, Sequence[tuple[str, bool]]]]
    ) -> None:
        # category -> {(domain, exact): is_block}; block overrides allow on a tie.
        self._tables: list[tuple[str, dict[tuple[str, bool], bool]]] = []
        for category in CATEGORY_ORDER:
            effects = rules.get(category)
            if not effects:
                continue
            table: dict[tuple[str, bool], bool] = {}
            for rule in effects.get("allow", ()):
                table[rule] = False
            for rule in effects.get("block", ()):
                table[rule] = True
            self._tables.append((category, table))

    def decide(self, qname: str) -> Decision:
        name = qname.lower().rstrip(".")
        labels = name.split(".")
        for category, table in self._tables:
            if self._category_blocks(table, labels):
                return Decision(True, category)
        return _FORWARD

    @staticmethod
    def _category_blocks(table: Mapping[tuple[str, bool], bool], labels: list[str]) -> bool:
        # Walk from the full name (deepest) to the shortest suffix; the first hit
        # is the most specific. At the full name, exact outranks suffix.
        for start in range(len(labels) - 1):
            candidate = ".".join(labels[start:])
            if start == 0:
                exact = table.get((candidate, True))
                if exact is not None:
                    return exact
            suffix = table.get((candidate, False))
            if suffix is not None:
                return suffix
        return False
