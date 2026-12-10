# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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
