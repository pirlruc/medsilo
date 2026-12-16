# Architecture

medsilo is an offline Android app for family medical records. Records do not leave the phone unless the user exports them. The design follows [finsilo](https://github.com/pirlruc/finsilo): two Gradle modules, constructor injection through a hand-written `AppContainer`, and no DI framework. The decision record is Epic [MS-001](issues.yml).

## Modules

| Module | Holds | Android APIs |
| --- | --- | --- |
| `:domain` | Models, use cases, lock crypto, random person ids and the people registry codec; later the lab parser, analyte catalogue, refill maths, CSV parsers and backup codec | None |
| `:app` | Room + SQLCipher, Keystore-backed preferences, lock screens, Compose UI; later the attachment store, OCR, calendar, Health Connect and notifications | Yes |

## Actors

| Actor | What it can do |
| --- | --- |
| Device owner | Unlocks with a PIN or biometrics, manages family members' profiles and records, and exports files |
| Compose UI | Shows profiles and records. It does not hold the database key after the session ends |
| Domain | Pure logic with no Android APIs and no network client |
| Room and SQLCipher | One encrypted database per person, named by a random id; the names are in the registry slot sealed by the Keystore |
| Android Keystore | Wraps the database key and the preference secrets. The PIN and recovery code are stored only as PBKDF2 hashes |

## External interfaces

Version 0.1.0 has none: no internet permission, no server, no file import. Later phases add only these, each behind a user action:

| Interface | Phase | Direction |
| --- | --- | --- |
| Document picker and camera (no Play-services document scanner) | 1–2 | In |
| ML Kit text recognition (bundled, on-device) | 2 | Local |
| Health Connect (read only, Android 14 and later, framework client) and meter CSV files | 3 | In |
| `CalendarContract` device calendars (direct mode, through `CalendarPort` / `ContentResolverCalendar`, owned by `CalendarWriter` and `PersonCalendarCleanup`) and `.ics` files through `ExportFiles` | 5 | Out |
| Share sheet, email, `.msl` bundle, opt-in HTTPS WebDAV | 6 | Out |

## Reminder engine

Reminders must fire while the vault is closed, so they do not read the SQLCipher databases. `ReminderServices` (`com.pirlruc.medsilo.reminder`) owns the `medsilo_reminders` Keystore-AEAD preferences (rules, ledger, queue) under one monitor on its own single-thread executor. The domain `ReminderReconciler` plans what to post, arm or drop from the rules, ledger and clock; the app side only executes the plan.

| Piece | Role |
| --- | --- |
| `MedicationRepository` | After each write, publishes the person's rules; drains the queue into `dose_log` through `DoseLogWriter.merge` on open |
| `AppointmentRepository` | Appointments of the open person (MS-050, schema v6): create, update by revision, cancel, delete, search, and upcoming/past buckets. `AppointmentEventDao` and `CalendarSettingDao` belong to `CalendarWriter` |
| `CalendarWriter` | One per open vault (`OpenVault.calendarWriter`), one mutex, every call through `Vault`. Pending link first, then the provider insert, then a compare-and-set commit with read-back (a lost commit deletes its own insert). Recovery by hidden event id. Pure decisions (deletion, adoption, consent, gates, section state) live in `:domain` (`CalendarPlan`, `CalendarAccessRules`, `CalendarSection`) |
| `PersonCalendarCleanup` | Before a person is deleted: quiesces the open writer, reads the links from the named file read-only (`PersonDatabaseReader`), zeroes the key, removes events, returns `Done`, `Skipped`, `TimedOut` or `Cancelled` |
| `ExportFiles`, `IcsExport`, `ShareSheet` | `com.pirlruc.medsilo.export` (MS-050-T2a-1). `ExportFiles` is the only owner of `cache/export/<random>/event.ics`: it sweeps files older than 15 minutes (or with a negative age) at start, on every activity start, at unlock and before each export, on a session-scoped timer, and wipes all at session close. `IcsExport` builds the warning and the file from the domain `EventText` and `IcsWriter`; `ShareSheet` is an `ACTION_SEND` chooser with a one-off read grant through the `FileProvider` and no text extras |
| `AlarmScheduler` | Exact alarm if `canScheduleExactAlarms()`, otherwise inexact, plus an inexact backup under a separate request code |
| `AlarmReceiver`, `DoseActionReceiver`, `SystemEventReceiver` | Not exported, no `directBootAware`, no `android:process`; the manifest allow-list is exactly five actions. Work runs under `goAsync` with an 8 s timeout |
| `ReminderNotifier` | Generic public text, PRIVATE visibility, local only, immutable explicit PendingIntents told apart by data URI |
| `MainActivity` | Parks a tapped alias in memory and routes only after unlock |

Taken and Skip while locked are queued (a full queue refuses the append) and drained into the database after unlock. Rules carry the person id so that prune and delete can map an alias back to a person. WorkManager is not used. See [data-handling.md](data-handling.md#reminders-while-locked) for the privacy rules R1-R8.

## Who is open

The open vault (`AppContainer.openVault()`) is the single source of the person on screen. `RecordsSession` carries its `personId`, the records title is built from it (`personTitle`), the "another person is open" check compares the section's saved id with it, and `HomeViewModel` reads it again at every unlock, because that model outlives a lock and unlock may open someone else than before (the active person is damaged, or their records are missing). Unlock tries the active person, then the owner, then the others, and moves on when a database cannot be opened; the stored choice is never changed by that.

## Planned data model

`Person`, `Record` (EXAM, CONSULTATION, SICK_LEAVE, LAB_PANEL, VACCINE, OTHER), `Attachment`, `LabResult`, `Analyte`, `GlucoseReading`, `Measurement`, `Medication`, `DoseSchedule`, `DoseLog`, `StockEvent`, `Appointment`, `EmergencyInfo`. Appointments (v6) are stored as wall time plus zone; the instant is resolved at read time and `starts_at_ms` only sorts. `appointment` is written with insert-or-update by revision, never `@Upsert`, because `ics_uid` has a unique index that is not the key. Room 2 with `@Upsert`, exported schemas and AutoMigrations (APP-SQL-001).

## Attack surface

- Reminder index and notifications: an encrypted file with no names; generic lock-screen text; immutable PendingIntents; see R1-R8 in [data-handling.md](data-handling.md#reminders-while-locked).
- A lost or stolen phone: covered by SQLCipher, the PIN with a lockout that survives reboot, and the 15-minute key wipe.
- Shoulder-surfing and screenshots: `FLAG_SECURE`, and generic lock-screen notification text.
- Health Connect (MS-030): the manifest requests three read permissions (blood glucose, blood pressure, weight), asked for one at a time, and no write, history or background permission. `HealthConnectReader` is the only file that imports the client, and it is never called below Android 14. The client library's exported bind service is removed from the manifest and there is no `<queries>` package. The one exported entry besides the launcher is `ViewPermissionUsageActivity`, a hardened activity (`singleInstance`, empty task affinity) that shows the same static rationale screen, guarded by `START_VIEW_PERMISSION_USAGE`, a permission only the system can hold. `scripts/check-merged-manifest.py` checks the exact set of exported components, the empty `<queries>` list and the absent service in the built APKs.
- Picked CSV files: read once, at most 8 MiB, in 64 KiB chunks, decoded, then the buffer is zeroed. The URI and file name are not kept.
- Untrusted files (from 0.2.0): every parser has a fuzz or property test (APP-PARSE-001).
- Plaintext exports: a warning before the file leaves the app; see [data handling](data-handling.md). `.ics` files live only in `cache/export/` behind the `FileProvider` (one `cache-path`, not exported, read grant per URI). `scripts/check-merged-manifest.py` pins every merged provider, the `<queries>` intents, and the `file_paths` entries (read through the provider's meta-data resource id, because R8 renames the XML in release), so a new path or exported provider fails the check.
