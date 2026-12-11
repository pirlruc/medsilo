"""Unit tests for the exported-component and queries checks of scripts/check-merged-manifest.py."""

from __future__ import annotations

import importlib.util
import sys
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check-merged-manifest.py"
SPEC = importlib.util.spec_from_file_location("check_merged_manifest", SCRIPT)
assert SPEC and SPEC.loader
mod = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = mod
SPEC.loader.exec_module(mod)

NS = "http://schemas.android.com/apk/res/android"
ENTRY = "com.pirlruc.medsilo.ViewPermissionUsageActivity"
GUARD = "android.permission.START_VIEW_PERMISSION_USAGE"


def attr(indent: int, key: str, value: str | None, code: str = "0x01010003") -> str:
    shown = value if value in ("true", "false") else f'"{value}" (Raw: "{value}")'
    return f"{' ' * indent}A: {NS}:{key}({code})={shown}"


def component(
    tag: str,
    name: str,
    exported: str | None = None,
    permission: str | None = None,
    filt: bool = False,
    actions: list[str] | None = None,
    process: str | None = None,
    boot_aware: str | None = None,
    enabled: str | None = None,
) -> list[str]:
    lines = [f"          E: {tag} (line=1)", attr(12, "name", name)]
    if exported is not None:
        lines.append(attr(12, "exported", exported, "0x01010010"))
    if permission is not None:
        lines.append(attr(12, "permission", permission, "0x01010006"))
    if process is not None:
        lines.append(attr(12, "process", process, "0x01010011"))
    if boot_aware is not None:
        lines.append(attr(12, "directBootAware", boot_aware, "0x01010505"))
    if enabled is not None:
        lines.append(attr(12, "enabled", enabled, "0x0101000e"))
    if filt or actions:
        lines += ["              E: intent-filter (line=2)"]
        for action in actions or ["x.ACTION"]:
            lines += ["                  E: action (line=3)", attr(20, "name", action)]
    return lines


REMINDER = "com.pirlruc.medsilo.reminder."
FIVE = sorted(mod.REMINDER_ACTIONS)


def reminder_receivers() -> list[list[str]]:
    return [
        component("receiver", REMINDER + "AlarmReceiver", "false"),
        component("receiver", REMINDER + "DoseActionReceiver", "false"),
        component("receiver", REMINDER + "SystemEventReceiver", "false", actions=FIVE),
    ]


def tree(components: list[list[str]], queries: list[str] | None = None) -> str:
    lines = ["N: android=" + NS + " (line=2)", "  E: manifest (line=2)", "      E: uses-sdk (line=7)"]
    lines += ["      E: queries (line=17)", "          E: intent (line=18)", "              E: action (line=19)"]
    lines.append(attr(16, "name", "android.media.action.IMAGE_CAPTURE"))
    for package in queries or []:
        lines += ["          E: package (line=22)", attr(12, "name", package)]
    lines += ["      E: application (line=33)", attr(8, "name", "com.pirlruc.medsilo.MedsiloApplication")]
    for lines_of in components:
        lines += lines_of
    lines += ["          E: meta-data (line=120)", attr(12, "name", "com.google.android.gms.version")]
    return "\n".join(lines)


def release_components() -> list[list[str]]:
    return [
        component("activity", "com.pirlruc.medsilo.MainActivity", "true", filt=True),
        component("activity", "com.pirlruc.medsilo.ui.health.HealthPermissionsRationaleActivity", "false"),
        component("activity", ENTRY, "true", GUARD, filt=True),
        component("provider", "androidx.core.content.FileProvider", "false"),
        component("service", "androidx.room.MultiInstanceInvalidationService", "false"),
        component("receiver", "androidx.profileinstaller.ProfileInstallReceiver", "true", "android.permission.DUMP", filt=True),
    ] + reminder_receivers()


class ParseTest(unittest.TestCase):
    def test_parses_components_attributes_and_filters(self) -> None:
        manifest = mod.parse_xmltree(tree(release_components()))
        by_name = {c.name: c for c in manifest.components}
        self.assertEqual(9, len(manifest.components))
        self.assertTrue(by_name["com.pirlruc.medsilo.MainActivity"].is_exported)
        self.assertEqual(GUARD, by_name[ENTRY].permission)
        self.assertFalse(by_name["androidx.core.content.FileProvider"].is_exported)
        self.assertEqual(set(), manifest.query_packages)

    def test_meta_data_and_intent_children_are_not_components(self) -> None:
        names = [c.name for c in mod.parse_xmltree(tree(release_components())).components]
        self.assertNotIn("com.google.android.gms.version", names)

    def test_query_packages_are_collected(self) -> None:
        manifest = mod.parse_xmltree(tree(release_components(), ["com.example.other"]))
        self.assertEqual({"com.example.other"}, manifest.query_packages)

    def test_intent_filter_without_exported_counts_as_exported(self) -> None:
        manifest = mod.parse_xmltree(tree([component("activity", "a.B", None, filt=True), component("activity", "a.C")]))
        exported = {c.name for c in manifest.components if c.is_exported}
        self.assertEqual({"a.B"}, exported)

    def test_parses_process_direct_boot_enabled_and_filter_actions(self) -> None:
        parts = [component("receiver", "a.R", "false", actions=["a.ONE", "a.TWO"], process=":x", boot_aware="true", enabled="false")]
        receiver = mod.parse_xmltree(tree(parts)).components[0]
        self.assertEqual({"a.ONE", "a.TWO"}, receiver.actions)
        self.assertEqual(":x", receiver.process)
        self.assertEqual("true", receiver.direct_boot_aware)
        self.assertEqual("false", receiver.enabled)

    def test_application_process_and_meta_data_names_are_collected(self) -> None:
        text = tree(release_components()).replace(
            attr(8, "name", "com.pirlruc.medsilo.MedsiloApplication"),
            attr(8, "name", "com.pirlruc.medsilo.MedsiloApplication") + "\n" + attr(8, "process", ":other", "0x01010011"),
        )
        manifest = mod.parse_xmltree(text)
        self.assertEqual(":other", manifest.application_process)
        self.assertIn("com.google.android.gms.version", manifest.meta_names)

    def test_empty_tree_parses_no_components(self) -> None:
        self.assertEqual([], mod.parse_xmltree("").components)


