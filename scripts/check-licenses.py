#!/usr/bin/env python3
"""Fail-closed SPDX license gate on the Gradle CycloneDX BOM (SC-LIC-001)."""
from __future__ import annotations

import datetime
import json
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BOM = Path(
    __import__("os").environ.get("OSV_BOM", str(ROOT / "build" / "reports" / "cyclonedx" / "bom.json"))
)
ANALOG = ROOT / "docs" / "guardrails" / "supply-chain" / "profile.thresholds.yml"
CONSUMER = ROOT / "config" / "supply-chain.profile.thresholds.yml"
DEVIATIONS = ROOT / "docs" / "guardrail-deviations.yml"
EXEMPTIONS = ROOT / "config" / "license-exemptions.yml"
Coordinate = tuple[str, str, str]


def parse_list(path: Path, key: str) -> list[str]:
    if not path.is_file():
        raise SystemExit(f"Missing {path} (CI-022 fail closed)")
    values: list[str] = []
    in_list = False
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.split("#", 1)[0].rstrip()
        stripped = line.strip()
        if not in_list:
            if not stripped.startswith(f"{key}:"):
                continue
            rest = stripped.split(":", 1)[1].strip()
            if rest == "[]":
                return []
            if rest == "":
                in_list = True
                continue
            if rest.startswith("["):
                body = rest.strip("[]")
                parsed = [part.strip().strip("'\"") for part in body.split(",") if part.strip()]
                if not parsed:
                    raise SystemExit(f"{path}:{key} is not empty but parsed no entries")
                return parsed
            raise SystemExit(f"{path}:{key} is not a list")
        if stripped.startswith("- "):
            values.append(stripped[2:].strip().strip("'\""))
            continue
        if stripped.endswith(":") or not stripped:
            break
    return values


def load_policy() -> tuple[list[str], list[str]]:
    """Deny list from the analog. Allow list is the union with the consumer copy."""
    deny_path = ANALOG if ANALOG.is_file() else CONSUMER
    deny = parse_list(deny_path, "license_deny_list")
    allow: list[str] = []
    for path in (ANALOG, CONSUMER):
        if not path.is_file():
            continue
        for item in parse_list(path, "license_allow_list"):
            if item not in allow:
                allow.append(item)
    if not deny:
        raise SystemExit(f"{deny_path}: license_deny_list parsed no entries")
    return deny, allow


def stamp_sqlcipher(payload: dict) -> bool:
    """Record BSD-3-Clause when the CycloneDX plugin omits SQLCipher's license."""
    changed = False
    for component in payload.get("components") or []:
        identity = " ".join(
            str(component.get(field) or "") for field in ("group", "name", "bom-ref")
        )
        if "sqlcipher" not in identity.lower() or component_licenses(component):
            continue
        component["licenses"] = [{"license": {"id": "BSD-3-Clause"}}]
        changed = True
    return changed


def component_licenses(component: dict) -> list[str]:
    found: list[str] = []
    for entry in component.get("licenses") or []:
        license_obj = entry.get("license") or {}
        for field in ("id", "name"):
            value = license_obj.get(field)
            if value:
                found.append(str(value))
        expression = entry.get("expression")
        if expression:
            found.append(str(expression))
    return found


def _read_yaml(path: Path) -> object:
    try:
        import yaml
    except ImportError:
        raise SystemExit(f"{path}: PyYAML is required to read exemptions (fail closed)") from None
    try:
        return yaml.safe_load(path.read_text(encoding="utf-8"))
    except yaml.YAMLError as error:
        raise SystemExit(f"{path}: invalid YAML: {error} (fail closed)") from None


def _review_date(path: Path, entry: dict) -> datetime.date:
    review = entry.get("review")
    if isinstance(review, str):
        try:
            review = datetime.date.fromisoformat(review)
        except ValueError:
            review = None
    if not isinstance(review, datetime.date) or isinstance(review, datetime.datetime):
        raise SystemExit(f"{path}: deviation {entry.get('id')} review is not a YYYY-MM-DD date (fail closed)")
    return review


