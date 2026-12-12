#!/usr/bin/env python3
"""Fail when a built APK requests a permission outside the explicit allow-list, or exports an unexpected component.

ML Kit's telemetry transport declares INTERNET and ACCESS_NETWORK_STATE; the app manifest
removes both with tools:node="remove". This reads the merged manifest of the built APK with
`aapt2 dump permissions`, so it also sees release-only merges that the Robolectric
ManifestNetworkTest cannot. INTERNET and ACCESS_NETWORK_STATE are never allowed. Do not widen
ALLOWED without an Epic.

It also reads `aapt2 dump xmltree --file AndroidManifest.xml` and requires the exported
components to equal an exact set per build type (a component with an intent-filter and no
`exported` attribute counts as exported), the `<queries>` packages to be empty, and the Health
Connect SDK service to be absent. It also pins the reminder receivers (MS-040): the three must exist, not be
exported, not be direct-boot aware, and carry exactly their intended intent-filter actions (so no
LOCKED_BOOT_COMPLETED and no vendor QUICKBOOT_POWERON). No component or the application may set `android:process`
(the reminder engine's one monitor needs one process), and no component or meta-data name may start with
`androidx.work.` (WorkManager is not used). `parse_xmltree` is pure and unit-tested.

Usage: check-merged-manifest.py [APK_OR_DIR ...]
Default: every APK under app/build/outputs/apk/{debug,release}.
"""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass, field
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
    # Health Connect, read only (KT-SEC-001), one per reading kind.
    "android.permission.health.READ_BLOOD_GLUCOSE",
    "android.permission.health.READ_BLOOD_PRESSURE",
    "android.permission.health.READ_WEIGHT",
    # Medication reminders (MS-040). USE_EXACT_ALARM stays forbidden: Play limits it to alarm and calendar apps.
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.SCHEDULE_EXACT_ALARM",
    "android.permission.RECEIVE_BOOT_COMPLETED",
}
# Permissions the app itself declares.
ALLOWED_DECLARED = {f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
FORBIDDEN = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND",
    "android.permission.health.READ_HEALTH_DATA_HISTORY",
    "android.permission.USE_EXACT_ALARM",
    "android.permission.USE_FULL_SCREEN_INTENT",
    "android.permission.WAKE_LOCK",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
}
# FOREGROUND_SERVICE and every FOREGROUND_SERVICE_<type> permission.
FORBIDDEN_PREFIXES = ("android.permission.health.WRITE_", "android.permission.FOREGROUND_SERVICE")

# Exported components (name -> guarding permission) every build must have, no more.
EXPORTED_RELEASE = {
    f"{PACKAGE}.MainActivity": None,
    "androidx.profileinstaller.ProfileInstallReceiver": "android.permission.DUMP",
    f"{PACKAGE}.ViewPermissionUsageActivity": "android.permission.START_VIEW_PERMISSION_USAGE",
}
# Debug APKs also carry test and preview tooling.
EXPORTED_DEBUG_EXTRA = {
    "androidx.activity.ComponentActivity": None,
    "androidx.compose.ui.tooling.PreviewActivity": None,
}
# Reminder receivers (name -> exact intent-filter actions). Each must be a non-exported, non-direct-boot receiver.
REMINDER_ACTIONS = {
    "android.intent.action.BOOT_COMPLETED",
    "android.intent.action.MY_PACKAGE_REPLACED",
    "android.intent.action.TIMEZONE_CHANGED",
    "android.intent.action.TIME_SET",
    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
}
REMINDER_RECEIVERS: dict[str, set[str]] = {
    f"{PACKAGE}.reminder.AlarmReceiver": set(),
    f"{PACKAGE}.reminder.DoseActionReceiver": set(),
    f"{PACKAGE}.reminder.SystemEventReceiver": REMINDER_ACTIONS,
}
FORBIDDEN_NAME_PREFIXES = ("androidx.work.",)
QUERY_PACKAGES: set[str] = set()
ABSENT_COMPONENTS = {"androidx.health.platform.client.impl.sdkservice.HealthDataSdkService"}
COMPONENT_TAGS = {"activity", "activity-alias", "service", "receiver", "provider"}

ENTRY = re.compile(r"^(uses-permission(?:-sdk-23)?|permission):\s*(?:name=)?'?([^'\s]+)'?")
ELEMENT = re.compile(r"^(\s*)E: ([\w-]+) \(line=\d+\)")
ATTRIBUTE = re.compile(r'^(\s*)A: (?:\S+:)?(\w+)(?:\(0x[0-9a-fA-F]+\))?=("([^"]*)"|\S+)')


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


@dataclass
class Component:
    tag: str
    name: str = ""
    exported: str | None = None
    permission: str | None = None
    has_filter: bool = False
    process: str | None = None
    direct_boot_aware: str | None = None
    enabled: str | None = None
    actions: set[str] = field(default_factory=set)

    @property
    def is_exported(self) -> bool:
        if self.exported is not None:
            return self.exported == "true"
        return self.has_filter  # fail closed: an intent-filter without the attribute is exported


@dataclass
class Manifest:
    components: list[Component] = field(default_factory=list)
    query_packages: set[str] = field(default_factory=set)
    application_process: str | None = None
    meta_names: list[str] = field(default_factory=list)


