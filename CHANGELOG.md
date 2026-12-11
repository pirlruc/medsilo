# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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
