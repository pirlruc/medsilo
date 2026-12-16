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

Plaintext exports (MS-050): the check also pins every merged `<provider>` (none exported; only
`androidx.core.content.FileProvider` grants URI permissions, with the authority `<package>.captures`; the others are
an exact set per build type), the `<queries>` intents (exactly the camera capture intent) and the FileProvider's
`file_paths` entries. R8 renames `res/xml/file_paths.xml` in release (`res/8K.xml`), so the file is found through the
provider's `android.support.FILE_PROVIDER_PATHS` meta-data resource id and `aapt2 dump resources`, then read with
`aapt2 dump xmltree --file`. Exactly two `cache-path` entries are allowed: `capture/` and `export/`.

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
    # Appointments (MS-050), direct mode only; requested together when a person turns on "Keep calendar events up to date".
    "android.permission.READ_CALENDAR",
    "android.permission.WRITE_CALENDAR",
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
# The only intent MedSilo queries for (the camera hand-off). Nothing for calendars: the hand-off launches without a query.
QUERY_ACTIONS = {"android.media.action.IMAGE_CAPTURE"}
FILE_PROVIDER = "androidx.core.content.FileProvider"
FILE_PROVIDER_AUTHORITY = f"{PACKAGE}.captures"
FILE_PROVIDER_META = "android.support.FILE_PROVIDER_PATHS"
# Merged providers that are not ours, per build type. None may be exported or grant URI permissions.
PROVIDERS_RELEASE = {FILE_PROVIDER, "com.google.mlkit.common.internal.MlKitInitProvider", "androidx.startup.InitializationProvider"}
PROVIDERS_DEBUG = set(PROVIDERS_RELEASE)
# The FileProvider's roots: (element, name, path).
FILE_PATHS = {("cache-path", "capture", "capture/"), ("cache-path", "export", "export/")}
ABSENT_COMPONENTS = {"androidx.health.platform.client.impl.sdkservice.HealthDataSdkService"}
COMPONENT_TAGS = {"activity", "activity-alias", "service", "receiver", "provider"}

ENTRY = re.compile(r"^(uses-permission(?:-sdk-23)?|permission):\s*(?:name=)?'?([^'\s]+)'?")
RESOURCE_HEADER = re.compile(r"^\s*resource (0x[0-9a-fA-F]+) \S+")
RESOURCE_FILE = re.compile(r"\(file\) (\S+) type=XML")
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
    authorities: str | None = None
    grant_uri_permissions: str | None = None
    file_paths_ref: str | None = None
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
    query_actions: set[str] = field(default_factory=set)
    query_children: list[str] = field(default_factory=list)


@dataclass
class Node:
    """One element of an `aapt2 dump xmltree` dump: its tag, attributes (name without namespace) and children."""

    tag: str
    indent: int
    attrs: dict[str, str] = field(default_factory=dict)
    children: list["Node"] = field(default_factory=list)


def parse_tree(text: str) -> Node:
    """The element tree of `aapt2 dump xmltree` text, under a synthetic root. Attributes belong to the element 2 columns left."""
    root = Node("root", -2)
    stack = [root]
    for line in text.splitlines():
        element = ELEMENT.match(line)
        if element:
            indent, tag = len(element.group(1)), element.group(2)
            while len(stack) > 1 and stack[-1].indent >= indent:
                stack.pop()
            node = Node(tag, indent)
            stack[-1].children.append(node)
            stack.append(node)
            continue
        attribute = ATTRIBUTE.match(line)
        if attribute:
            indent, key, raw, quoted = len(attribute.group(1)), attribute.group(2), attribute.group(3), attribute.group(4)
            owner = next((item for item in reversed(stack) if item.indent == indent - 2), None)
            if owner is not None:
                owner.attrs[key] = quoted if quoted is not None else raw
    return root


def walk(node: Node):
    """Every descendant of [node], depth first."""
    for child in node.children:
        yield child
        yield from walk(child)


def parse_xmltree(text: str) -> Manifest:
    """Components under <application>, <queries> content and provider meta-data from `aapt2 dump xmltree` text."""
    manifest = Manifest()
    root = parse_tree(text)
    for node in walk(root):
        if node.tag == "application":
            manifest.application_process = node.attrs.get("process")
            for child in node.children:
                if child.tag in COMPONENT_TAGS:
                    manifest.components.append(component_of(child))
        elif node.tag == "queries":
            for child in node.children:
                manifest.query_children.append(child.tag)
                if child.tag == "package" and "name" in child.attrs:
                    manifest.query_packages.add(child.attrs["name"])
                if child.tag == "intent":
                    manifest.query_actions.update(a.attrs["name"] for a in child.children if a.tag == "action" and "name" in a.attrs)
        elif node.tag == "meta-data" and "name" in node.attrs:
            manifest.meta_names.append(node.attrs["name"])
    return manifest


