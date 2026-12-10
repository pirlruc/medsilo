"""Unit tests for scripts/check-licenses.py exemption handling (SC-LIC-001)."""

from __future__ import annotations

import datetime
import importlib.util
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


def deviations(review: str = "2027-06-30", body: str | None = None) -> str:
    body = body or f"""    components:
      - coordinate: com.google.mlkit:text-recognition:1.0
        license: {ML}
"""
    return f"deviations:\n  - id: SC-LIC-001\n    review: {review}\n{body}"


class CheckLicensesTest(unittest.TestCase):
    def load(self, text: str | None, today: datetime.date = TODAY) -> dict:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "dev.yml"
            if text is not None:
                path.write_text(text, encoding="utf-8")
            return mod.load_exemptions(path, today)

    def run_eval(self, components: list[dict], exempt: dict) -> tuple[list, list, list]:
        return mod.evaluate(components, DENY, ALLOW, set(), exempt)

    def test_listed_component_passes(self) -> None:
        denied, disallowed, used = self.run_eval([comp()], self.load(deviations()))
        self.assertEqual((denied, disallowed), ([], []))
        self.assertEqual(len(used), 1)

    def test_other_version_fails(self) -> None:
        _, disallowed, used = self.run_eval([comp("1.1")], self.load(deviations()))
        self.assertEqual(len(disallowed), 1)
        self.assertEqual(used, [])

    def test_unlisted_fails(self) -> None:
        _, disallowed, _ = self.run_eval([comp(name="other")], self.load(deviations()))
        self.assertEqual(len(disallowed), 1)

    def test_different_reported_licence_fails(self) -> None:
        _, disallowed, _ = self.run_eval([comp(licence="Proprietary")], self.load(deviations()))
        self.assertEqual(len(disallowed), 1)

    def test_denied_licence_fails_even_when_listed(self) -> None:
        text = deviations(body="    components:\n      - coordinate: com.google.mlkit:text-recognition:1.0\n        license: GPL-3.0\n")
        denied, _, _ = self.run_eval([comp(licence="GPL-3.0")], self.load(text))
        self.assertEqual(len(denied), 1)

    def test_expired_review_fails(self) -> None:
        with self.assertRaises(SystemExit) as ctx:
            self.load(deviations(review="2026-12-09"))
        self.assertIn("expired", str(ctx.exception))

    def test_malformed_entries_fail_closed(self) -> None:
        bad_bodies = [
            "    components: []\n",
            "    components: notalist\n",
            "    components:\n      - coordinate: a:b\n        license: X\n",
            "    components:\n      - coordinate: a:b:c\n",
            "    components:\n      - coordinate: a:b:c\n        license: X\n        extra: 1\n",
            "    components:\n      - coordinate: a:b:c\n        license: ''\n",
            "    components:\n      - coordinate: a:b:c\n        license: X\n      - coordinate: a:b:c\n        license: X\n",
        ]
        for body in bad_bodies:
            with self.subTest(body=body), self.assertRaises(SystemExit):
                self.load(deviations(body=body))
        with self.assertRaises(SystemExit):
            self.load(deviations(review="soon"))
        with self.assertRaises(SystemExit):
            self.load("deviations: [")
        with self.assertRaises(SystemExit):
            self.load("something: else\n")

    def test_no_deviations_file_behaves_as_before(self) -> None:
        exempt = self.load(None)
        self.assertEqual(exempt, {})
        _, disallowed, used = self.run_eval([comp()], exempt)
        self.assertEqual(len(disallowed), 1)
        self.assertEqual(used, [])

    def test_other_deviations_ignored(self) -> None:
        text = "deviations:\n  - id: KT-TEST-002\n    review: 2020-01-01\n"
        self.assertEqual(self.load(text), {})


if __name__ == "__main__":
    unittest.main()
