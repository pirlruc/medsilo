# Architecture

medsilo is an offline Android app for family medical records. Records do not leave the phone unless the user exports them. The design follows [finsilo](https://github.com/pirlruc/finsilo): two Gradle modules, constructor injection through a hand-written `AppContainer`, and no DI framework. The decision record is Epic [MS-001](issues.yml).

## Modules

| Module | Holds | Android APIs |
| --- | --- | --- |
| `:domain` | Models, use cases, lock crypto, the person-vault registry; later the lab parser, analyte catalogue, refill maths, CSV parsers and backup codec | None |
| `:app` | Room + SQLCipher, Keystore-backed preferences, lock screens, Compose UI; later the attachment store, OCR, calendar, Health Connect and notifications | Yes |

## Actors

| Actor | What it can do |
| --- | --- |
| Device owner | Unlocks with a PIN or biometrics, manages family members' profiles and records, and exports files |
| Compose UI | Shows profiles and records. It does not hold the database key after the session ends |
| Domain | Pure logic with no Android APIs and no network client |
| Room and SQLCipher | One encrypted database per person, listed in the vault registry |
| Android Keystore | Wraps the database key and the preference secrets. The PIN and recovery code are stored only as PBKDF2 hashes |

## External interfaces

Version 0.1.0 has none: no internet permission, no server, no file import. Later phases add only these, each behind a user action:

| Interface | Phase | Direction |
| --- | --- | --- |
| Document picker and camera (no Play-services document scanner) | 1–2 | In |
| ML Kit text recognition (bundled, on-device) | 2 | Local |
| Health Connect (read only) and meter CSV files | 3 | In |
| `CalendarContract` device calendars and `.ics` files | 5 | Out |
| Share sheet, email, `.msl` bundle, opt-in HTTPS WebDAV | 6 | Out |

## Planned data model

`Person`, `Record` (EXAM, CONSULTATION, SICK_LEAVE, LAB_PANEL, VACCINE, OTHER), `Attachment`, `LabResult`, `Analyte`, `GlucoseReading`, `Measurement`, `Medication`, `DoseSchedule`, `DoseLog`, `StockEvent`, `Appointment`, `EmergencyInfo`. Room 2 with `@Upsert`, exported schemas and AutoMigrations (APP-SQL-001).

## Attack surface

- A lost or stolen phone: covered by SQLCipher, the PIN with a lockout that survives reboot, and the 15-minute key wipe.
- Shoulder-surfing and screenshots: `FLAG_SECURE`, and generic lock-screen notification text.
- Untrusted files (from 0.2.0): every parser has a fuzz or property test (APP-PARSE-001).
- Plaintext exports: a warning before the file leaves the app; see [data handling](data-handling.md).
