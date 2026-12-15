# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.5.1] - 2026-12-15

> **Uninstall 0.5.0 or earlier first.** This version does not migrate older installs: it cannot open their records, shows a fixed explanation and deletes nothing. Uninstalling MedSilo deletes the old records.

### Changed

- Each person now has a random 16-character id that is never reused. It names the person's database, attachment folder and key, and no name appears in any file name, preference key or plaintext file (MS-071). **Uninstall 0.5.0 or earlier first:** this version cannot open their records, shows a fixed explanation and deletes nothing.
- The names of people are kept in the Keystore-sealed credentials file instead of a plaintext file, and are readable by the app before the PIN. They are not stored in clear from this version.
- A name may now use any script and must be 1 to 60 characters; the same name in another case, in another Unicode form, or as the owner's "Me" is refused. When a person cannot be saved because of storage, the app now says so instead of saying the name is in use.

### Fixed

- A missing or empty database file is never replaced by an empty one while the person has attachments, and the attachments are no longer swept after such an open.
- A damaged or cut credentials file is no longer taken for a new install: setup is refused and nothing is overwritten.
- Adding a person is written together with its key and synced to storage; a write that fails leaves no person in memory or on disk. Deleting a person that is interrupted stays visible as "Finish delete".
- An unreadable list of names shows the people as "Person 1", "Person 2" and refuses add and delete instead of guessing, and a made-up "Person N" is never stored in a database, even when only one read of the names fails.
- Records can no longer appear under another person's name after the session expires or the screen is recreated: the person is taken from the open records, and the home screen is read again at every unlock.
- A database file that is only a header, or empty while its log is left, is no longer opened over existing attachments.
- Deleting a person no longer ends the open person's session: attachments, readings and medicine reminders keep working. Delete still waits for the deleted person's own work.
- One damaged database no longer locks everyone out: unlock tries the other people in turn, without changing the stored choice or writing to the damaged one. Tapping a person whose records are missing, or whose file exists but will not open, no longer closes the open person or changes the stored choice.
- A person's name is refused when it equals the owner's label in any language of the app ("Me" or "Eu"), whatever language the phone uses when it is typed.
- The names list stays readable if a stored name is in another Unicode form: it is read against a fixed rule, and only new names are composed to NFC.
- Deleting a person refuses while a session of theirs that was opened and left again is still running.
- While the app is blocked, old camera photos and decrypted PDFs are still removed; no attachment is touched.

## [0.5.0] - 2026-12-12

### Added

- Medicines per person, with schedules (daily, weekdays or every N days at set times of day), a dose size in stock units, and a Today list to mark each dose Taken or Skipped (MS-040).
- Dose history per medicine, stock counts and refills, and an estimated refill date with a reminder a chosen number of days before (default 7). As-needed medicines get no reminders and no estimate.
- Dose and refill reminders that keep working while the app is locked and after a restart or time-zone change. Notifications show only "Reminder due" or "Refill reminder", never a name, and stay on the phone.
- Taken, Skip and Snooze on the notification after the phone is unlocked (Snooze only on Android 8-11); choices made while the app is locked are saved the next time it is unlocked.
- Reminder settings for notifications and exact timing, and a reminders switch per medicine.

### Changed

- The database moves to version 5 with new medicine tables; existing data is kept as it is.
- The app now requests notification, exact-alarm and restart permissions. Without exact timing, reminders can arrive up to about an hour after the set time.
- The privacy policy and data-handling notes describe the encrypted reminder index and what notifications show.

## [0.4.0] - 2026-12-11

### Added

- Trends for each lab test across reports, drawn with the reference range each lab printed, plus a table of the same values (MS-030).
- A readings log for glucose, blood pressure and weight, with manual entry and edit.
- Glucose average, minimum, maximum, count and the share of readings below, within and above a display range you choose (default 70–180 mg/dL). No estimated HbA1c and no targets.
- Import from LibreView and meter CSV files, with a preview before saving, duplicate skipping, and Undo for recent imports.
- Read-only import of glucose, blood pressure and weight from Health Connect on Android 14 and later, asking for one permission at a time.
- A privacy policy in `docs/privacy-policy.md`.

### Changed

- The database moves to version 4 with new reading tables; existing records and lab results are kept as they are.
- Switching to a person whose database cannot be opened now shows a fixed message instead of crashing.
- The manifest check now also verifies the exact set of exported components.

### Security

- Raised the transitive guava dependency to 33.8.0-android for CVE-2026-102554.
- The Health Connect permission-usage entry is a dedicated exported activity guarded by
  `START_VIEW_PERMISSION_USAGE`, single-instance with an empty task affinity (StrandHogg 2.0).

## [0.3.0] - 2026-12-11

### Added

- Read lab values from a photo or PDF already attached to a record, using on-device text recognition (MS-020). The app shows the proposed rows to review, edit, accept or remove; nothing is saved until you confirm.
- A catalogue of 69 common lab tests with Portuguese and English names and exact unit conversions. Out-of-range flags only repeat the range printed by the lab.
- Lab results on the record detail screen, and search over the text of a confirmed report.

### Changed

- The app declares no network permission. The ML Kit telemetry libraries are present but cannot send anything.
- Record screens clear decrypted data when the app locks out or switches person (MS-020-T4).
- A database that fails to open leaves the app fully locked with a fixed message.
- The licence gate honours the recorded SC-LIC-001 deviation for the ML Kit and Play services libraries through `config/license-exemptions.yml`.

## [0.2.0] - 2026-12-10

### Added

- Medical records per person: exam, consultation, sick leave, lab panel, vaccine and other, with tags and accent-insensitive search (MS-010).
- Encrypted attachments: PDF, JPEG, PNG and HEIF from the document picker or the camera, stored in a chunked AES-GCM format keyed from each person's key and deleted with the record or the person.
- Image and PDF viewer that closes the document when the app leaves the screen.
- Build and run from Android Studio after `scripts/setup-android-studio.sh` (MS-002-T4).

### Changed

- Semgrep runs the org `p/kotlin` config with the Actions and secrets packs (KT-SEC-002).

## [0.1.0] - 2026-12-09

### Added

- App lock with one PIN, a recovery code and optional biometrics over a master key that wraps a random key per person (MS-004).
- Person profiles, each in its own SQLCipher database (MS-001).