def component_of(node: Node) -> Component:
    """The security-relevant attributes of one component element, with its intent-filter actions and provider paths ref."""
    attrs = node.attrs
    component = Component(
        node.tag,
        name=attrs.get("name", ""),
        exported=attrs.get("exported"),
        permission=attrs.get("permission"),
        process=attrs.get("process"),
        direct_boot_aware=attrs.get("directBootAware"),
        enabled=attrs.get("enabled"),
        authorities=attrs.get("authorities"),
        grant_uri_permissions=attrs.get("grantUriPermissions"),
    )
    for child in node.children:
        if child.tag == "intent-filter":
            component.has_filter = True
            component.actions.update(a.attrs["name"] for a in child.children if a.tag == "action" and "name" in a.attrs)
        elif child.tag == "meta-data" and child.attrs.get("name") == FILE_PROVIDER_META:
            component.file_paths_ref = child.attrs.get("resource")
    return component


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
    problems.extend(check_queries(manifest))
    problems.extend(check_providers(manifest, debug))
    return problems


def check_queries(manifest: Manifest) -> list[str]:
    """`<queries>` holds exactly one `<intent>` with the camera capture action: no calendar intent, provider or package."""
    problems: list[str] = []
    if manifest.query_actions != QUERY_ACTIONS:
        problems.append(f"queries intents {sorted(manifest.query_actions)} != {sorted(QUERY_ACTIONS)}")
    if sorted(manifest.query_children) != ["intent"]:
        problems.append(f"queries must hold exactly one intent and nothing else, found {sorted(manifest.query_children)}")
    return problems


def check_providers(manifest: Manifest, debug: bool) -> list[str]:
    """Every merged provider: none exported, only the FileProvider grants URIs (authority pinned), the rest a known set."""
    problems: list[str] = []
    providers = [c for c in manifest.components if c.tag == "provider"]
    expected = PROVIDERS_DEBUG if debug else PROVIDERS_RELEASE
    names = {c.name for c in providers}
    for name in sorted(names - expected):
        problems.append(f"unexpected provider: {name}")
    for name in sorted(expected - names):
        problems.append(f"expected provider missing: {name}")
    for provider in providers:
        if provider.is_exported:
            problems.append(f"provider must not be exported: {provider.name}")
        granting = provider.grant_uri_permissions == "true"
        if granting != (provider.name == FILE_PROVIDER):
            problems.append(f"grantUriPermissions must be true only for the FileProvider: {provider.name}")
        if provider.name == FILE_PROVIDER:
            if provider.authorities != FILE_PROVIDER_AUTHORITY:
                problems.append(f"FileProvider authority {provider.authorities} != {FILE_PROVIDER_AUTHORITY}")
            if not provider.file_paths_ref:
                problems.append("FileProvider has no FILE_PROVIDER_PATHS meta-data resource")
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


def resource_file(dump: str, ref: str) -> str | None:
    """The file path of the XML resource [ref] (`@0x7f130001`) in `aapt2 dump resources` text, or None. R8 renames it in release."""
    wanted = ref.lstrip("@").lower()
    current: str | None = None
    for line in dump.splitlines():
        header = RESOURCE_HEADER.match(line)
        if header:
            current = header.group(1).lower()
            continue
        match = RESOURCE_FILE.search(line)
        if match and current == wanted:
            return match.group(1)
    return None


def file_path_entries(tree: str) -> list[tuple[str, str, str]]:
    """The (element, name, path) of every entry under `<paths>` in a FileProvider XML dump, in file order."""
    entries: list[tuple[str, str, str]] = []
    for paths in parse_tree(tree).children:
        if paths.tag != "paths":
            continue
        entries.extend((entry.tag, entry.attrs.get("name", ""), entry.attrs.get("path", "")) for entry in paths.children)
    return entries


def check_file_paths(aapt2: str, apk: Path, manifest: Manifest) -> list[str]:
    """The FileProvider's XML, found through its meta-data resource id, holds exactly the two cache-path entries."""
    providers = [c for c in manifest.components if c.name == FILE_PROVIDER and c.file_paths_ref]
    if not providers:
        return ["FileProvider file_paths resource not found (fail closed)"]
    dump = subprocess.run([aapt2, "dump", "resources", str(apk)], check=True, capture_output=True, text=True).stdout
    path = resource_file(dump, providers[0].file_paths_ref or "")
    if path is None:
        return [f"resource {providers[0].file_paths_ref} not found in aapt2 dump resources (fail closed)"]
    tree = subprocess.run([aapt2, "dump", "xmltree", "--file", path, str(apk)], check=True, capture_output=True, text=True).stdout
    entries = file_path_entries(tree)
    problems = [f"file_paths ({path}): {len(entries)} entries, expected {len(FILE_PATHS)}"] if len(entries) != len(FILE_PATHS) else []
    if set(entries) != FILE_PATHS:
        problems.append(f"file_paths ({path}) {sorted(entries)} != {sorted(FILE_PATHS)}")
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
    manifest = parse_xmltree(tree)
    problems.extend(check_components(manifest, "debug" in apk.parts))
    problems.extend(check_file_paths(aapt2, apk, manifest))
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
            print(f"{label}: merged manifest permissions, exported components, providers, queries and file_paths OK")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
