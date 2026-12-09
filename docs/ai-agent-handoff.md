# AI agent handoff — medsilo

## Identity

Offline Android app for a family's medical records (`com.pirlruc.medsilo`). Two modules: `:domain` (pure JVM) and `:app` (Compose), copied from [finsilo](https://github.com/pirlruc/finsilo) with constructor injection through `AppContainer` in `MedsiloApplication.kt`. Backlog: [issues.yml](issues.yml). Architecture: [architecture.md](architecture.md). Privacy rules: [data-handling.md](data-handling.md).

## Current slice

Phase 0 — Foundation (0.1.0), branch `feature-bootstrap`, PR into `main` on the public repo [pirlruc/medsilo](https://github.com/pirlruc/medsilo).

| Epic | State |
| --- | --- |
| MS-001 Offline-first app from finsilo | Skeleton built: lock, person profiles, per-person SQLCipher DB v1 |
| MS-002 Tooling and CI parity | Scaffold app archetype, guardrails 1.21.0, github-scaffold 1.20.0, finsilo CI callers |
| MS-003 Health-data handling | `docs/data-handling.md` and `scripts/check-no-data-files.sh` done; upstream guardrail proposal waits for owner approval |
| MS-004 One app lock, master key over per-person keys | Implemented: `:domain` `Keyring`, `SecretWrap`, `VaultKeyWrap`, `SlotStore`; `:app` `PrefsSlotStore`, `BiometricMasterWrap`, `KeystoreBiometricCipherSource`; person delete destroys the key first |

## How to run checks

```bash
export JAVA_HOME=/opt/android-studio/jbr ANDROID_HOME=$HOME/Android/Sdk
./gradlew --max-workers=6 -Dorg.gradle.jvmargs=-Xmx3g :domain:test :domain:koverVerify :app:testDebugUnitTest :app:koverVerifyDebug :app:assembleDebug
bash scripts/check-ci-local.sh
python3 .github/scaffold/scripts/issues-sync.py --repo pirlruc/medsilo --yaml docs/issues.yml --validate-only
```

## Pins

- `docs/guardrails` at 1.21.0, `.github/scaffold` at 1.20.0 (`scripts/analog-pins.env`).
- androiddevops 1.12.2 (`ba380335…`) and commondevops as in finsilo's callers.
- Toolchain as finsilo: AGP 9.5.2, Kotlin 2.4.21, Gradle 9.9.1, compileSdk/targetSdk 37, minSdk 26, Room 2.8.5, SQLCipher 4.20.0.

## Coverage

`:domain` 100% line / 97.5% branch. `:app` 96.3% line / 79.2% branch under a KT-TEST-002 `branch_coverage` deviation (79, Epic MS-002, review 2027-06-30) for Compose compiler skip branches. Upstream proposal: GR-COMPOSE-COV-001, [pirlruc/guardrails#742](https://github.com/pirlruc/guardrails/issues/742). Drop the deviation when it lands.

## Known pitfalls

All of finsilo's apply. The ones most likely to bite:

- Stay on Room 2 with `SupportOpenHelperFactory`. Use `@Upsert`, never `@Insert(REPLACE)` on parent rows.
- No `androidx.security-crypto`. Robolectric has no `AndroidKeyStore`, so logic takes an injected AEAD.
- Do not set `jvmToolchain(17)`; target 17 through `compilerOptions`. `org.gradle.warning.mode=fail` needs `gradle/kover-visibility`.
- There is no API 37 emulator image; smoke on API 35/36.
- Repo-owned `.cursor/rules/scanner-exceptions.mdc` links to `docs/scanner-exceptions.md` by GitHub URL, because the rendered copy in `.agents/skills/<name>/` sits at a different depth.
- The repo is public like finsilo. Private guardrails and github-scaffold pins are read through `GUARDRAILS_READ_TOKEN`; never commit real health data.
- No git identity is configured on this host; commit with `-c user.name=… -c user.email=…` and `-s` (DCO).
- `ObservedCommit` carries `@Suppress("ApplySharedPref")` with `lint-exception-until: 2026-12-16`; renew or replace it before that date or `check-lint-exceptions.py` fails.
- FLAG_SECURE makes emulator screenshots black; smoke checks read `uiautomator dump` text.
- Health data: synthetic fixtures only; no PHI in logs, notifications or issues.

## Suggested next work

1. Get the bootstrap PR green and merged; copy finsilo's `default-branch` and `tags` rulesets; run `setup-issue-scaffold.sh` and `issues-sync.py`.
2. Phase 1: MS-010-T1 attachment-store design with `architect-critical`.

## Recent history

- `feat: bootstrap medsilo from the finsilo baseline` (`13be140`)
- `feat(lock): one app lock with a master key over per-person keys` (`67e14d3`)
- `docs(handoff): record phase 0 state` (`9b0b7ce`)
- `docs(deviations): cite the guardrails epic for the compose branch gap` (`1a4ac74`)

*Last updated: 2026-12-09*
