#!/usr/bin/env python3
"""Offline release gate for the bilingual README current-release sections.

The Gradle file (app/build.gradle.kts) is the single source of truth for the
current versionName/versionCode. Both README.md and README.en.md must declare
that exact version/code and a non-empty changelog for it. Historical version
mentions elsewhere in the READMEs are allowed and ignored.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import List, NamedTuple, Optional, Sequence, Tuple


DEFAULT_READMES: Tuple[str, ...] = ("README.md", "README.en.md")
GRADLE_RELATIVE_PATH = Path("app/build.gradle.kts")

CHINESE_HEADING = re.compile(r"^##\s+[^\w\s]*\s*当前版本\s*$")
ENGLISH_HEADING = re.compile(r"^##\s+[^\w\s]*\s*Current release\s*$", re.IGNORECASE)
CHANGELOG_HEADING = re.compile(
    r"^###\s+[^\w\s]*\s*(?:本版变更|Changes in this release)\s*$",
    re.IGNORECASE,
)
VERSION_LINE = re.compile(
    r"^\s*[-*]\s*(?:\*\*)?(?:当前版本|Current version)(?:\*\*)?\s*[：:]\s*(?P<rest>.+?)\s*$",
    re.IGNORECASE,
)
H2_HEADING = re.compile(r"^##\s+")
ANY_H3_OR_H2_HEADING = re.compile(r"^#{1,3}\s+")
BULLET_LINE = re.compile(r"^\s*[-*+]\s+(?P<body>.+?)\s*$")

# Case-insensitive placeholder-only changelog entries. A real changelog line
# may contain these words inside a sentence; only a whole-line placeholder is
# rejected.
PLACEHOLDER_ENTRIES = {
    "",
    "-",
    "—",
    "…",
    "...",
    "todo",
    "tbd",
    "tba",
    "none",
    "n/a",
    "na",
    "待补充",
    "待填写",
    "待更新",
    "无",
    "暂无",
}


class GateResult(NamedTuple):
    version_name: Optional[str]
    version_code: Optional[str]
    errors: List[str]


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def parse_gradle_version(root: Path) -> Tuple[Optional[str], Optional[str], List[str]]:
    errors: List[str] = []
    gradle_path = root / GRADLE_RELATIVE_PATH
    if not gradle_path.is_file():
        return None, None, [f"missing Gradle version source: {gradle_path}"]

    text = read_text(gradle_path)
    version_names = re.findall(r'\bversionName\s*=\s*"([^"]+)"', text)
    version_codes = re.findall(r"\bversionCode\s*=\s*(\d+)", text)

    unique_names = list(dict.fromkeys(version_names))
    unique_codes = list(dict.fromkeys(version_codes))
    if len(unique_names) != 1 or not unique_names[0].strip():
        errors.append(
            f"{gradle_path}: expected exactly one non-empty versionName, found {unique_names or 'none'}"
        )
    if len(unique_codes) != 1:
        errors.append(
            f"{gradle_path}: expected exactly one versionCode, found {unique_codes or 'none'}"
        )
    if errors:
        return None, None, errors
    return unique_names[0].strip(), unique_codes[0], errors


def find_current_section(lines: Sequence[str]) -> Optional[Tuple[int, int]]:
    heading_indexes = [
        index
        for index, line in enumerate(lines)
        if CHINESE_HEADING.match(line) or ENGLISH_HEADING.match(line)
    ]
    if not heading_indexes:
        return None
    start = heading_indexes[0]
    end = len(lines)
    for index in range(start + 1, len(lines)):
        if H2_HEADING.match(lines[index]):
            end = index
            break
    return start, end


def normalize_markup(value: str) -> str:
    return value.replace("`", "").replace("*", "").strip()


def parse_version_and_code(rest: str) -> Optional[Tuple[str, str]]:
    normalized = normalize_markup(rest)
    normalized = normalized.replace("（", "(").replace("）", ")").replace("，", ",")
    normalized = re.sub(r"\s+", " ", normalized)
    match = re.match(
        r"^(?:v)?(?P<version>[0-9A-Za-z][0-9A-Za-z._+-]*)\s*"
        r"(?:\(|,)\s*(?:version\s*code|versionCode)\s*[:=]?\s*(?P<code>\d+)\s*\)?$",
        normalized,
        re.IGNORECASE,
    )
    if not match:
        return None
    return match.group("version"), match.group("code")


def is_placeholder_entry(body: str) -> bool:
    normalized = normalize_markup(body).strip().strip(".,;:!?。，；：！？").lower()
    normalized = re.sub(r"\s+", " ", normalized)
    return normalized in PLACEHOLDER_ENTRIES


def check_readme(
    root: Path,
    readme_rel: str,
    expected_version: str,
    expected_code: str,
) -> List[str]:
    errors: List[str] = []
    readme_path = root / readme_rel
    if not readme_path.is_file():
        return [f"missing README: {readme_rel}"]

    lines = read_text(readme_path).splitlines()
    section = find_current_section(lines)
    if section is None:
        return [
            f"{readme_rel}: missing current-release section "
            "(expected heading '## 📦 当前版本' or '## 📦 Current release')"
        ]
    start, end = section
    section_lines = lines[start:end]

    parsed_version: Optional[Tuple[str, str]] = None
    for line in section_lines[1:]:
        if CHANGELOG_HEADING.match(line) or ANY_H3_OR_H2_HEADING.match(line):
            break
        match = VERSION_LINE.match(line)
        if not match:
            continue
        parsed = parse_version_and_code(match.group("rest"))
        if parsed is None:
            errors.append(
                f"{readme_rel}: malformed current version line; expected "
                "'<version>' (versionCode <code>)"
            )
        else:
            parsed_version = parsed
        break

    if parsed_version is None and not errors:
        errors.append(
            f"{readme_rel}: missing '当前版本' / 'Current version' declaration "
            "in the current-release section"
        )
    elif parsed_version is not None:
        version, code = parsed_version
        if version != expected_version:
            errors.append(
                f"{readme_rel}: current version is {version}, but "
                f"{GRADLE_RELATIVE_PATH} versionName is {expected_version} (stale README)"
            )
        if code != expected_code:
            errors.append(
                f"{readme_rel}: current versionCode is {code}, but "
                f"{GRADLE_RELATIVE_PATH} versionCode is {expected_code} (stale README)"
            )

    changelog_start: Optional[int] = None
    for relative_index, line in enumerate(section_lines):
        if CHANGELOG_HEADING.match(line):
            changelog_start = relative_index
            break
    if changelog_start is None:
        errors.append(
            f"{readme_rel}: missing '### 本版变更' / '### Changes in this release' "
            "in the current-release section"
        )
        return errors

    bullets: List[str] = []
    for line in section_lines[changelog_start + 1 :]:
        if ANY_H3_OR_H2_HEADING.match(line):
            break
        match = BULLET_LINE.match(line)
        if match:
            bullets.append(match.group("body"))

    meaningful = [bullet for bullet in bullets if not is_placeholder_entry(bullet)]
    if not bullets:
        errors.append(
            f"{readme_rel}: current release changelog is empty; add at least one bullet"
        )
    elif not meaningful:
        errors.append(
            f"{readme_rel}: current release changelog only contains placeholders; "
            "describe this release"
        )
    return errors


def check_release(
    root: Path,
    readmes: Sequence[str] = DEFAULT_READMES,
) -> GateResult:
    root = Path(root)
    version_name, version_code, errors = parse_gradle_version(root)
    if errors:
        return GateResult(version_name, version_code, errors)
    assert version_name is not None and version_code is not None
    for readme in readmes:
        errors.extend(check_readme(root, readme, version_name, version_code))
    return GateResult(version_name, version_code, errors)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Offline gate: check that README.md and README.en.md match the "
            "current versionName/versionCode in app/build.gradle.kts and "
            "include non-empty release notes."
        )
    )
    parser.add_argument(
        "--root",
        default=".",
        help="Repository root containing app/build.gradle.kts and the READMEs (default: current directory)",
    )
    args = parser.parse_args(argv)
    result = check_release(Path(args.root))
    if result.errors:
        for error in result.errors:
            print(f"::error::{error}")
        print(
            f"README release gate FAILED with {len(result.errors)} error(s).",
            file=sys.stderr,
        )
        return 1
    readme_list = ", ".join(DEFAULT_READMES)
    print(
        f"README release gate OK: version {result.version_name} "
        f"(versionCode {result.version_code}); {readme_list} are in sync."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
