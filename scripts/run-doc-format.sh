#!/usr/bin/env bash
# Local parity for the docs workflow's shfmt and markdownlint gates.
# Uses host tools when present, otherwise Docker.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if command -v shfmt >/dev/null 2>&1; then
	shfmt --diff scripts/*.sh
else
	docker run --rm -v "$ROOT:/w" -w /w mvdan/shfmt:v3.11.0 --diff scripts/*.sh
fi
if command -v markdownlint-cli2 >/dev/null 2>&1; then
	markdownlint-cli2
else
	docker run --rm -v "$ROOT:/w" -w /w davidanson/markdownlint-cli2:v0.18.1
fi
