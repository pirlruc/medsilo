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


def component(tag: str, name: str, exported: str | None = None, permission: str | None = None, filt: bool = False) -> list[str]:
    lines = [f"          E: {tag} (line=1)", attr(12, "name", name)]
    if exported is not None:
        lines.append(attr(12, "exported", exported, "0x01010010"))
    if permission is not None:
        lines.append(attr(12, "permission", permission, "0x01010006"))
    if filt:
        lines += ["              E: intent-filter (line=2)", "                  E: action (line=3)", attr(20, "name", "x.ACTION")]
    return lines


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
    ]


class ParseTest(unittest.TestCase):
    def test_parses_components_attributes_and_filters(self) -> None:
        manifest = mod.parse_xmltree(tree(release_components()))
        by_name = {c.name: c for c in manifest.components}
        self.assertEqual(6, len(manifest.components))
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

    def test_zero_components_fail_closed(self) -> None:
        self.assertEqual(["no components parsed from the manifest (fail closed)"], self.check([]))


if __name__ == "__main__":
    unittest.main()
