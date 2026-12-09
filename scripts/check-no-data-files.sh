#!/bin/sh
# Fail when a tracked file looks like personal health data (docs/data-handling.md).
set -eu

cd "$(git rev-parse --show-toplevel)"

git ls-files -z | python3 -c '
import sys

data_ext = (
    ".pdf", ".csv", ".xls", ".xlsx", ".jpg", ".jpeg", ".heic", ".tif", ".tiff",
    ".db", ".sqlite", ".msl", ".ics", ".dcm", ".hl7", ".fhir.json",
)
marked = (".csv", ".ics", ".hl7", ".fhir.json")
bad = []
missing = []
for item in sys.stdin.buffer.read().split(b"\0"):
    if not item:
        continue
    path = item.decode()
    if not path.lower().endswith(data_ext):
        continue
    if "fixtures/synthetic/" not in path:
        bad.append(path)
        continue
    if path.lower().endswith(marked) and b"SYNTHETIC-FIXTURE" not in open(path, "rb").read():
        missing.append(path)
for path in bad:
    print(f"data file outside fixtures/synthetic/: {path}", file=sys.stderr)
for path in missing:
    print(f"synthetic fixture missing SYNTHETIC-FIXTURE marker: {path}", file=sys.stderr)
if bad or missing:
    sys.exit(1)
print("no personal data files tracked")
'
