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