def parse_xmltree(text: str) -> Manifest:
    """Components under <application> and <queries> packages from `aapt2 dump xmltree` text."""
    manifest = Manifest()
    stack: list[tuple[int, str, Component | None]] = []  # (indent, tag, component)
    for line in text.splitlines():
        element = ELEMENT.match(line)
        if element:
            indent, tag = len(element.group(1)), element.group(2)
            while stack and stack[-1][0] >= indent:
                stack.pop()
            parent = stack[-1] if stack else None
            component: Component | None = None
            if tag in COMPONENT_TAGS and parent is not None and parent[1] == "application":
                component = Component(tag)
                manifest.components.append(component)
            elif tag == "intent-filter" and parent is not None and parent[2] is not None:
                parent[2].has_filter = True
            stack.append((indent, tag, component))
            continue
        attribute = ATTRIBUTE.match(line)
        if attribute and stack:
            indent, key, raw, quoted = len(attribute.group(1)), attribute.group(2), attribute.group(3), attribute.group(4)
            value = quoted if quoted is not None else raw
            owner = next((item for item in reversed(stack) if item[0] == indent - 2), None)
            if owner is None:
                continue
            if owner[2] is not None:
                if key == "name":
                    owner[2].name = value
                elif key == "exported":
                    owner[2].exported = value
                elif key == "permission":
                    owner[2].permission = value
                elif key == "process":
                    owner[2].process = value
                elif key == "directBootAware":
                    owner[2].direct_boot_aware = value
                elif key == "enabled":
                    owner[2].enabled = value
            elif owner[1] == "application" and key == "process":
                manifest.application_process = value
            elif owner[1] == "meta-data" and key == "name":
                manifest.meta_names.append(value)
            elif owner[1] == "action" and key == "name":
                owner_component = next((item[2] for item in reversed(stack) if item[2] is not None), None)
                if owner_component is not None and any(item[1] == "intent-filter" for item in stack):
                    owner_component.actions.add(value)
            elif owner[1] == "package" and key == "name" and len(stack) >= 2 and stack[-2][1] == "queries":
                manifest.query_packages.add(value)
    return manifest


def check_components(manifest: Manifest, debug: bool) -> list[str]:
    """Exported components must equal the known set; queries and the Health Connect SDK service are pinned."""
    if not manifest.components:
        return ["no components parsed from the manifest (fail closed)"]
    problems: list[str] = []
    expected = dict(EXPORTED_RELEASE)
    if debug:
        expected.update(EXPORTED_DEBUG_EXTRA)
    exported = {c.name: c.permission for c in manifest.components if c.is_exported}
    for name in sorted(set(exported) - set(expected)):
        problems.append(f"unexpected exported component: {name}")
    for name in sorted(set(expected) - set(exported)):
        if debug and name in EXPORTED_DEBUG_EXTRA:
            continue
        problems.append(f"expected exported component missing: {name}")
    for name, permission in exported.items():
        if name in expected and permission != expected[name]:
            problems.append(f"exported component {name} is guarded by {permission}, expected {expected[name]}")
    for c in manifest.components:
        if c.name in ABSENT_COMPONENTS:
            problems.append(f"component must be removed: {c.name}")
        if c.process is not None:
            problems.append(f"component sets android:process (one process only): {c.name}")
    if manifest.application_process is not None:
        problems.append("application sets android:process (one process only)")
    for name in [c.name for c in manifest.components] + manifest.meta_names:
        if name.startswith(FORBIDDEN_NAME_PREFIXES):
            problems.append(f"WorkManager is not used, remove: {name}")
    problems.extend(check_reminder_receivers(manifest))
    if manifest.query_packages != QUERY_PACKAGES:
        problems.append(f"queries packages {sorted(manifest.query_packages)} != {sorted(QUERY_PACKAGES)}")
    return problems


def check_reminder_receivers(manifest: Manifest) -> list[str]:
    """The reminder receivers exist and are private: not exported, not direct-boot aware, exactly the intended actions."""
    problems: list[str] = []
    by_name = {c.name: c for c in manifest.components}
    for name, actions in REMINDER_RECEIVERS.items():
        receiver = by_name.get(name)
        if receiver is None or receiver.tag != "receiver":
            problems.append(f"reminder receiver missing: {name}")
            continue
        if receiver.is_exported:
            problems.append(f"reminder receiver must not be exported: {name}")
        if receiver.direct_boot_aware == "true":
            problems.append(f"reminder receiver must not be directBootAware: {name}")
        if receiver.enabled == "false":
            problems.append(f"reminder receiver is disabled: {name}")
        if receiver.actions != actions:
            extra, missing = sorted(receiver.actions - actions), sorted(actions - receiver.actions)
            problems.append(f"reminder receiver {name} actions differ: unexpected {extra}, missing {missing}")
    return problems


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
        elif name in FORBIDDEN or name.startswith(FORBIDDEN_PREFIXES):
            problems.append(f"forbidden permission: {name}")
        elif name not in ALLOWED:
            problems.append(f"permission not on allow-list: {name}")
    if seen == 0:
        problems.append("aapt2 reported no permissions at all (fail closed)")
    tree = subprocess.run(
        [aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)], check=True, capture_output=True, text=True
    ).stdout
    problems.extend(check_components(parse_xmltree(tree), "debug" in apk.parts))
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
            print(f"{label}: merged manifest permissions and exported components OK")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