class CheckTest(unittest.TestCase):
    def check(self, components: list[list[str]], debug: bool = False, queries: list[str] | None = None) -> list[str]:
        return mod.check_components(mod.parse_xmltree(tree(components, queries)), debug)

    def test_release_set_passes(self) -> None:
        self.assertEqual([], self.check(release_components()))

    def test_debug_may_add_tooling_but_release_may_not(self) -> None:
        extra = [
            component("activity", "androidx.activity.ComponentActivity", "true"),
            component("activity", "androidx.compose.ui.tooling.PreviewActivity", "true"),
        ]
        self.assertEqual([], self.check(release_components() + extra, debug=True))
        self.assertEqual(2, len(self.check(release_components() + extra)))

    def test_new_exported_component_fails(self) -> None:
        problems = self.check(release_components() + [component("activity", "a.Leak", "true")])
        self.assertEqual(["unexpected exported component: a.Leak"], problems)

    def test_unguarded_permission_usage_activity_fails(self) -> None:
        parts = release_components()
        parts[2] = component("activity", ENTRY, "true", None, filt=True)
        self.assertTrue(any("guarded by None" in p for p in self.check(parts)))

    def test_exported_rationale_activity_fails(self) -> None:
        parts = release_components()
        parts[1] = component("activity", "com.pirlruc.medsilo.ui.health.HealthPermissionsRationaleActivity", "true")
        self.assertTrue(any("unexpected exported component" in p for p in self.check(parts)))

    def test_missing_expected_component_fails(self) -> None:
        self.assertTrue(any("missing" in p for p in self.check(release_components()[:2])))

    def test_sdk_service_must_be_absent(self) -> None:
        sdk = component("service", "androidx.health.platform.client.impl.sdkservice.HealthDataSdkService", "false")
        self.assertTrue(any("must be removed" in p for p in self.check(release_components() + [sdk])))

    def test_queries_package_fails(self) -> None:
        self.assertTrue(any("queries" in p for p in self.check(release_components(), queries=["com.google.android.apps.healthdata"])))

    def test_receiver_with_a_filter_and_no_exported_attribute_fails(self) -> None:
        parts = release_components()[:-3] + [
            component("receiver", REMINDER + "AlarmReceiver", None, filt=True),
            component("receiver", REMINDER + "DoseActionReceiver", "false"),
            component("receiver", REMINDER + "SystemEventReceiver", "false", actions=FIVE),
        ]
        problems = self.check(parts)
        self.assertTrue(any("must not be exported: " + REMINDER + "AlarmReceiver" in p for p in problems))
        self.assertTrue(any("unexpected exported component: " + REMINDER + "AlarmReceiver" in p for p in problems))
        self.assertTrue(any("AlarmReceiver actions differ" in p for p in problems))

    def test_extra_or_missing_action_fails(self) -> None:
        for actions in (FIVE + ["android.intent.action.LOCKED_BOOT_COMPLETED"], FIVE[:-1], FIVE + ["com.htc.intent.action.QUICKBOOT_POWERON"]):
            parts = release_components()[:-1] + [component("receiver", REMINDER + "SystemEventReceiver", "false", actions=actions)]
            self.assertTrue(any("SystemEventReceiver actions differ" in p for p in self.check(parts)), actions)

    def test_direct_boot_disabled_or_missing_receiver_fails(self) -> None:
        aware = release_components()[:-3] + [
            component("receiver", REMINDER + "AlarmReceiver", "false", boot_aware="true"),
            component("receiver", REMINDER + "DoseActionReceiver", "false", enabled="false"),
        ]
        problems = self.check(aware)
        self.assertTrue(any("directBootAware" in p for p in problems))
        self.assertTrue(any("is disabled" in p for p in problems))
        self.assertTrue(any("missing: " + REMINDER + "SystemEventReceiver" in p for p in problems))

    def test_a_process_attribute_fails(self) -> None:
        parts = release_components()[:-3] + [
            component("receiver", REMINDER + "AlarmReceiver", "false", process=":x"),
            component("receiver", REMINDER + "DoseActionReceiver", "false"),
            component("receiver", REMINDER + "SystemEventReceiver", "false", actions=FIVE),
        ]
        self.assertEqual(["component sets android:process (one process only): " + REMINDER + "AlarmReceiver"], self.check(parts))

    def test_work_manager_components_and_meta_data_fail(self) -> None:
        job = component("service", "androidx.work.impl.background.systemjob.SystemJobService", "false")
        self.assertTrue(any("WorkManager" in p for p in self.check(release_components() + [job])))
        init = ["          E: meta-data (line=121)", attr(12, "name", "androidx.work.WorkManagerInitializer")]
        self.assertTrue(any("androidx.work.WorkManagerInitializer" in p for p in self.check(release_components() + [init])))

    def test_zero_components_fail_closed(self) -> None:
        self.assertEqual(["no components parsed from the manifest (fail closed)"], self.check([]))


if __name__ == "__main__":
    unittest.main()
