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
    authorities: str | None = None,
    grant: str | None = None,
    paths_ref: str | None = None,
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
    if authorities is not None:
        lines.append(attr(12, "authorities", authorities, "0x01010018"))
    if grant is not None:
        lines.append(attr(12, "grantUriPermissions", grant, "0x0101001b"))
    if filt or actions:
        lines += ["              E: intent-filter (line=2)"]
        for action in actions or ["x.ACTION"]:
            lines += ["                  E: action (line=3)", attr(20, "name", action)]
    if paths_ref is not None:
        lines += ["              E: meta-data (line=4)", attr(16, "name", mod.FILE_PROVIDER_META)]
        lines.append(f"{' ' * 16}A: {NS}:resource(0x01010025)={paths_ref}")
    return lines


REMINDER = "com.pirlruc.medsilo.reminder."
FIVE = sorted(mod.REMINDER_ACTIONS)


def reminder_receivers() -> list[list[str]]:
    return [
        component("receiver", REMINDER + "AlarmReceiver", "false"),
        component("receiver", REMINDER + "DoseActionReceiver", "false"),
        component("receiver", REMINDER + "SystemEventReceiver", "false", actions=FIVE),
    ]


def tree(components: list[list[str]], queries: list[str] | None = None, actions: list[str] | None = None, extra_query: list[str] | None = None) -> str:
    lines = ["N: android=" + NS + " (line=2)", "  E: manifest (line=2)", "      E: uses-sdk (line=7)"]
    lines += ["      E: queries (line=17)", "          E: intent (line=18)"]
    for action in actions if actions is not None else ["android.media.action.IMAGE_CAPTURE"]:
        lines += ["              E: action (line=19)", attr(16, "name", action)]
    lines += extra_query or []
    for package in queries or []:
        lines += ["          E: package (line=22)", attr(12, "name", package)]
    lines += ["      E: application (line=33)", attr(8, "name", "com.pirlruc.medsilo.MedsiloApplication")]
    for lines_of in components:
        lines += lines_of
    lines += ["          E: meta-data (line=120)", attr(12, "name", "com.google.android.gms.version")]
    return "\n".join(lines)


MLKIT = "com.google.mlkit.common.internal.MlKitInitProvider"
STARTUP = "androidx.startup.InitializationProvider"


def file_provider(authorities: str = "com.pirlruc.medsilo.captures", grant: str | None = "true", paths_ref: str | None = "@0x7f130001") -> list[str]:
    return component("provider", "androidx.core.content.FileProvider", "false", authorities=authorities, grant=grant, paths_ref=paths_ref)


def release_components() -> list[list[str]]:
    return [
        component("activity", "com.pirlruc.medsilo.MainActivity", "true", filt=True),
        component("activity", "com.pirlruc.medsilo.ui.health.HealthPermissionsRationaleActivity", "false"),
        component("activity", ENTRY, "true", GUARD, filt=True),
        file_provider(),
        component("provider", MLKIT, "false", authorities="com.pirlruc.medsilo.mlkitinitprovider"),
        component("provider", STARTUP, "false", authorities="com.pirlruc.medsilo.androidx-startup"),
        component("service", "androidx.room.MultiInstanceInvalidationService", "false"),
        component("receiver", "androidx.profileinstaller.ProfileInstallReceiver", "true", "android.permission.DUMP", filt=True),
    ] + reminder_receivers()