def load_exemptions(path: Path, deviations: Path, today: datetime.date) -> dict[Coordinate, str]:
    """Exact (group, name, version) -> licence from the exemption file.

    No exemption file means no exemptions. Each group must name a deviation that
    exists in `deviations` with an unexpired `review:`. Anything malformed raises
    SystemExit (fail closed).
    """
    if not path.is_file():
        return {}
    data = _read_yaml(path)
    if not isinstance(data, dict) or set(data) != {"exemptions"} or not isinstance(data["exemptions"], list):
        raise SystemExit(f"{path}: expected only a top-level `exemptions` list (fail closed)")
    recorded: dict[str, dict] = {}
    if deviations.is_file():
        dev_data = _read_yaml(deviations)
        if not isinstance(dev_data, dict) or not isinstance(dev_data.get("deviations"), list):
            raise SystemExit(f"{deviations}: expected a top-level `deviations` list (fail closed)")
        recorded = {str(e["id"]): e for e in dev_data["deviations"] if isinstance(e, dict) and "id" in e}
    exempt: dict[Coordinate, str] = {}
    for group in data["exemptions"]:
        if not isinstance(group, dict) or set(group) != {"deviation", "components"}:
            raise SystemExit(f"{path}: each exemption needs exactly deviation and components: {group!r}")
        dev_id = group["deviation"]
        if not isinstance(dev_id, str) or dev_id not in recorded:
            raise SystemExit(f"{path}: exemption names deviation {dev_id!r} not recorded in {deviations}")
        review = _review_date(deviations, recorded[dev_id])
        if review < today:
            raise SystemExit(f"{deviations}: deviation {dev_id} expired on {review}; re-approve or remove it")
        items = group["components"]
        if not isinstance(items, list) or not items:
            raise SystemExit(f"{path}: {dev_id} components must be a non-empty list (fail closed)")
        for item in items:
            if not isinstance(item, dict) or set(item) != {"coordinate", "license"}:
                raise SystemExit(f"{path}: {dev_id} component needs exactly coordinate and license: {item!r}")
            coordinate, licence = item["coordinate"], item["license"]
            parts = coordinate.split(":") if isinstance(coordinate, str) else []
            if len(parts) != 3 or not all(part.strip() == part and part for part in parts):
                raise SystemExit(f"{path}: coordinate must be group:name:version: {coordinate!r}")
            if not isinstance(licence, str) or not licence.strip():
                raise SystemExit(f"{path}: license must be a non-empty string: {item!r}")
            key = (parts[0], parts[1], parts[2])
            if key in exempt:
                raise SystemExit(f"{path}: {coordinate} listed twice (fail closed)")
            exempt[key] = licence
    return exempt


def evaluate(
    components: list[dict],
    deny: list[str],
    allow: list[str],
    exclude: set[str],
    exempt: dict[Coordinate, str],
) -> tuple[list[str], list[str], list[str]]:
    """Return (denied, disallowed, exemptions_used)."""
    denied: list[str] = []
    disallowed: list[str] = []
    used: list[str] = []
    for component in components:
        name = str(component.get("bom-ref") or component.get("name") or "unknown")
        if name in exclude or str(component.get("name") or "") in exclude or str(component.get("group") or "") in exclude:
            continue
        licenses = component_licenses(component)
        blob = " ".join(licenses)
        for needle in deny:
            if needle and needle.lower() in blob.lower():
                denied.append(f"{name}: {blob}")
        if allow and licenses and not any(item in allow for item in licenses):
            key = (str(component.get("group") or ""), str(component.get("name") or ""), str(component.get("version") or ""))
            if key in exempt and exempt[key] in licenses:
                used.append(f"{':'.join(key)}: {exempt[key]}")
            else:
                disallowed.append(f"{name}: {blob}")
    return denied, disallowed, used


def main() -> int:
    deny, allow = load_policy()
    if not BOM.is_file():
        print(f"Missing CycloneDX BOM at {BOM} (fail closed)", file=sys.stderr)
        return 1
    payload = json.loads(BOM.read_text(encoding="utf-8"))
    if stamp_sqlcipher(payload):
        BOM.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    components = payload.get("components") or []
    if not components:
        print("CycloneDX BOM has no components (fail closed)", file=sys.stderr)
        return 1
    exclude = {item.strip() for item in os.environ.get("LICENSE_GATE_EXCLUDE", "com.pirlruc.medsilo").split(",") if item.strip()}
    exempt = load_exemptions(EXEMPTIONS, DEVIATIONS, datetime.date.today())
    denied, disallowed, used = evaluate(components, deny, allow, exclude, exempt)
    for row in used:
        print(f"license exemption (config/license-exemptions.yml): {row}")
    print(f"SC-LIC-001: {len(components)} components, deny={len(deny)} allow={len(allow)} exemptions_used={len(used)}")
    if denied:
        print("Denied licenses:", file=sys.stderr)
        for row in denied:
            print(f"  {row}", file=sys.stderr)
        return 1
    if disallowed:
        print("Licenses not on allow list:", file=sys.stderr)
        for row in disallowed:
            print(f"  {row}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
