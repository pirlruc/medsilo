# AI agent handoff — medsilo

## Identity

Offline Android app for a family's medical records (`com.pirlruc.medsilo`). Two modules: `:domain` (pure JVM) and `:app` (Compose), copied from [finsilo](https://github.com/pirlruc/finsilo) with constructor injection through `AppContainer` in `MedsiloApplication.kt`. Backlog: [issues.yml](issues.yml). Architecture: [architecture.md](architecture.md). Privacy rules: [data-handling.md](data-handling.md).

## Current slice

Phase 4 — Medication (0.5.0), merged to `main` on the public repo [pirlruc/medsilo](https://github.com/pirlruc/medsilo) (PR #55). Earlier phases: 0.1.0 (PR #1), 0.2.0 (PR #49), 0.3.0 (PR #51), 0.4.0 (PR #53). Issues are synced from `docs/issues.yml`; next is MS-050 (Phase 5, calendar).

| Epic | State |
| --- | --- |
| MS-001 Offline-first app from finsilo | Done |
| MS-002 Tooling and CI parity | Done (sbom self-pin fixed in PR #2) |
| MS-003 Health-data handling | Done. Upstream proposal GR-PII-001 is [pirlruc/guardrails#745](https://github.com/pirlruc/guardrails/issues/745) |
| MS-004 One app lock, master key over per-person keys | Done: `:domain` `Keyring`, `SecretWrap`, `VaultKeyWrap`, `SlotStore`; `:app` `PrefsSlotStore`, `BiometricMasterWrap`, `KeystoreBiometricCipherSource`; person delete destroys the key first |
| MS-010 Medical records and encrypted attachments | Done (#16–#19): six record types, tags, FTS4 search, MSAF v1 attachment store, list/detail/edit/viewer screens |
| MS-020 On-device OCR and lab parsing | Done (#20–#23, #52), 0.3.0 |
| MS-030 Lab trends, glucose log and device imports | Done (#24–#27), 0.4.0. Health Connect on Android 14+ only; no GMI/SD/CV/targets (owner decisions) |
| MS-040 Medication reminders and refill estimates | Done (#28–#30, #56, #57), 0.5.0. Inexact `AlarmManager` fallback instead of WorkManager; Taken/Skip on Android 12+ only (owner decisions) |
| MS-071 Random person ids and an encrypted person registry | Open (#58–#60). T2 implemented on `feature-random-person-ids` (0.5.1, no migration): random ids, sealed `lock.people` registry, data-loss guards; the device proof is pending |

## How to run checks

```bash
export JAVA_HOME=/opt/android-studio/jbr ANDROID_HOME=$HOME/Android/Sdk
./gradlew --max-workers=6 -Dorg.gradle.jvmargs=-Xmx3g :domain:test :domain:koverVerify :app:testDebugUnitTest :app:koverVerifyDebug :app:assembleDebug
bash scripts/check-ci-local.sh
bash scripts/run-maestro.sh   # device flows; skips without a device and on GitHub Actions
./gradlew :app:recordRoborazziDebug -Proborazzi.test.verify=false   # re-record screenshot goldens, then review the PNGs
python3 .github/scaffold/scripts/issues-sync.py --repo pirlruc/medsilo --yaml docs/issues.yml --validate-only
```

## Pins

- `docs/guardrails` at 1.21.0, `.github/scaffold` at 1.20.0 (`scripts/analog-pins.env`).
- androiddevops 1.12.2 (`ba380335…`) and commondevops as in finsilo's callers.
- Toolchain as finsilo: AGP 9.5.2, Kotlin 2.4.21, Gradle 9.9.1, compileSdk/targetSdk 37, minSdk 26, Room 2.8.5, SQLCipher 4.20.0.

## Coverage

`:domain` 98.6% line / 97.6% branch (after MS-020-T1). `:app` 97.4% line / 81.5% branch (after MS-030-T1c) under a KT-TEST-002 `branch_coverage` deviation (79, Epic MS-002, review 2027-06-30) for Compose compiler skip branches. Upstream proposal: GR-COMPOSE-COV-001, [pirlruc/guardrails#742](https://github.com/pirlruc/guardrails/issues/742). Drop the deviation when it lands.

## Known pitfalls

All of finsilo's apply. The ones most likely to bite:

- Stay on Room 2 with `SupportOpenHelperFactory`. Use `@Upsert`, never `@Insert(REPLACE)` on parent rows.
- No `androidx.security-crypto`. Robolectric has no `AndroidKeyStore`, so logic takes an injected AEAD.
- Do not set `jvmToolchain(17)`; target 17 through `compilerOptions`. `org.gradle.warning.mode=fail` needs `gradle/kover-visibility`.
- There is no API 37 emulator image; smoke on API 35/36.
- Semgrep runs `p/kotlin p/github-actions p/secrets` (KT-SEC-002), not the default `auto`: `auto` plus `--error` fails on INFO `gcm-detection` for every AES-GCM call. Do not add semgrep suppression comments; `scripts/check_suppressions.py` rejects a marker without a `deviation:` citation.
- Tests use no `Thread.sleep`; the suppression check counts it. Synchronise with latches, injected dispatchers or returned jobs.
- Repo-owned `.cursor/rules/scanner-exceptions.mdc` links to `docs/scanner-exceptions.md` by GitHub URL, because the rendered copy in `.agents/skills/<name>/` sits at a different depth.
- The repo is public like finsilo. Private guardrails and github-scaffold pins are read through `GUARDRAILS_READ_TOKEN`; never commit real health data.
- A workflow that calls a reusable workflow in this repo pins a medsilo SHA. After the rename it still carried finsilo's SHA, failed to load, and showed no check on the PR; check `gh run list --workflow` for load failures.
- No git identity is configured on this host; commit with `-c user.name=… -c user.email=…` and `-s` (DCO).
- Lint `ApplySharedPref` fires only when a `commit()` result is ignored. `commitObserved()` returns it, so it needs no suppression.
- Android Studio does not run `gradlew`, so it misses the Kover visibility agent and fails on `warning.mode=fail`. `scripts/setup-android-studio.sh` writes the absolute agent path into `~/.gradle/gradle.properties` (MS-002-T4).
- FLAG_SECURE makes emulator screenshots black; smoke checks read `uiautomator dump` text.
- Health data: synthetic fixtures only; no PHI in logs, notifications or issues.
- Roborazzi goldens live in `app/src/test/screenshots/`. `gradle.properties` sets `roborazzi.test.verify=true`, so `:app:testDebugUnitTest` (and CI) fails on any pixel change. Record with `-Proborazzi.test.verify=false`, or the record run also verifies against missing goldens.
- Compose `testTag`s are exposed as resource ids (`testTagsAsResourceId` at the app root), so Maestro selects by `id:`. Tags carry record/attachment UUIDs or random person ids, never names or titles.
- Robolectric gives each test a new cache dir, but `FileProvider` caches its roots statically. Tests that make capture URIs call `resetFileProviderRoots()` first (`ui/records/RecordsFakes.kt`).
- Robolectric has no pdfium: `ShadowPdfRenderer` (test sources) stands in for `PdfRenderer`'s native methods.
- Maestro runs in the pinned `android-maestro` image. On Docker Desktop the host adb server must listen on all interfaces (`adb kill-server; adb -a start-server`); `scripts/run-maestro.sh` does this, pushes the synthetic PDF to `/sdcard/Download`, and deletes it afterwards. The emulator camera is `com.android.camera2`.
- The docs workflow runs shfmt and markdownlint. `check-ci-local.sh` runs them through `scripts/run-doc-format.sh` (host tools, otherwise Docker).
- The repo allows merge commits only: `gh pr merge --merge`.
- `:domain` lab parsing (MS-020-T1, `domain/lab/`): the catalogue is a Kotlin table (`CatalogueData.kt`); ids are a pinned contract (`AnalyteCatalogueTest` lists release 0.3.0). Every conversion factor cites a molar mass in a comment; add a unit only with a derivation. Fuzz targets `LabReportFuzz` and `DecimalParserFuzz` are registered in `.clusterfuzzlite/` and both fuzz workflows. Synthetic inputs live in `fixtures/synthetic/labs/`.
- Room v3 (MS-020-T2): `AutoMigration(2, 3, spec = RebuildAttachmentFts)`, no manual `Migration`. The generated AutoMigration class does not create FTS sync triggers, but Room's open delegate (`onPreMigrate` drops, `onPostMigrate` recreates all `room_fts_content_sync_*` triggers) does on every open, so the triggers exist once the database is opened through `Room.databaseBuilder`. `MigrationTestHelper.runMigrationsAndValidate` runs neither step: test triggers through the real Room open (`RecordMigrationTest`). Never add `fallbackToDestructiveMigration*`.
- FTS rowid invariant: `record_fts` and `attachment_fts` both key on the implicit rowid of TEXT-primary-key tables. `VACUUM` or `sqlcipher_export` may renumber it. Never run either without rebuilding both FTS tables (`INSERT INTO t(t) VALUES('rebuild')`). Nothing does today.
- R8 and ML Kit: release builds need the `ComponentRegistrar` keep rule in `app/proguard-rules.pro` (no-arg constructors), or the first recognizer call throws. Prove it with an `assembleRelease` install and one recognition after any ML Kit or R8 change.
- `RoomDatabase.isOpen` lags while a close is pending; `saveLabReview` also recognises Room's "is closed" message. A failed `openDatabase()` now ends fully locked (`closeSession` + `keyring.close`) with the fixed `lock_open_failed` string.
- OCR (`data/ocr`): ML Kit is imported only by `MlKitTextRecognizer` (uncoverable on the JVM). One page bitmap per process through `AppContainer.ocrPermit`; the recogniser recycles the bitmap in its completion listener, never in the coroutine. Recognised text, analyte names, values and file names are never logged. The EXIF rotation comes from `domain/lab/ExifOrientation` because lint rejects `android.media.ExifInterface` and AndroidX ExifInterface is not an approved dependency.
- Record screens that hold decrypted content watch `RecordsData.onVaultClosed` and move to a terminal closed state (`ViewerContent.Closed`, `RecordEditUiState.closed`, `RecordDetailUiState.wiped`, `RecordsListUiState.wiped`); `RecordsStores` is activity-scoped, so `onCleared()` does not run at lock.
- Leaving for the picker or camera calls `LockViewModel.setExternalUiActive`, so the app does not relock while they are open.
- Lab review (MS-020-T3, `ui/records/lab/`): one reducer (`LabReviewReducer`) over UI events and work results; `LabReviewUiState.Closed` is terminal. The recognised text lives only in the view model's private `AtomicReference`, never in state, `SavedStateHandle` or the route (`RecordsRoute.LabReview` carries ids only). Flags only repeat the lab's printed range; every lab surface shows the Q12 disclaimer.
- Under Robolectric an `OutlinedTextField` inside an `AlertDialog` never lets Compose go idle (`AppNotIdleException` on first composition). Searchable pickers render in-window instead (`AnalytePanel`); dialogs keep to lists and buttons.
- DocumentsUI may reopen in Download in grid view; a shared emulator's Download can hold other projects' files. Maestro flows `scrollUntilVisible` to the fixture before tapping it.
- Room v4 (MS-030-T1b): `AutoMigration(3, 4)` adds only `reading` and `glucose_setting`. An index change on an existing table makes Room AutoMigration rebuild that table (`SchemaDiffer.tableContainsComplexChanges`: copy, drop, rename, new rowids), so never add or alter an index on `lab_result`, `record` or `attachment` in an AutoMigration; do it as a reviewed expand-then-contract migration (APP-SQL-001). `RecordMigrationTest` pins this with a rowid-stability check. Room cannot parse `rows` as a column alias in a `@Query` (use `rowCount`).
- Vault (MS-030-T1b): `Vault` is one instance per `openDatabase()`, shared by `RecordRepository` and `ReadingRepository` and published with both in the single `AppContainer.openVault` volatile. Read `openVault()` once per use. A view model keeps the repository of its own session; it never resolves `container.records` or `openVault()` at save time, or a late save could write into the next person's database.
- `switchPerson` ends closed and returns false when `openDatabase()` throws (a failed migration); selecting the same person again retries the open. Home shows `lock_open_failed`. Each person's file migrates on its first open, so this path is now reachable.
- Room v5 (MS-040-T1b): `AutoMigration(4, 5)` adds only `medication`, `dose_schedule`, `dose_log` and `stock_event`. `MedicationMigrationTest` pins rowid stability for the existing tables, all 8 FTS triggers after a real Room open, and rollback to `user_version = 4`. Room generates `CREATE TABLE IF NOT EXISTS`, so a squatter table fails validation (`IllegalStateException`), not a statement; a squatter plus an index on a missing column fails the statement (`SQLiteException`).
- `@Upsert` updates only by primary key. On `dose_log` the unique slot index is not the key: a second outcome with a new id inserts, hits the unique index, updates zero rows and is silently lost. `dose_log` is written only through `DoseLogWriter.merge` (select by slot, `DoseLogMerge.decide`, insert or `UPDATE ... WHERE id = existingId`). Never add `@Upsert` or REPLACE to `DoseLogDao`.
- Foreign keys ARE enforced on writes: the KSP-generated `MedsiloDatabase_Impl` runs `PRAGMA foreign_keys = ON` in its open delegate's `onOpen` (T0 measured 1 on the writable connection through `SupportOpenHelperFactory`, and an orphan insert rejected; reader-pool connections report 0, irrelevant). An orphan insert throws `SQLiteConstraintException`, so the drain validates every entry first (it does) and every delete goes child first (`deleteMedication`: dose_log, stock_event, dose_schedule, medication; `dose_log.schedule_id` stays `NO_ACTION`). The earlier review claim that they were off was wrong. `MedicationMigrationTest` pins the generated pragma (class-file scan) and a Room-opened orphan rejection; `lab_result` keys have always been live.
- Person ids are random 16-character `0-9a-f` strings (`PersonIds`), never reused (MS-071, 0.5.1). 16 is a hard limit: `RulesCodec` silently drops a longer id, which would switch that person's reminders off, and `AttachmentPaths` allows only letters and digits. Reminder state still carries a random alias per person incarnation; `PendingDose.personId` holds the alias and `drainPending` takes the entries already selected for the open person.
- `SharedPreferences.Editor.commit()` that returns false has already changed the platform's in-memory map (measured, `addPerson` returned false and `hasPerson` said true). `KeystoreAesGcmPreferences` puts the earlier values back; never treat memory as proof of disk. `commit()` also does not survive every power loss (the directory is never synced), so `SlotStore.sync()` follows setup, create and the key removal.
- Never open a missing or empty database for a person who has attachments: `AppContainer.recordsIntact` refuses, and the sweep after opening is skipped for a database that did not exist or was empty. Unreadable is never treated as missing or empty.
- `lock.people` must exist in a set-up app (`Keyring.provision` writes it). Its absence is `InstallState.OLD_INSTALL`, a blocked state: nothing unlocks, prompts, sweeps, prunes or writes. `KEYS_LOST` blocks setup. The two fixed screens (`BlockedOverlay`, `LockUiState.blocked`) have no action on purpose and do not use `LockScrim`: its click handler merges the whole screen into one TalkBack button.
- Names are readable before the PIN (Keystore seal, not PIN seal). Never log an id, a name or a slot name. The typed name in the add-person dialog is `remember`, not `rememberSaveable`.
- Unlock can open another person than the active one, in memory only. `UnlockedApp` saves the id the records section was opened for; when a restored section meets another person it starts on home, which names the person who is open, and the saved screen stack is keyed by person. A `HomeViewModel` that outlives a relock keeps its old `activeId` until the next event, so refresh it before trusting the name.
- `PosixSync` forces a file and its directory through `FileChannel`; EINVAL on a directory counts as done. It is proven only on the JVM; the device proof is the verifier's (MS-071-T2).
- Prefs key names are plaintext (`KeystoreAesGcmPreferences`: only values are encrypted, the AAD is the key name). Reminder state uses three fixed key names (`rem.rules.v1`, `rem.ledger.v1`, `rem.queue.v1`), never a key per person, schedule or day.
- Schedules are never hard-deleted on their own: "remove" is `endSchedule` (sets `end_epoch_day`), "correct" is `saveSchedule` in place. `dose_log.schedule_id` is `NO_ACTION`. PRN dose logging has no domain type yet (`DoseSlot` needs a schedule id), so `dose_log.schedule_id` is nullable in the schema but nothing writes null.
- Medication screens (MS-040-T3, part 1): per-person routes `RecordsRoute.MedicationRoute` (`Medications`, `MedicationEdit`, `ScheduleEdit`, `Today`, `DoseHistory`, `Stock`; ids only) in `RecordsNav.kt`, content in `ui/medication/MedicationHost.kt`, reached from the Medicines button on the records list (the section buttons now wrap in a `FlowRow`). `RecordsSession.medications` is a `MedicationData` over the session's own `MedicationRepository`. Every view model extends `MedicationScreenModel`, whose terminal closed state is set by `onVaultClosed`. Strings live in `res/values*/medication_strings.xml`; `MedicationStringsCopyTest` rejects the banned words in both locales (English and Portuguese lists) and checks both files have the same keys. No string takes a medicine name. The history reads `MedicationRepository.observeHistory` (newest first, capped at 500). Schedule "Remove" is `endSchedule(max(today, startDay))`. A new medicine reopens as `MedicationEdit(id)` through `RecordsNav.replaceTop`.
- PRN dose logging has no write path: `DoseSlot` needs a schedule id and `MedicationMapper.toDomain` drops schedule-less rows. Today shows nothing for as-needed medicines and the history leaves PRN rows out. Adding "Log a dose" needs a `:domain` type for an unscheduled dose and a repository write first.
- Reminder settings (MS-040-T3 part 2, `ui/reminders/`): `ReminderAccessRules.read` turns the system facts of a `ReminderAccessPort` (`SystemReminderAccess` in `AppContainer.reminderAccess`) into `NotificationAccess` ON/ASK/BLOCKED and `ExactAccess` ON/OFF/NOT_NEEDED (below 31). BLOCKED means "asked before and no rationale", or any off state below API 33; the "asked" flag is one boolean in the plain prefs file `medsilo_reminder_ui`. The rows hold no person data (F20) and appear on the app Settings screen (before a person opens), as `RecordsRoute.ReminderSettings` from the medicine list, and as one neutral row on Today. `ReminderAccessHolder` re-reads on every ON_RESUME and calls `ReminderServices.rearmAsync` on every resume after the first (F18). The dialog and system screens go through activity-result launchers with `setExternalUiActive` around them. The copy avoids `late` ("up to about an hour after the set time"); `MedicationStringsCopyTest` pins the three notes.
- Per-medicine reminder switch: `medication.reminders_enabled` (NOT NULL DEFAULT 1) was added to the v5 table before 0.5.0, so `AutoMigration(4, 5)` stays additive. Off keeps schedules, Today slots and the estimate; `rulesFor` leaves out the medicine's dose and refill reminders. After a schema change the first `testDebugUnitTest` can validate against the stale `5.json` test asset ("Migration didn't properly handle"); run it again once KSP has rewritten the file.
- `MedicationEditViewModel` reads the schedules in the same job as the form, after it: the reducer ignores `SchedulesLoaded` while `Loading`, and a freshly opened database answers parallel reads in any order, which left "No schedule yet" after a vault reopen. Keep one job per screen when a reducer drops results before its first load.
- A compose rule takes one `setContent` per test. Screen tests that show several states swap a `mutableStateOf` content lambda (`MedicationScreensTest.show`).
- `scripts/run-maestro.sh` runs every flow in `.maestro/`, so a new flow needs no registration. `check-ci-local.sh` ends with it, so on any attached device it installs the debug build, runs every flow and `pm clear`s the app. Unplug or stop a shared emulator (or check `adb devices`) before running the local CI script while another agent uses it.
- Trends, readings and import (MS-030-T1c): per-person routes in the records host (`RecordsRoute.HealthRoute`: `Trends`, `TrendDetail`, `Readings`, `ReadingEdit`, `Import`), reached from the Trends/Readings buttons on the records list and "See trend" on a lab row. Screens live in `ui/trends`, `ui/readings`, `ui/imports`; routes in `ui/records/HealthHost.kt`; strings in `res/values*/readings_strings.xml`. Charts are a Compose `Canvas` over `:domain` `ChartLayouts` (no chart library); every chart has a table or day list below it. Shapes, not colour, carry meaning; never add "high/low/target" words or GMI/SD/CV.
- `ImportViewModel` serves both the CSV file and Health Connect. The rows to save sit in a private `AtomicReference`, never in `ImportUiState`; Confirm moves Preview to Saving by CAS and empties the holder in the same step. A re-parse reads the choices from `ImportStep.Reading.choices` (the Preview's own choices are the old ones). Health Connect asks one permission per tap; "How this works" renders `HealthRationaleContent()` in place, never the rationale activity.
- `createdIn(store)` (test helper) returns the existing view model of that class when the store already has one; give each instance in a loop its own `ViewModelStore`.
- A text field whose state a Compose test does not update re-sends its old text on the next interaction; assert the event order, not the exact list (`ReadingsScreensTest.assertInOrder`).
- `ktlintFormat` turns a long one-line `Button(onClick = { … }, modifier = …)` into an `onClick` lambda split over three lines with the other arguments after its closing brace. Write such calls with one named argument per line before formatting. Chip and button rows wrap with `FlowRow` (stable, no opt-in); a `SegmentedButton` label that wraps breaks the row at large font.
- `meter-no-unit.csv` is the Maestro CSV fixture: its dates are 2026-12-01/02, so a device clock before then makes every row "in the future".
- An `AlertDialog` is its own window and does not inherit `testTagsAsResourceId` from `MedsiloApp`; Maestro cannot see its tags unless the dialog modifier sets it again (as `ConfirmDialog`, the range-info and time dialogs do). Rows below a LazyColumn fold, such as Recent imports, need `scrollUntilVisible`, not `extendedWaitUntil`.
- `check-merged-manifest.py` reads whatever APKs are in `app/build/outputs/apk/`; a stale release APK fails it. Run `./gradlew :app:assembleDebug :app:assembleRelease` before `check-ci-local.sh`.
- mobsfscan cannot see Gradle's `targetSdk` and assumes 26, so every exported `activity` or `activity-alias` needs `launchMode="singleInstance"` and `taskAffinity=""` (StrandHogg 2.0, CI-005). Lint forbids those on an alias, so exported entries are real activities (`ViewPermissionUsageActivity`).
- Transitive guava is pinned by a constraint in `app/build.gradle.kts` (33.8.0-android, CVE-2026-102554); `checker-qual` is excluded. Revisit when connect-client moves on.
- CI Maven/plugin downloads fail transiently (Kotlin plugin, Robolectric android-all); `gh run rerun <id> --failed`.
- The CI `gradle / gradle` job runs lint, the unit tests and `assembleDebug` in one Gradle process. At `-Xmx2g` it ran out of heap in `mergeExtDexDebug` on PR #55, so `gradle.properties` sets 3g. Reproduce it with the task line in `.github/workflows/android.yml` plus `--no-daemon --rerun-tasks`; `check-ci-local.sh` splits the work and does not show it.
- Concurrent Gradle runs in one checkout (two agents) corrupt each other's `build/` jars (`ZipException`, `NoClassDefFoundError` in unrelated tests). Rerun when only unrelated tests fail.
- Reminder engine (MS-040-T2): `reminder/` keeps rules, ledger and queue in the Keystore prefs `medsilo_reminders` under one monitor. The rules P line carries the person id with the alias, so prune and delete depend on it. The R2 read-failure count lives in a plain non-secret counter file, not in the ledger. Never log a person id, alias or slot (a test greps). The manifest allow-list is five actions, no `android:process`, no `directBootAware`, no WorkManager. Inexact alarms fire at the end of their window (up to about an hour late); that is accepted and documented in `docs/data-handling.md`.
- A `LaunchedEffect` that takes a value from a state flow must not be keyed on that value: taking it clears the flow and cancels the effect while a suspending lookup (`personFor`) is still running. `UnlockedApp` collects `reminderAlias` instead; `aTapStillRoutesWhenTheLookupSuspends` covers it. Found by the T2 device proof, which Robolectric with a non-suspending fake missed.
- Robolectric keeps one sandbox (an instrumented android-all class loader) per SDK level for the whole test JVM. The suite uses 27, 28, 30, 34 and the default 37; a test on a new level (32 and 36 were tried) pushed the default test heap over and showed up as an `OutOfMemoryError`, or as `testDebugUnitTest` hanging with no output (Gradle's `TestWorker` deadlocks when an `Error` escapes a test). Pick an existing level that sits on the right side of the API threshold you test.
- `svc power stayon true` holds only while the emulator reports a power source. After a `dumpsys battery unplug` (T0) it reported none, the screen slept during `check-ci-local.sh`, and every Maestro flow failed at its first step (`setup_pin` not found). `adb emu power ac on` restores it; check `dumpsys power | grep mStayOn` reads true before a device run.
- One emulator at a time: `scripts/check-ci-local.sh` installs the app on, and `pm clear`s it on, every attached device for Maestro. Keep exactly one device attached while it runs.

## Suggested next work

1. Phase 5, MS-050 calendar: route the design to `architect`; calendar permissions and the `.ics` share path (the first `FileProvider`) go to `architect-critical` and need owner approval.
2. MS-071 person ids: a data migration that renames database files and credential keys, so it starts with `architect-critical`.
3. Open from Phase 4: reminder delivery on API 37 is unproven (the emulator crash-loops headless); doses of as-needed medicines cannot be logged; the "No schedule yet" race is fixed but was never reproduced on a device.
4. Open from Phase 3: confirm the CSV header aliases against real LibreView/meter header lines (no data rows); the Q8 cross-source overlap note is not implemented.
5. CI: Maven Central answers 429 on some runs. A Gradle cache is restored but lacks some jars the `gradle / gradle` job needs; the suspected cause is several jobs sharing one cache key (not confirmed).
6. Every screen holding decrypted state wipes on `onVaultClosed`; keep that for new screens.

## Recent history

- `feat: bootstrap medsilo from the finsilo baseline` (`13be140`)
- `feat(lock): one app lock with a master key over per-person keys` (`67e14d3`)
- `docs(handoff): record phase 0 state` (`9b0b7ce`)
- `docs(deviations): cite the guardrails epic for the compose branch gap` (`1a4ac74`)
- `feat(records): add records core with encrypted attachments (MS-010)` (PR #49, `ce3886e`)
- `feat(app): add lab results, report-text search and Room v3 (MS-020-T2)`, `feat(ocr): add the lab scanner, page rasterizer and ML Kit adapter (MS-020-T2)`, `fix(lock): end fully locked with a fixed message when the database will not open`, `fix(records): wipe the viewer and the edit draft when the vault closes (MS-020-T4)`, `feat(records): review and confirm lab values read from a file (MS-020-T3)`, `test(maestro): read, confirm and search lab values on a device (MS-020-T3)` (branch `feature-ocr-lab-parsing`)
- `refactor(data): extract Vault from RecordRepository`, `fix(app): end closed when a person's database fails to open`, `feat(data): add Room v4 readings and the reading repository` (MS-030-T1b, branch `feature-trends-glucose`)
- MS-030-T2/T3b ports and Health Connect reader (app-engineer); MS-030-T1c trend, readings and import screens with `.maestro/readings_manual.yaml` and `.maestro/csv_import.yaml` (ui-designer), same branch
- `feat: lab trends, glucose log and device imports (MS-030, 0.4.0)` (PR #53, `71ddd18`), including `fix(deps): raise transitive guava to 33.8.0-android for CVE-2026-102554` and `fix(health): use a hardened exported activity for the permission-usage entry`

- MS-040-T2 (app-engineer): `feat(reminder)` engine, receivers and notifier; wiring and alias handling; manifest checks; tests; docs.
- MS-040-T3 part 2 (ui-designer): `fix(medication): keep schedules that arrive before the medicine form`, `feat(medication): switch reminders on or off per medicine`, `feat(reminders): add the reminder settings rows and Today note`, `test(maestro): check the reminder settings rows and the medicine switch`
- MS-040-T3 part 1 (ui-designer): `feat(data): read one medicine's dose history`, `feat(medication): add the medicine, schedule, today, history and stock screens`, `test(medication): cover the medication screens, copy rules and goldens`, `test(maestro): add the medication today flow` (branch `feature-medication-reminders`)
- `feat: medication reminders and refill estimates (MS-040, 0.5.0)` (PR #55, `fec4dff`), including `build: raise the gradle heap to 3g`

*Last updated: 2026-12-12*