class ParseTest(unittest.TestCase):
    def test_parses_components_attributes_and_filters(self) -> None:
        manifest = mod.parse_xmltree(tree(release_components()))
        by_name = {c.name: c for c in manifest.components}
        self.assertEqual(11, len(manifest.components))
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

    def test_queries_must_be_exactly_the_camera_intent(self) -> None:
        calendar = ["android.media.action.IMAGE_CAPTURE", "android.intent.action.INSERT"]
        problems = mod.check_components(mod.parse_xmltree(tree(release_components(), actions=calendar)), False)
        self.assertEqual(1, len(problems))
        self.assertIn("queries intents", problems[0])
        self.assertTrue(any("queries intents" in p for p in mod.check_components(mod.parse_xmltree(tree(release_components(), actions=[])), False)))
        extra = ["          E: provider (line=30)", attr(12, "authorities", "x.y")]
        self.assertTrue(any("exactly one intent" in p for p in mod.check_components(mod.parse_xmltree(tree(release_components(), extra_query=extra)), False)))

    def test_every_provider_is_pinned(self) -> None:
        parts = release_components()
        self.assertEqual([], self.check(parts))
        self.assertTrue(any("unexpected provider: a.P" in p for p in self.check(parts + [component("provider", "a.P", "false")])))
        self.assertTrue(any("expected provider missing: " + MLKIT in p for p in self.check([c for c in parts if MLKIT not in " ".join(c)])))

    def test_an_exported_provider_or_a_second_grant_fails(self) -> None:
        parts = release_components() + [component("provider", "a.P", "true"), component("provider", "b.P", "false", grant="true")]
        problems = self.check(parts)
        self.assertTrue(any("provider must not be exported: a.P" in p for p in problems))
        self.assertTrue(any("grantUriPermissions must be true only for the FileProvider: b.P" in p for p in problems))

    def test_the_file_provider_must_grant_and_keep_its_authority_and_paths(self) -> None:
        for provider, expected in (
            (file_provider(grant=None), "grantUriPermissions must be true only"),
            (file_provider(grant="false"), "grantUriPermissions must be true only"),
            (file_provider(authorities="com.example.files"), "FileProvider authority com.example.files"),
            (file_provider(paths_ref=None), "no FILE_PROVIDER_PATHS meta-data resource"),
        ):
            parts = [provider if "FileProvider" in " ".join(c) else c for c in release_components()]
            self.assertTrue(any(expected in p for p in self.check(parts)), expected)

    def test_zero_components_fail_closed(self) -> None:
        self.assertEqual(["no components parsed from the manifest (fail closed)"], self.check([]))


DEBUG_PATHS = """N: android=http://schemas.android.com/apk/res/android (line=2)
E: paths (line=2)
    E: cache-path (line=4)
      A: name="capture" (Raw: "capture")
      A: path="capture/" (Raw: "capture/")
    E: cache-path (line=6)
      A: name="export" (Raw: "export")
      A: path="export/" (Raw: "export/")
"""

# R8 renamed the file to res/8K.xml in release; the content layout is the same.
RELEASE_DUMP = """    resource 0x7f130000 xml/data_extraction_rules
      () (file) res/Xu.xml type=XML
    resource 0x7f130001 xml/file_paths
      () (file) res/8K.xml type=XML
    resource 0x7f130002 xml/m3_button_group_child_size_change
      () (file) res/cA.xml type=XML
"""
DEBUG_DUMP = RELEASE_DUMP.replace("res/8K.xml", "res/xml/file_paths.xml")


