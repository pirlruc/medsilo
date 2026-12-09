# Scanner exceptions and scope filters

Finding suppressions (`mobsf-ignore`, `nosemgrep`, CodeQL `// lgtm`, OSV ignore lists) are not a
fix. Prefer changing the code. If a check is skipped, the skip lives here with **why the code
cannot be the fix**.

Finding suppressions in application source are the rows below.
Other rows are **scope filters** (what the tool is asked to look at).

## Finding suppressions (must stay empty unless a row is added)

| Tool | ID / annotation | Location | Why this is not a code fix | Review |
| --- | --- | --- | --- | --- |
| Kotlin | `@Suppress("DEPRECATION")` `lint-exception: platform-api` | `KeystoreAesGcmKey.requireBiometricEveryUse` | `setUserAuthenticationValidityDurationSeconds(-1)` is the API 26–29 call. `setUserAuthenticationParameters` exists only on API 30+. minSdk 26 is locked. A 14-day `lint-exception-until` would force a deviation or a minSdk bump. | 2027-06-30 |
| semgrep | `nosemgrep: java.android.security.exported_activity.exported_activity` | `AndroidManifest.xml` `MainActivity` | The launcher activity must be exported for `MAIN` / `LAUNCHER`. | 2027-06-30 |
| semgrep | `nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection` | `domain` `AesGcmAead`, `SecretWrap`, `VaultKeyWrap`; `app` `KeystoreBiometricCipherSource` | The rule flags every AES-GCM call. Each seal uses a new IV (`SecureRandom`, or provider-generated for the Keystore key) stored with the ciphertext. Decrypt uses that stored IV. Every blob carries a version byte and binds its purpose or person id as AAD. | 2027-06-30 |
| Android lint | `@Suppress("ApplySharedPref")` | `ObservedCommit` (`commitObserved`) | The slot store needs the synchronous `commit()` result so a failed write is reported, not dropped. `apply()` returns nothing. Code carries `lint-exception-until: 2026-12-16`. | 2026-12-16 |

Room migrations are `AutoMigration` only, so generated SQL stays outside `app/src/main`. Do not add `mobsf-ignore`.

## Scope filters (not finding ignores)

These exclude paths or classpaths the tools should not treat as product code, or set the
CI fail bar (CI-005: High/Critical). They do not mute a known vuln in medsilo source.

| Tool | Filter | Why this is scope, not a fix | Alternative if we “solved it in code” |
| --- | --- | --- | --- |
| semgrep | `--exclude .github/scaffold --exclude docs/guardrails` | Those paths are other repositories’ trees, pinned as submodules. Scanning them reports the analog repo, not medsilo. CI does not check the scaffold out. | Drop the exclude only if the submodule is removed. |
| semgrep | `--severity ERROR` | CI-005 / KT-SEC-002: warning-level community rules are noisy; ERROR fails the job. | `semgrep login` + org pack (LIM-SG). |
| CodeQL | `paths-ignore`: analog dirs, `**/build/**`, `**/generated/**` | Same analog pin; generated/KSP SQL is not authored. | N/A |
| CodeQL / MobSF / OSV | `fail-on-sarif-severity.py --min-severity high` | CI-005: High/Critical fail; medium is printed. | Lower the fail bar only with a recorded deviation. |
| MobSF mobsfscan | Scan `app/src/main` and `domain/src/main` only | Tests, build, analog pins, and KSP output are not the app. Full MobSF APK Docker is not in CI. | Run the MobSF container in a Docker-capable job. |
| OSV Scanner | CycloneDX `includeConfigs` runtime classpaths | Test-only libs (Robolectric, etc.) are not shipped. Runtime include list is the allowlist; a former `skipConfigs: (?i).*test.*` regex was redundant with that allowlist. | Ship those libraries (we do not). |
| OSV Scanner | Gradle BOM instead of APK Syft | Dex APK has almost no Maven coordinates; OSV needs the resolved Gradle graph. | N/A; Syft still uploads an APK SBOM (LIM-SBOM). |

## Agent rule

Do not add a suppression, ignore file, or extra `paths-ignore` to make a scanner green.
Fix the code, or add a row to the tables above with a review date. Never lower Kover 95/95
or CI-005 to clear a finding.
