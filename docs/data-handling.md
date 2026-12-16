# Data handling

medsilo holds personal health data, which GDPR Art. 9 treats as special-category data. The org guardrails cover credentials and secrets but have no rule for personal or health data yet, so these rules apply in this repository ([MS-003](issues.yml)). The org rule is proposed as GR-PII-001 ([pirlruc/guardrails#745](https://github.com/pirlruc/guardrails/issues/745)); cite its IDs here once it lands. A pull request that breaks one needs an Epic.

## On the device

| Rule | How it is enforced |
| --- | --- |
| Records are encrypted at rest | One SQLCipher database per person, which also holds the glucose, blood pressure and weight readings (`reading`) and the glucose display setting (`glucose_setting`). From 0.6.0 (schema v6) it also holds the appointments (`appointment`, with the full-text index `appointment_fts`), this device's calendar copy of each (`appointment_event`), the link to a visit record (`appointment_record`) and the calendar choice (`calendar_setting`). Their text (reason, provider, place, prep notes, own event title) and the calendar account and calendar names are as sensitive as a record and never leave the file by default, and are never logged or used in a file name or test tag. A LibreView reading's source key (`lv:<serial>:…`) carries the sensor serial; it sits inside that encrypted database only. Attachments (from 0.2.0) are AES-GCM files with a key derived from that person's vault key |
| Keys never sit in plain preferences | Keystore AES-GCM preferences; no `security-crypto` (ANDROID-SEC-001, KT-SEC-005) |
| No cloud copy | `allowBackup=false` and data-extraction rules exclude everything |
| No network by default | The manifest has no `INTERNET` permission. Opt-in WebDAV backup (0.7.0) sends only the encrypted backup over HTTPS (APP-TLS-001) |
| Screens are private | `FLAG_SECURE` on screens that show health data or the PIN (ANDROID-SEC-003) |
| Lockout survives reboot | PIN lockout state is persisted (ANDROID-SEC-004). Lockout and PIN writes are not fsynced (known gap P3): a power loss right after a wrong PIN can lose that attempt, and one right after a PIN change can bring the old PIN back |

## People

How a person is stored since 0.5.1 (MS-071). Installs of 0.5.0 and earlier are not migrated: uninstall them first.

- **Id.** One random id per person, 16 characters `0-9a-f` from 8 bytes of `SecureRandom`. It names `medsilo-<id>.db`, `attachments/<id>/`, the key slot `vault.<id>`, the attachment key derivation, the reminder rules and `person_profile.id`. It is never reused: a new id is drawn again while a row, a key slot, a database file or an attachment directory has it. The owner stays `default` and `medsilo.db`. 16 is a limit: the reminder rules codec drops a longer id, and attachment paths accept only letters and digits.
- **Names.** Trimmed, control characters turned into spaces, 1 to 60 characters, and refused when equal to another person's name or to the owner's label in any language the app is translated into ("Me", "Eu") ignoring case, and written in Unicode composed form (NFC), so one name typed two ways is one name. They are kept only in the `lock.people` slot of `medsilo_credentials` (Keystore AES-GCM, the same seal as the key slots) and in the person's own encrypted database. No file name, preference key or plaintext file holds a name; since 0.5.1 they are not stored in clear. An uninstall does not wipe flash remnants or old bug reports.
- **Readable before the PIN.** The names are sealed by the Keystore, not by the PIN, so the app reads them before unlock. Code running as the app's uid or as root, after the device's first unlock since boot, can read them. The owner decided to accept this.
- **Registry text.** `medsilo.people.v1`, then one `P|<id>|<label>` line per person besides the owner. Decoding is strict: one bad line, a repeated id or another header makes the whole value unreadable, and the writer refuses rows that do not read back equal. A label is checked against a frozen v1 rule (trimmed, no control characters, 1 to 60 UTF-16 units), not against the input normalizer, so a label in another Unicode form still reads; NFC applies only when a name is typed.
- **Atomic with the key.** A new person's key slot and registry row are one `SlotStore.commit`, followed by an fsync of the file and its directory. A `commit()` that returns false puts the earlier values back in memory (`KeystoreAesGcmPreferences`). Setup writes the empty registry in its own commit, so a set-up app always has `lock.people`.
- **Delete order.** Leave the person and stop their work, remove the key slot and fsync, remove reminder state, delete attachments and database files and check they are gone, then remove the row. Any failure leaves the row visible as "Finish delete"; repeating is safe. Deleting a person ends only that person's own session, so the open person keeps working; delete waits for the work that belonged to the deleted person before their files go, and refuses while that person is open again or any session of theirs that was cancelled earlier is still running (so a person who was reopened and left again meanwhile is not deleted under a running write); the delete then answers false and is repeated. Between the join and that check a session can still start and end, but it needs the container's monitor, which the final step holds until the key is gone. A create or setup that fails is undone; only when the undo cannot be written either does the new person (or the setup) stay, in memory and on disk alike. `createPerson` then answers `StorageFailed`, never `NameRefused`, so the app says the person could not be saved and to check the list, and shows "name in use" only for a refused name.
- **Deleted files are not synced.** Removing a person's database and attachment files is not followed by an fsync of their directories. After a power loss a deleted person's database file can come back with no row and no key: nobody can read it and nothing removes it. That is accepted for now.

### States the app refuses to guess

| State | When | What the app does |
| --- | --- | --- |
| Registry unreadable | `lock.people` is present but does not decrypt or decode | Lists the owner and every `vault.<id>` slot as "Person 1", "Person 2", and they open normally. Add and delete are refused, the registry is never written, and there is no sweep of people, no prune and no profile row for a made-up name (one registry read decides both the label and whether it may be stored). |
| Old install (`OLD_INSTALL`) | Set up, but `lock.people` is absent: made by 0.5.0 or earlier | A fixed explanation replaces the lock screen. No unlock, no biometric prompt, no sweep of attachments or prune, no write to credentials or records. Only temporary files are still cleaned: camera photos older than 15 minutes and decrypted PDFs, which are not records, credentials or attachments. The plaintext `medsilo-people.txt` of 0.5.0 and its names stay until the uninstall. Reminders already set go on until the uninstall. Uninstall MedSilo and install it again; that deletes the old records. |
| Keys lost (`KEYS_LOST`) | Not set up, yet a `vault.*`, PIN, recovery or registry slot, a `medsilo*.db` file or an attachment `.bin` exists | A fixed explanation replaces setup. Temporary files are cleaned as above and no attachment is swept. Setup is refused twice (screen and `Keyring.provision`), so a damaged credentials file is never overwritten. |
| Records not intact | The person's database file is missing or empty while their attachment directory holds a `.bin`, or the file is missing or empty and a non-empty `-wal` exists, or the file is only a header (its log lost) and the open would create tables over existing attachments | Nothing is created or deleted and that person does not open. The header-only case is caught inside Room's create transaction (`CreateGuard`), which rolls back. At unlock another person with a key and intact records opens instead, in memory only, and so does the next one when a database cannot be opened at all; the stored choice is never changed and a person whose open failed is not written to. After a missing, empty or newly created database opens, the sweep of that person's attachments is skipped. |

A person without attachments whose database file vanishes still opens empty; telling that apart from a new person would need another stored flag.

## On-device text recognition (ML Kit)

Measured in the MS-020-T2a spike on an API 36 emulator in airplane mode, with `com.google.mlkit:text-recognition:16.0.1` (bundled Latin model).

- **No network permission.** ML Kit's telemetry transport (`transport-backend-cct`) declares `INTERNET` and `ACCESS_NETWORK_STATE`. The app manifest removes both with `tools:node="remove"`, so the kernel denies sockets to the app's uid. `ManifestNetworkTest` checks the merged manifest in unit tests and `scripts/check-merged-manifest.py` checks the built APKs with `aapt2` (explicit allow-list; `INTERNET` and `ACCESS_NETWORK_STATE` always fail).
- **No crash without `ACCESS_NETWORK_STATE`.** The transport's scheduler logs a caught warning (`TransportRuntime: Error scheduling event ... ACCESS_NETWORK_STATE`) and carries on. 12 recognitions followed by 2 minutes idle produced no `FATAL`, `SecurityException` or `datatransport` log lines on the debug and release builds. No fallback was needed.
- **Telemetry store.** The debug build creates `databases/com.google.android.datatransport.events` in app-private storage. After the recognitions its `events`, `event_metadata`, `event_payloads` and `transport_contexts` tables were all empty: the transport has no permitted backend, so it persists and sends nothing. ML Kit also writes a random `ml_sdk_instance_id` to `shared_prefs/com.google.mlkit.internal.xml`; it holds no text or file names and is never uploaded. Both are cleared with the app data.
- **Residual: in-process native code.** Recognition runs in `libmlkit_google_ocr_pipeline.so` inside the app process, the same residual class as pdfium. It has no network permission, but it can read the decrypted bitmap while it runs. The app never logs recognised text (APP-LOG-001).
- **Release builds.** R8 removes the no-arg constructors of ML Kit's `ComponentRegistrar` classes, which makes the first recognizer call throw. `app/proguard-rules.pro` keeps them.

### Where recognised text and bitmaps live

- **Page bitmaps** exist in memory only, one at a time per process (a single permit). Since API 26 their pixels are native memory, and `recycle()` does not zero them: the same residual class as pdfium. Nothing writes them to disk; a PDF is decrypted to the existing unlinked `view/` scratch file.
- **Recognised text** lives in the review screen's state until the person confirms. A lock, eviction or person switch wipes it (`onVaultClosed`); it is never in saved state, logs, the clipboard or notifications.
- **On confirm**, the report text goes to `attachment.extracted_text` and its FTS4 index (`attachment_fts`), both inside the SQLCipher database, capped at 64 KiB of UTF-8. After a delete, free pages in that file keep remnants that only the database key can read, the same as `record_fts`. Confirmed rows are in `lab_result` (value as decimal text).
- The same wipe applies to the attachment viewer's decoded image and the record form's unsaved draft (MS-020-T4).

## Logs and notifications

- Logs carry ids, counts and error classes only, never names, values, analytes, medication or file names (APP-LOG-001).
- Lock-screen notifications use generic text such as "Reminder due". Medication names appear only after unlock. See "Reminders while locked" below.
- Crash reporters and analytics SDKs are not allowed.

## Reminders while locked

Medication reminders must fire while the app is locked and the vault is closed, so a small index lives outside the encrypted databases ([MS-040](issues.yml)). It is the `medsilo_reminders` preferences file, encrypted with a Keystore AES-GCM key (`setAuthenticationRequired` is the unlock gate). It has three fixed keys: the rules, the ledger and the action queue. The database always wins: every unlock and every open republishes the rules from it.

What the notification shows: a generic public version ("Reminder due"), PRIVATE visibility, `setLocalOnly(true)`, and a random per-incarnation alias as the tag. No name, medication, dose or note appears on the lock screen. Taken, Skip and Snooze buttons need the device unlocked on Android 12 (API 31) and later; on API 26-30 only Snooze is offered. Alarms are armed even when notifications are switched off, so turning them back on needs no reopen.

- **R1: what the file holds.** Code running as the app's uid or as root, after the device's first unlock since boot, can decrypt `medsilo_reminders`. It holds, per person, a random alias with the person id, opaque medication and schedule ids, times of day, days of the week, refill dates, recent fired, snoozed and early-logged slots, and queued Taken/Skip outcomes until the next unlock. No medication name, dose, strength, unit or note. The file is ciphertext off the device. Person ids are random and the people registry is sealed in the credentials file (see "People"), so the file holds no name.
- **R2: a read failure never deletes.** If the file cannot be read (Keystore key invalidated by a lock-screen change or a device restore, or a transient Keystore error), the file and the armed alarm are kept. One inexact retry is armed in 15 minutes. After 3 consecutive failures across separate wake-ups the app posts the generic "Open medsilo to restore reminders" and declares the state lost; the next unlock's publish overwrites the file. The failure count sits in a plain, non-secret counter file so that it survives process death. The reminder key is shared with the credentials key, so in practice the app lock is unreadable too in this case.
- **R3: before the first unlock after boot.** Credential-encrypted storage and the Keystore key are not available, and the receivers are not `directBootAware`. `BOOT_COMPLETED` is sent only after that unlock, so reminders resume then. The same state applies after Android's 72-hour inactivity reboot. A dose due in between is posted after the unlock if its slot is within the window.
- **R4: the notification exists.** A lock-screen "Reminder due" at 08:00 says that a person takes some medication. A user who does not want that turns reminders off per medication or sets the channel to secret.
- **R5: index and database can diverge** if the process dies between a database commit and a publish. The publish is rerun on every unlock and open; the database wins.
- **R6: exact alarm revoked.** Android kills the app and cancels its exact alarms without a callback. Nothing exact is armed until the next process start, boot or permission-state broadcast; an inexact backup under a separate request code remains armed.
- **R7: force stop.** After Force stop the system cancels the app's alarms. `BOOT_COMPLETED` still arrives after the next reboot on the API 36 emulator (T0 measurement), so reminders return then or when the app is opened.
- **R8: listener apps.** A notification-listener app (watch companion, automation) can read the generic text and fire Taken, Skip or Snooze on a reminder that was actually posted. Immutable, explicit PendingIntents with per-slot data URIs keep it to posted slots.

Other facts measured in T0 on API 36:

- **Inexact delay.** An inexact alarm fires at the end of its window (0.75 of the time ahead, capped at one hour), not at the start. Without the exact-alarm grant a reminder can arrive up to about an hour late. The settings screen says so. The app does not chain wake-ups to shorten it.
- **Reminder settings.** The permission rows (notifications, exact timing, channel link) show no person data and appear on the app settings screen before any person opens, on the medicine list and as one row on Today. The per-medicine switch lives in the medicine form, inside the person's records, and is stored in the encrypted database (`medication.reminders_enabled`). The only state the rows keep is one boolean, "the notification dialog was shown", in the plain preferences file `medsilo_reminder_ui`.
- **Exact grant and revoke.** Exact alarms need `canScheduleExactAlarms()`. Each slot also has an inexact backup, so a revoke leaves one armed.
- **Armed versus unarmed slots.** An armed slot posts up to 6 h after its time; the 60-minute grace applies to unarmed slots only.
- **Time zone and clock.** A time-zone or clock change recomputes every instant.
- **Delete a person.** Removing a person deletes their notifications, queued actions and rules, then the database rows (child tables first; foreign keys are enforced).
- **Logs.** `reminder/` never logs a person id, alias or slot; a unit test greps for it.

## Leaving the device

- Every plaintext export (PDF, CSV, ZIP, `.ics`, calendar event) shows a warning before it leaves the app.
- The family bundle (`.msl`) is encrypted with a passphrase the user chooses.
- Calendar events and `.ics` files contain only the text the user approves; the rules are in [Calendar events and `.ics` files](#calendar-events-and-ics-files).
- OCR and parsing run on the device. Cloud OCR and LLM extraction are rejected.
- Health Connect access is requested one data type at a time and is read only.

## Calendar events and `.ics` files

Appointments (MS-050) can leave MedSilo in three ways: the `ACTION_INSERT` hand-off to a calendar app, direct writes into a calendar the user picks, and a shared `.ics` file. Review: ANDROID-SEC-002 MASVS-PRIVACY, MASVS-PLATFORM and MASVS-STORAGE (C10).

- **C1: the text.** The default is "Appointment" ("Compromisso" in Portuguese), the time and its zone, with an empty location and description, marked private and busy. Each of reason, provider, place, preparation notes and an own title is an opt-in per appointment and adds exactly its field. The own title replaces the title; a shared reason then moves into the description. MedSilo never adds the person's name, a person id or a record id: the domain functions that build the text and the file take no name. Before any text leaves, a warning shows the exact lines and where they go. It shows again before every new event or file, and whenever the shared text changes (adding an opt-in, editing a shared field, or adding a reminder, which puts the title on the lock screen). It does not show for a time-only change. The consent is a hash of the text lines and whether a reminder is set, never the times.
- **C2: who can read it.** Any app with calendar access, the calendar account online, and the people a calendar is shared with. `CLASS:PRIVATE` and the private access level hide details only from people who see free/busy, not from editors, so the direct-mode picker offers only calendars the account owns.
- **C3: direct mode records MedSilo.** Android records that MedSilo created or changed the event (`mutators`). Apps that can read your calendar may see that. The hand-off and `.ics` files carry no app marker. MedSilo never sets `customAppPackage`.
- **C4: hand-off versus direct mode.** The hand-off needs no permission: the user saves the event, and MedSilo cannot see whether it was saved or change it later. In direct mode, which is a per-person setting and the only reason for the calendar permissions, MedSilo identifies its events by id, a random per-event UID that is never exported, and the provider's sync id. An exact copy of MedSilo's event that carries its hidden ID (the current one or a retired one), in the same calendar with the same start, end, all-day flag, time zone and text, is treated as a duplicate and removed. A copy that differs in anything is never touched and is only counted ("extra copy"). One deletion rule (`CalendarPlan`, used by remove, delete and the person cleanup) and the same equality rule decide adoption after a crash. The sync id is used only behind the link's own calendar fingerprint. The text is read only for a row whose metadata already matched, and only to hash it.
- **C5: edits in the calendar app.** They are shown ("Changed in your calendar app") and never read back into MedSilo. Changed text is never pushed without the warning.
- **C6: person delete.** It removes that person's managed events first, best effort, and reports any it could not remove. `PersonCalendarCleanup` opens the person's file read-only (no Room, no create, never written), reads only the link columns, closes it and zeroes its key copy before any calendar call, then removes events by the deletion rule. It runs under a 10 second limit; a timeout, a skip or a failure still lets the delete go on, but a closed session (lock or switch) stops it ("Delete not finished; try again") and nothing is deleted. Events of a person whose calendar updates are off stay, and MedSilo tells you how many. Events opened in the calendar app are not tracked and must be removed there. Uninstalling and "Clear storage" do not remove events: use "Remove all calendar events" first.
- **C7: the calendar permission.** It is optional, asked only when a person turns on direct mode, and covers reading every event on the phone. MedSilo reads only its own rows (selection by UID or sync id) and the list of calendars the account owns.
- **C8: the `.ics` file.** It holds one event: UID, times in UTC (or a date for all-day), the title, a location and description only when shared, `CLASS:PRIVATE`, and no reminder. Its name is always `event.ics`, in a random folder under `cache/export/` that only the `FileProvider` can reach. The file is deleted 15 minutes after export while MedSilo runs, at the next start otherwise, on every activity start and at unlock when it is older than that (or its age is negative), and always when the session ends (lock-eviction, person switch or delete). The overlay lock alone does not end the session. `ExportFiles` is the only code that writes or deletes there. The receiving app can see that MedSilo sent it; MedSilo cannot delete a copy once it is sent. If Android kills MedSilo while a share is open, the file stays in the app-private cache until the next start.
- **C9: logs.** No title, text, calendar or account name, or UID is logged (APP-LOG-001); a failure logs the error class name only.
- **C10: scope of the review.** MASVS-PRIVACY (what leaves, and the warning), MASVS-PLATFORM (the `FileProvider` grant is one URI, read only, with no text extras; the manifest check pins every provider) and MASVS-STORAGE (plaintext only in the app cache, short lived).
- **C11: restore on another phone.** A backup restore (MS-060) must clear `appointment_event` and `calendar_setting`: event ids and the target calendar belong to one device.
- **C12: the permission-refusal counter.** The plain preferences file `medsilo_calendar_ui` holds one integer, `calendar_denials`: how often Android's calendar permission was refused, app-wide. After two refusals the screen offers "Open settings" instead of asking again. It holds nothing about a person, an appointment or a calendar, like the sibling `medsilo_reminder_ui`.

## Health Connect and CSV import

Health Connect import works on Android 14 and later only (the framework client; MS-030). Below that the screen says so and CSV import still works. Review: ANDROID-SEC-002 MASVS-PRIVACY and MASVS-PLATFORM.

- **New inbound path.** Health Connect data that belongs to the device user is copied into the open person's database, and only when the person confirms the preview. The grant is for the whole app, not per person.
- **Read only.** The manifest requests `READ_BLOOD_GLUCOSE`, `READ_BLOOD_PRESSURE` and `READ_WEIGHT`, never a write, history or background permission, and has no `INTERNET`. Each permission request names exactly one of them. `ManifestNetworkTest` and `scripts/check-merged-manifest.py` enforce it.
- **Nothing flows back.** Edits and deletions made in Health Connect are not mirrored; copied rows stay until the person deletes them.
- **Origins are dropped.** The data-origin package name and every other metadata field are discarded. Only the record id (inside the source key), the time, the zone offset, the numbers and the glucose meal relation are kept.
- **Grant state is visible.** Apps that can see this app's package can learn whether glucose read access is granted. The screen suggests revoking access after an import.
- **Rationale screen.** `HealthPermissionsRationaleActivity` is static text with no person data. It is not exported. Its only entry from other apps is the exported subclass `ViewPermissionUsageActivity` (`singleInstance`, empty task affinity, excluded from recents, `noHistory`), guarded by `START_VIEW_PERMISSION_USAGE` (signature, installer and module only), so only system Settings or the permission controller can open it, at the person's request. It reads no intent extras, never touches the app container, never starts the main activity, and shows no `FLAG_SECURE` window because it shows no secret. Residual: while it is visible the session-eviction timer is paused; `noHistory` keeps it from lingering. Accepted.
- **Privacy-policy link.** The screen opens a fixed address with `ACTION_VIEW`. That is the browser's network access, not this app's.
- **No service, no query.** The client library's exported bind service (it writes a plaintext token to preferences) is removed with `tools:node="remove"`, and the manifest has no `<queries>` entry for Health Connect. `dumpsys activity services` shows no binding during a read.
- **CSV files.** A picked file is read once, up to 8 MiB, through the system picker. It is not copied, stored, or remembered; the buffer is zeroed after decoding.
- **Residual: free pages.** Readings that were deleted or undone leave free-page remnants in the database file, readable only with the database key.
- **Residual: heap copies.** The CSV text and the import preview are Java heap objects; strings cannot be zeroed. A lock, eviction or person switch drops them, but the garbage collector decides when the memory is reused.

## Regulatory line

medsilo displays records and does arithmetic: averages, time in range, days of stock left. It does not diagnose, suggest doses, or check interactions, so it stays outside EU MDR medical-device scope. An out-of-range flag repeats only the lab's own reference range.

## Repository

- Fixtures are synthetic. Data-like files (PDF, images, CSV, databases, backups) are tracked only under a `fixtures/synthetic/` folder and carry a `SYNTHETIC-FIXTURE` marker when the format allows text. `scripts/check-no-data-files.sh` enforces this.
- Never paste real reports, screenshots of real records, or real names into issues, pull requests or tests.