class FilePathsTest(unittest.TestCase):
    def test_the_release_resource_is_found_through_its_id_not_its_name(self) -> None:
        self.assertEqual("res/8K.xml", mod.resource_file(RELEASE_DUMP, "@0x7f130001"))
        self.assertEqual("res/Xu.xml", mod.resource_file(RELEASE_DUMP, "@0x7f130000"))
        self.assertEqual("res/cA.xml", mod.resource_file(RELEASE_DUMP, "@0X7F130002"))

    def test_the_debug_resource_keeps_its_path(self) -> None:
        self.assertEqual("res/xml/file_paths.xml", mod.resource_file(DEBUG_DUMP, "@0x7f130001"))

    def test_an_unknown_id_or_a_dump_with_no_file_line_gives_none(self) -> None:
        self.assertIsNone(mod.resource_file(RELEASE_DUMP, "@0x7f139999"))
        self.assertIsNone(mod.resource_file("    resource 0x7f130001 xml/file_paths\n", "@0x7f130001"))
        self.assertIsNone(mod.resource_file("", "@0x7f130001"))

    def test_both_cache_paths_are_read_in_either_layout(self) -> None:
        entries = mod.file_path_entries(DEBUG_PATHS)
        self.assertEqual(mod.FILE_PATHS, set(entries))
        self.assertEqual(2, len(entries))
        self.assertEqual(entries, mod.file_path_entries(DEBUG_PATHS.replace("(line=2)", "(line=9)")))

    def test_an_extra_or_changed_entry_is_not_the_pinned_set(self) -> None:
        extra = DEBUG_PATHS + '    E: files-path (line=8)\n      A: name="x" (Raw: "x")\n      A: path="." (Raw: ".")\n'
        self.assertNotEqual(mod.FILE_PATHS, set(mod.file_path_entries(extra)))
        wider = DEBUG_PATHS.replace('"export/"', '"."')
        self.assertNotEqual(mod.FILE_PATHS, set(mod.file_path_entries(wider)))
        self.assertEqual([], mod.file_path_entries("E: other (line=1)\n"))

    def test_check_file_paths_runs_both_aapt2_calls_and_pins_the_entries(self) -> None:
        from unittest import mock

        manifest = mod.parse_xmltree(tree(release_components()))
        apk = Path("x.apk")

        def fake(tree_text: str, dump: str):
            def run(cmd, **_kwargs):
                out = dump if cmd[1:3] == ["dump", "resources"] else tree_text
                return mock.Mock(stdout=out)

            return run

        for dump, path in ((RELEASE_DUMP, "res/8K.xml"), (DEBUG_DUMP, "res/xml/file_paths.xml")):
            with mock.patch.object(mod.subprocess, "run", side_effect=fake(DEBUG_PATHS, dump)) as run:
                self.assertEqual([], mod.check_file_paths("aapt2", apk, manifest))
                self.assertEqual(["--file", path], run.call_args_list[-1].args[0][3:5])
        wider = DEBUG_PATHS.replace('"export/"', '"."')
        with mock.patch.object(mod.subprocess, "run", side_effect=fake(wider, RELEASE_DUMP)):
            self.assertTrue(any("file_paths" in p for p in mod.check_file_paths("aapt2", apk, manifest)))
        one = DEBUG_PATHS.split("    E: cache-path (line=6)")[0]
        with mock.patch.object(mod.subprocess, "run", side_effect=fake(one, RELEASE_DUMP)):
            self.assertTrue(any("1 entries, expected 2" in p for p in mod.check_file_paths("aapt2", apk, manifest)))
        with mock.patch.object(mod.subprocess, "run", side_effect=fake(DEBUG_PATHS, "")):
            self.assertTrue(any("not found in aapt2 dump resources" in p for p in mod.check_file_paths("aapt2", apk, manifest)))

    def test_a_file_provider_without_a_resource_id_fails_closed(self) -> None:
        parts = [file_provider(paths_ref=None) if "FileProvider" in " ".join(c) else c for c in release_components()]
        problems = mod.check_file_paths("aapt2", Path("x.apk"), mod.parse_xmltree(tree(parts)))
        self.assertEqual(["FileProvider file_paths resource not found (fail closed)"], problems)


class PermissionsTest(unittest.TestCase):
    def test_both_calendar_permissions_are_allowed_and_nothing_next_to_them(self) -> None:
        self.assertLessEqual({"android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"}, mod.ALLOWED)
        self.assertEqual(0, len([p for p in mod.ALLOWED if "CONTACTS" in p or "GET_ACCOUNTS" in p]))

    def test_the_forbidden_network_permissions_stay_forbidden(self) -> None:
        self.assertLessEqual({"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"}, mod.FORBIDDEN)
        self.assertTrue(mod.FORBIDDEN.isdisjoint(mod.ALLOWED))


if __name__ == "__main__":
    unittest.main()
