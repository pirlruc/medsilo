# medsilo

An offline Android app for a family's medical records: exams, consultations, sick-leave notes, lab results, glucose readings, medication and appointments. Everything stays on the phone, encrypted, with one vault per family member. There is no account and no server.

medsilo is for information only, not medical advice. It shows your own records and the reference ranges printed on your lab reports. It does not diagnose, suggest doses, or check interactions.

Requires **Android 8** or later.

## Status

Version 0.1.0 is the foundation: app lock, recovery code, biometrics, and encrypted person profiles. The [roadmap](docs/issues.yml) lists the phases:

| Phase | Version | What it adds |
| --- | --- | --- |
| 0 Foundation | 0.1.0 | Lock, recovery code, per-person encrypted vaults |
| 1 Records core | 0.2.0 | Records and encrypted scans or PDFs |
| 2 OCR | 0.3.0 | On-device scanning and lab-report reading, with a review step |
| 3 Trends | 0.4.0 | Lab and glucose charts, Health Connect and meter CSV import |
| 4 Medication | 0.5.0 | Dose reminders and refill estimates |
| 5 Calendar | 0.6.0 | Appointments written to the phone's Google, Outlook or Samsung calendar, plus `.ics` export |
| 6 Export and share | 0.7.0 | ZIP, CSV, doctor-visit summary PDF, emergency card, encrypted family bundle, backup |
| 7 Hardening | 0.8.0 to 1.0.0 | Emergency card, accessibility, security review |

## First launch

1. Choose a **PIN** (4 to 8 digits). You can also turn on **biometrics**.
2. Write down the **recovery code**. It resets the PIN if you forget it.
3. Add a person for each family member. Each person's records live in a separate encrypted database, named by a random code and not by their name.

Upgrading from 0.5.0 or earlier: **uninstall MedSilo first.** Version 0.5.1 cannot open the records of earlier versions; it says so and deletes nothing. Uninstalling removes the old records.

The app locks when you leave it. After 15 minutes in the background the database key is wiped from memory.

## Privacy

- Records are encrypted at rest with SQLCipher. The key is wrapped by the PIN, the recovery code and, optionally, a biometric key in the Android Keystore.
- Android cloud backup is off, and the app has no internet permission.
- Screenshots are blocked on screens that show health data.
- Nothing leaves the phone unless you export or share it yourself.

See [data handling](docs/data-handling.md) for the rules the code follows.

## Build from source

```bash
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleDebug
./gradlew :domain:test :domain:koverVerify :app:testDebugUnitTest
bash scripts/check-ci-local.sh
```

## Build in Android Studio

Do this once per machine, then use Android Studio normally:

1. Run `bash scripts/setup-android-studio.sh`, then `./gradlew --stop`. The script lets Android Studio's Gradle daemon load a small build agent that `./gradlew` attaches by itself. Kover 0.9.11 calls a deprecated Gradle API, and this repo fails the build on deprecations.
2. Open the repository folder in Android Studio and keep the bundled JDK as the Gradle JDK (Settings → Build, Execution, Deployment → Build Tools → Gradle).
3. On the phone, turn on Developer options and USB debugging, or pair for Wi-Fi debugging, then connect it.
4. Pick the `app` configuration and your phone, then press **Run**. Android Studio installs the debug build, signed with your local debug key.

Re-run the script if a `git pull` changes `gradle/kover-visibility/`. To undo it, remove the `-javaagent` entry from `~/.gradle/gradle.properties`. A signed release APK comes only from the release workflow.

## For contributors

Open a [GitHub issue](https://github.com/pirlruc/medsilo/issues) for a bug or an idea. Propose a code change as a pull request. Each commit by a person needs a `Signed-off-by` trailer, as in the [Developer Certificate of Origin](https://developercertificate.org/). Code, comments, and docs are in English. Fixtures are synthetic only.

- [Architecture](docs/architecture.md)
- [Data handling](docs/data-handling.md)
- [Maintainers](docs/MAINTAINERS.md)
- [Security](SECURITY.md)
- [Decision log](https://github.com/pirlruc/medsilo/issues?q=label%3Aepic)
