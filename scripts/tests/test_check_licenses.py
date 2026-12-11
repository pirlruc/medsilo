"""Unit tests for scripts/check-licenses.py exemption handling (SC-LIC-001)."""

from __future__ import annotations

import datetime
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check-licenses.py"
SPEC = importlib.util.spec_from_file_location("check_licenses", SCRIPT)
assert SPEC and SPEC.loader
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

TODAY = datetime.date(2026, 12, 10)
ML = "ML Kit Terms of Service"
ALLOW = ["Apache-2.0"]
DENY = ["GPL-3.0"]


def comp(version: str = "1.0", licence: str = ML, name: str = "text-recognition") -> dict:
    return {
        "group": "com.google.mlkit",
        "name": name,
        "version": version,
        "bom-ref": f"pkg:maven/com.google.mlkit/{name}@{version}",
        "licenses": [{"license": {"name": licence}}],
    }


def deviations(review: str = "2027-06-30", dev_id: str = "SC-LIC-001") -> str:
    return f"deviations:\n  - id: {dev_id}\n    review: {review}\n"


def exemptions(body: str | None = None, dev_id: str = "SC-LIC-001") -> str:
    body = body or f"""      - coordinate: com.google.mlkit:text-recognition:1.0
        license: {ML}
"""
    return f"exemptions:\n  - deviation: {dev_id}\n    components:\n{body}"


class CheckLicensesTest(unittest.TestCase):
    def load(
        self,
        exempt_text: str | None,
        dev_text: str | None = None,
        today: datetime.date = TODAY,
    ) -> dict:
        dev_text = deviations() if dev_text is None else dev_text
        with tempfile.TemporaryDirectory() as tmp:
            exempt_path = Path(tmp) / "exempt.yml"
            dev_path = Path(tmp) / "dev.yml"
            dev_path.write_text(dev_text, encoding="utf-8")
            if exempt_text is not None:
                exempt_path.write_text(exempt_text, encoding="utf-8")
            return mod.load_exemptions(exempt_path, dev_path, today)

    def run_eval(self, components: list[dict], exempt: dict) -> tuple[list, list, list]:
        return mod.evaluate(components, DENY, ALLOW, set(), exempt)

    def test_listed_component_passes(self) -> None:
        denied, disallowed, used = self.run_eval([comp()], self.load(exemptions()))
        self.assertEqual((denied, disallowed), ([], []))
        self.assertEqual(len(used), 1)

    def test_other_version_fails(self) -> None:
        _, disallowed, used = self.run_eval([comp("1.1")], self.load(exemptions()))
        self.assertEqual(len(disallowed), 1)
        self.assertEqual(used, [])

    def test_unlisted_fails(self) -> None:
        _, disallowed, _ = self.run_eval([comp(name="other")], self.load(exemptions()))
        self.assertEqual(len(disallowed), 1)

    def test_different_reported_licence_fails(self) -> None:
        _, disallowed, _ = self.run_eval([comp(licence="Proprietary")], self.load(exemptions()))
        self.assertEqual(len(disallowed), 1)

    def test_denied_licence_fails_even_when_listed(self) -> None:
        text = exemptions("      - coordinate: com.google.mlkit:text-recognition:1.0\n        license: GPL-3.0\n")
        denied, _, _ = self.run_eval([comp(licence="GPL-3.0")], self.load(text))
        self.assertEqual(len(denied), 1)

    def test_expired_review_fails(self) -> None:
        with self.assertRaises(SystemExit) as ctx:
            self.load(exemptions(), deviations(review="2026-12-09"))
        self.assertIn("expired", str(ctx.exception))

    def test_deviation_missing_fails(self) -> None:
        with self.assertRaises(SystemExit) as ctx:
            self.load(exemptions(), "deviations: []\n")
        self.assertIn("not recorded", str(ctx.exception))

    def test_unknown_deviation_id_fails(self) -> None:
        with self.assertRaises(SystemExit):
            self.load(exemptions(dev_id="SC-LIC-999"))

    def test_malformed_entries_fail_closed(self) -> None:
        bad_bodies = [
            "",
            "      - coordinate: a:b\n        license: X\n",
            "      - coordinate: a:b:c\n",
            "      - coordinate: a:b:c\n        license: X\n        extra: 1\n",
            "      - coordinate: a:b:c\n        license: ''\n",
            "      - coordinate: a:b:c\n        license: X\n      - coordinate: a:b:c\n        license: X\n",
        ]
        for body in bad_bodies[1:]:
            with self.subTest(body=body), self.assertRaises(SystemExit):
                self.load(exemptions(body))
        for text in (
            "exemptions:\n  - deviation: SC-LIC-001\n    components: []\n",
            "exemptions:\n  - deviation: SC-LIC-001\n",
            "exemptions: notalist\n",
            "exemptions: [\n",
            "other: 1\n",
        ):
            with self.subTest(text=text), self.assertRaises(SystemExit):
                self.load(text)
        with self.assertRaises(SystemExit):
            self.load(exemptions(), deviations(review="soon"))

    def test_no_exemption_file_behaves_as_before(self) -> None:
        exempt = self.load(None)
        self.assertEqual(exempt, {})
        _, disallowed, used = self.run_eval([comp()], exempt)
        self.assertEqual(len(disallowed), 1)
        self.assertEqual(used, [])

    def test_repo_files_are_consistent(self) -> None:
        root = SCRIPT.parents[1]
        exempt = mod.load_exemptions(root / "config" / "license-exemptions.yml", root / "docs" / "guardrail-deviations.yml", TODAY)
        self.assertEqual(len(exempt), 11)

    def test_deviations_file_matches_schema(self) -> None:
        try:
            import jsonschema
            import yaml
        except ImportError:
            return
        root = SCRIPT.parents[1]
        schema = json.loads((root / "docs" / "guardrails" / "schema" / "guardrail-deviations.schema.json").read_text(encoding="utf-8"))
        data = json.loads(json.dumps(yaml.safe_load((root / "docs" / "guardrail-deviations.yml").read_text(encoding="utf-8")), default=str))
        jsonschema.validate(data, schema)


if __name__ == "__main__":
    unittest.main()
