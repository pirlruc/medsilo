#!/usr/bin/env python3
"""Fail when a Compose Text call still embeds a literal (APP-I18N-001)."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
PATTERN = re.compile(r'(?<![A-Za-z])Text\(\s*"')
ROOTS = [ROOT / "app/src/main"]


def main() -> int:
    hits = []
    for base in ROOTS:
        for path in base.rglob("*.kt"):
            for number, line in enumerate(path.read_text().splitlines(), 1):
                if PATTERN.search(line):
                    hits.append(f"{path.relative_to(ROOT)}:{number}:{line.strip()}")
    if hits:
        print("Hardcoded Compose text:", file=sys.stderr)
        print("\n".join(hits), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
