#!/usr/bin/env python3
"""Checks that docs/release.json is internally consistent.

The website has no runtime GitHub calls: docs/release.json is the only source
for the download buttons, version label and file sizes. A half-updated or
mismatched file would publish wrong links, so every CI run checks it.

Usage:
  scripts/check_release_json.py
  scripts/check_release_json.py --expect-tag v2.0.9

With --expect-tag the file must also describe exactly that release; the tag
workflow runs this after syncing the site.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RELEASE_JSON = ROOT / "docs" / "release.json"
GRADLE_PROPERTIES = ROOT / "gradle.properties"


def warn(message: str) -> None:
    print(f"::warning::{message}")


def app_version_name() -> str | None:
    """The version the app itself is built with (MYUSIQ_VERSION_NAME)."""
    try:
        for line in GRADLE_PROPERTIES.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line.startswith("MYUSIQ_VERSION_NAME="):
                return line.split("=", 1)[1].strip() or None
    except OSError:
        return None
    return None


def fail(message: str) -> None:
    print(f"::error::{message}")
    sys.exit(1)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--expect-tag", help="Tag the file must describe, e.g. v2.0.9")
    args = parser.parse_args()

    if not RELEASE_JSON.exists():
        fail("docs/release.json is missing.")
    try:
        data = json.loads(RELEASE_JSON.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        fail(f"docs/release.json is not valid JSON: {exc}")

    tag = data.get("tag")
    version = data.get("version")
    if not tag or not version:
        fail("docs/release.json must contain both version and tag.")
    if tag != f"v{version}":
        fail(f"docs/release.json tag {tag!r} does not match version {version!r}.")

    for key, prefix in (("phone", "Myusiq-"), ("wear", "Myusiq-Wear-")):
        entry = data.get(key)
        if not isinstance(entry, dict):
            fail(f"docs/release.json is missing the {key} download entry.")
        expected_name = f"{prefix}{tag}.apk"
        if entry.get("name") != expected_name:
            fail(f"{key}.name {entry.get('name')!r} should be {expected_name!r}.")
        url = entry.get("url", "")
        if f"/releases/download/{tag}/{expected_name}" not in url:
            fail(f"{key}.url {url!r} does not point at release {tag}.")
        if not entry.get("sha256") or not entry.get("size_bytes"):
            fail(f"{key} entry is missing sha256 or size_bytes.")

    if args.expect_tag:
        expected = args.expect_tag if args.expect_tag.startswith("v") else f"v{args.expect_tag}"
        if tag != expected:
            fail(f"docs/release.json still describes {tag}, expected {expected}.")

    # Non-failing freshness check: the site advertises release.json's version,
    # so a stale file would publish the wrong download label. Warn only; the
    # actual release sync happens when cutting the tag.
    built_version = app_version_name()
    if built_version and version != built_version:
        warn(
            f"docs/release.json describes {version}, but MYUSIQ_VERSION_NAME is "
            f"{built_version}. Update release.json when cutting the release."
        )

    print(f"docs/release.json is consistent for {tag}.")


if __name__ == "__main__":
    main()
