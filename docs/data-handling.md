# Data handling

medsilo holds personal health data, which GDPR Art. 9 treats as special-category data. The org guardrails cover credentials and secrets but have no rule for personal or health data yet, so these rules apply in this repository ([MS-003](issues.yml)). The org rule is proposed as GR-PII-001 ([pirlruc/guardrails#745](https://github.com/pirlruc/guardrails/issues/745)); cite its IDs here once it lands. A pull request that breaks one needs an Epic.

## On the device

| Rule | How it is enforced |
| --- | --- |
| Records are encrypted at rest | One SQLCipher database per person. Attachments (from 0.2.0) are AES-GCM files with a key derived from that person's vault key |
| Keys never sit in plain preferences | Keystore AES-GCM preferences; no `security-crypto` (ANDROID-SEC-001, KT-SEC-005) |
| No cloud copy | `allowBackup=false` and data-extraction rules exclude everything |
| No network by default | The manifest has no `INTERNET` permission. Opt-in WebDAV backup (0.7.0) sends only the encrypted backup over HTTPS (APP-TLS-001) |
| Screens are private | `FLAG_SECURE` on screens that show health data or the PIN (ANDROID-SEC-003) |
| Lockout survives reboot | PIN lockout state is persisted (ANDROID-SEC-004) |

## On-device text recognition (ML Kit)

Measured in the MS-020-T2a spike on an API 36 emulator in airplane mode, with `com.google.mlkit:text-recognition:16.0.1` (bundled Latin model).

- **No network permission.** ML Kit's telemetry transport (`transport-backend-cct`) declares `INTERNET` and `ACCESS_NETWORK_STATE`. The app manifest removes both with `tools:node="remove"`, so the kernel denies sockets to the app's uid. `ManifestNetworkTest` checks the merged manifest in unit tests and `scripts/check-merged-manifest.py` checks the built APKs with `aapt2` (explicit allow-list; `INTERNET` and `ACCESS_NETWORK_STATE` always fail).
- **No crash without `ACCESS_NETWORK_STATE`.** The transport's scheduler logs a caught warning (`TransportRuntime: Error scheduling event ... ACCESS_NETWORK_STATE`) and carries on. 12 recognitions followed by 2 minutes idle produced no `FATAL`, `SecurityException` or `datatransport` log lines on the debug and release builds. No fallback was needed.
- **Telemetry store.** The debug build creates `databases/com.google.android.datatransport.events` in app-private storage. After the recognitions its `events`, `event_metadata`, `event_payloads` and `transport_contexts` tables were all empty: the transport has no permitted backend, so it persists and sends nothing. ML Kit also writes a random `ml_sdk_instance_id` to `shared_prefs/com.google.mlkit.internal.xml`; it holds no text or file names and is never uploaded. Both are cleared with the app data.
- **Residual: in-process native code.** Recognition runs in `libmlkit_google_ocr_pipeline.so` inside the app process, the same residual class as pdfium. It has no network permission, but it can read the decrypted bitmap while it runs. The app never logs recognised text (APP-LOG-001).
- **Release builds.** R8 removes the no-arg constructors of ML Kit's `ComponentRegistrar` classes, which makes the first recognizer call throw. `app/proguard-rules.pro` keeps them.

## Logs and notifications

- Logs carry ids, counts and error classes only, never names, values, analytes, medication or file names (APP-LOG-001).
- Lock-screen notifications use generic text such as "Reminder due". Medication names appear only after unlock.
- Crash reporters and analytics SDKs are not allowed.

## Leaving the device

- Every plaintext export (PDF, CSV, ZIP, `.ics`, calendar event) shows a warning before it leaves the app.
- The family bundle (`.msl`) is encrypted with a passphrase the user chooses.
- Calendar events contain only the text the user approves.
- OCR and parsing run on the device. Cloud OCR and LLM extraction are rejected.
- Health Connect access is requested one data type at a time and is read only.

## Regulatory line

medsilo displays records and does arithmetic: averages, time in range, days of stock left. It does not diagnose, suggest doses, or check interactions, so it stays outside EU MDR medical-device scope. An out-of-range flag repeats only the lab's own reference range.

## Repository

- Fixtures are synthetic. Data-like files (PDF, images, CSV, databases, backups) are tracked only under a `fixtures/synthetic/` folder and carry a `SYNTHETIC-FIXTURE` marker when the format allows text. `scripts/check-no-data-files.sh` enforces this.
- Never paste real reports, screenshots of real records, or real names into issues, pull requests or tests.
