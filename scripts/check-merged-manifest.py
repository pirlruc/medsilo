#!/usr/bin/env python3
"""Fail when a built APK requests a permission outside the explicit allow-list.

ML Kit's telemetry transport declares INTERNET and ACCESS_NETWORK_STATE; the app manifest
removes both with tools:node="remove". This reads the merged manifest of the built APK with
`aapt2 dump permissions`, so it also sees release-only merges that the Robolectric
ManifestNetworkTest cannot. INTERNET and ACCESS_NETWORK_STATE are never allowed. Do not widen
ALLOWED without an Epic.

Usage: check-merged-manifest.py [APK_OR_DIR ...]
Default: every APK under app/build/outputs/apk/{debug,release}.
"""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.pirlruc.medsilo"

# Requested (uses-permission) names that may appear in the merged manifest.
ALLOWED = {
    "android.permission.USE_BIOMETRIC",
    # androidx.biometric declares the legacy name for pre-28 devices.
    "android.permission.USE_FINGERPRINT",
    # androidx.core's own signature permission for non-exported dynamic receivers.
    f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
# Permissions the app itself declares.
ALLOWED_DECLARED = {f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
FORBIDDEN = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
}

ENTRY = re.compile(r"^(uses-permission(?:-sdk-23)?|permission):\s*(?:name=)?'?([^'\s]+)'?")


def find_aapt2() -> str:
    override = os.environ.get("AAPT2")
    if override:
        return override
    on_path = shutil.which("aapt2")
    if on_path:
        return on_path
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        found = sorted(
            Path(sdk, "build-tools").glob("*/aapt2"),
            key=lambda p: [int(x) if x.isdigit() else 0 for x in re.split(r"\D+", p.parent.name)],
        )
        if found:
            return str(found[-1])
    raise SystemExit("aapt2 not found: set AAPT2, put it on PATH, or set ANDROID_HOME (fail closed)")


def collect(args: list[str]) -> list[Path]:
    targets = [Path(a) for a in args] or [
        ROOT / "app" / "build" / "outputs" / "apk" / "debug",
        ROOT / "app" / "build" / "outputs" / "apk" / "release",
    ]
    apks: list[Path] = []
    for target in targets:
        if target.is_dir():
            apks.extend(sorted(target.glob("*.apk")))
        elif target.is_file():
            apks.append(target)
        elif args:
            raise SystemExit(f"No such APK or directory: {target} (fail closed)")
    if not apks:
        raise SystemExit("No APK found; run assembleDebug or assembleRelease first (fail closed)")
    return apks


def check(aapt2: str, apk: Path) -> list[str]:
    out = subprocess.run(
        [aapt2, "dump", "permissions", str(apk)], check=True, capture_output=True, text=True
    ).stdout
    problems: list[str] = []
    seen = 0
    for line in out.splitlines():
        match = ENTRY.match(line.strip())
        if not match:
            continue
        kind, name = match.groups()
        seen += 1
        if kind == "permission":
            if name not in ALLOWED_DECLARED:
                problems.append(f"declared permission not allowed: {name}")
        elif kind == "uses-permission-sdk-23":
            problems.append(f"uses-permission-sdk-23 not allowed: {name}")
        elif name in FORBIDDEN:
            problems.append(f"forbidden network permission: {name}")
        elif name not in ALLOWED:
            problems.append(f"permission not on allow-list: {name}")
    if seen == 0:
        problems.append("aapt2 reported no permissions at all (fail closed)")
    return problems


def main() -> int:
    aapt2 = find_aapt2()
    failed = False
    for apk in collect(sys.argv[1:]):
        problems = check(aapt2, apk)
        label = apk.relative_to(ROOT) if apk.is_relative_to(ROOT) else apk
        if problems:
            failed = True
            for problem in problems:
                print(f"{label}: {problem}", file=sys.stderr)
        else:
            print(f"{label}: merged manifest permissions OK")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
