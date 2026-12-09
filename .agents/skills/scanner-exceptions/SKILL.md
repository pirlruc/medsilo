---
name: scanner-exceptions
description: 'Scanner ignore rules must be documented; prefer a code fix. Use when editing files that match: .github/workflows/security.yml,.github/codeql/**,scripts/run-*.sh,scripts/fail-on-sarif-severity.py,docs/scanner-exceptions.md,**/MedsiloDatabase.kt.'
paths: .github/workflows/security.yml,.github/codeql/**,scripts/run-*.sh,scripts/fail-on-sarif-severity.py,docs/scanner-exceptions.md,**/MedsiloDatabase.kt
disable-model-invocation: true
---

<!-- Generated from .cursor/ by scripts/render-agent-instructions.py. Edit the source under .cursor/, then re-run that script. -->

Cursor applies the matching `.cursor/rules` file by glob and does not auto-invoke this skill. Antigravity follows it when the description matches. Claude Code reads `.claude/rules/` instead.

# Scanner exceptions

Do not add `mobsf-ignore`, `nosemgrep`, CodeQL suppressions, OSV ignore lists, or extra
`paths-ignore` / `--exclude` entries to make a check pass.

1. Fix the code (example: Room `AutoMigration` instead of annotated `execSQL`).
2. If the skip is **scope** (analog pins, `build/`, test classpaths), add a row to
   [`docs/scanner-exceptions.md`](https://github.com/pirlruc/medsilo/blob/main/docs/scanner-exceptions.md) explaining why this is
   not a product finding and why a code change is the wrong tool.
3. Finding-level ignores are allowed only with a table row: rule id, location, why the
   code cannot be the fix, and a review date.

Guardrails-compliance already forbids silent suppressions. This file is the MedSilo-specific
place those scanner skips must be listed.
