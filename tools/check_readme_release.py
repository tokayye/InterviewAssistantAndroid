#!/usr/bin/env python3
"""Offline release gate for bilingual READMEs and published versionCode baseline.

The Gradle file (app/build.gradle.kts) is the single source of truth for the
current versionName/versionCode. README.md must use only the Chinese
current-release headings/declaration, and README.en.md must use only the
English ones; both must match Gradle and contain real release notes.

For release validation, --check-published-baseline additionally compares the
current version against existing v* Git release tags and the Gradle version at
those tags. A new versionName requires a strictly higher versionCode than the
highest verified published baseline. Existing target tags must match the
current version exactly (allowing legitimate same-tag reruns and current
release documentation commits). Missing, malformed, or unreadable baseline
tags fail closed.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path
from typing import List, NamedTuple, Optional, Sequence, Tuple


DEFAULT_READMES: Tuple[str, ...] = ("README.md", "README.en.md")
GRADLE_RELATIVE_PATH = Path("app/build.gradle.kts")

ZH_CURRENT_HEADING = re.compile(r"^##\s+[^\w\s]*\s*当前版本\s*$")
EN_CURRENT_HEADING = re.compile(
    r"^##\s+[^\w\s]*\s*Current release\s*$", re.IGNORECASE
)
ZH_CHANGELOG_HEADING = re.compile(r"^###\s+[^\w\s]*\s*本版变更\s*$")
EN_CHANGELOG_HEADING = re.compile(
    r"^###\s+[^\w\s]*\s*Changes in this release\s*$", re.IGNORECASE
)
ZH_VERSION_LINE = re.compile(
    r"^\s*[-*]\s*(?:\*\*)?当前版本(?:\*\*)?\s*[：:]\s*(?P<rest>.+?)\s*$"
)
EN_VERSION_LINE = re.compile(
    r"^\s*[-*]\s*(?:\*\*)?Current version(?:\*\*)?\s*[：:]\s*(?P<rest>.+?)\s*$",
    re.IGNORECASE,
)

H2_HEADING = re.compile(r"^##\s+")
ANY_H3_OR_H2_HEADING = re.compile(r"^#{1,3}\s+")
BULLET_LINE = re.compile(r"^\s*[-+*]\s+(?P<body>.+?)\s*$")


class ReadmeSpec(NamedTuple):
    language: str
    heading_display: str
    current_heading: re.Pattern[str]
    opposite_heading: re.Pattern[str]
    version_label: str
    version_line: re.Pattern[str]
    opposite_version_line: re.Pattern[str]
    changelog_label: str
    changelog_heading: re.Pattern[str]
    opposite_changelog_heading: re.Pattern[str]


CHINESE_SPEC = ReadmeSpec(
    language="Chinese",
    heading_display="## 📦 当前版本",
    current_heading=ZH_CURRENT_HEADING,
    opposite_heading=EN_CURRENT_HEADING,
    version_label="当前版本",
    version_line=ZH_VERSION_LINE,
    opposite_version_line=EN_VERSION_LINE,
    changelog_label="本版变更",
    changelog_heading=ZH_CHANGELOG_HEADING,
    opposite_changelog_heading=EN_CHANGELOG_HEADING,
)
ENGLISH_SPEC = ReadmeSpec(
    language="English",
    heading_display="## 📦 Current release",
    current_heading=EN_CURRENT_HEADING,
    opposite_heading=ZH_CURRENT_HEADING,
    version_label="Current version",
    version_line=EN_VERSION_LINE,
    opposite_version_line=ZH_VERSION_LINE,
    changelog_label="Changes in this release",
    changelog_heading=EN_CHANGELOG_HEADING,
    opposite_changelog_heading=ZH_CHANGELOG_HEADING,
)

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


class BaselineEntry(NamedTuple):
    tag: str
    version_name: str
    version_code: str


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def parse_gradle_text(
    text: str, source: str
) -> Tuple[Optional[str], Optional[str], List[str]]:
    errors: List[str] = []
    version_names = re.findall(r'\bversionName\s*=\s*"([^"]+)"', text)
    version_codes = re.findall(r"\bversionCode\s*=\s*(\d+)", text)

    unique_names = list(dict.fromkeys(version_names))
    unique_codes = list(dict.fromkeys(version_codes))
    if len(unique_names) != 1 or not unique_names[0].strip():
        errors.append(
            f"{source}: expected exactly one non-empty versionName, "
            f"found {unique_names or 'none'}"
        )
    if len(unique_codes) != 1:
        errors.append(
            f"{source}: expected exactly one versionCode, found {unique_codes or 'none'}"
        )
    if errors:
        return None, None, errors
    return unique_names[0].strip(), unique_codes[0], errors


def parse_gradle_version(root: Path) -> Tuple[Optional[str], Optional[str], List[str]]:
    gradle_path = root / GRADLE_RELATIVE_PATH
    if not gradle_path.is_file():
        return None, None, [f"missing Gradle version source: {gradle_path}"]
    return parse_gradle_text(read_text(gradle_path), str(gradle_path))


def readme_spec(readme_rel: str) -> ReadmeSpec:
    name = Path(readme_rel).name
    if name == "README.md":
        return CHINESE_SPEC
    if name == "README.en.md":
        return ENGLISH_SPEC
    raise ValueError(f"unsupported README path for language check: {readme_rel}")


def find_current_section(
    lines: Sequence[str], spec: ReadmeSpec
) -> Tuple[Optional[Tuple[int, int]], Optional[int]]:
    heading_indexes = [
        index for index, line in enumerate(lines) if spec.current_heading.match(line)
    ]
    opposite_indexes = [
        index for index, line in enumerate(lines) if spec.opposite_heading.match(line)
    ]
    opposite = opposite_indexes[0] if opposite_indexes else None
    if not heading_indexes:
        return None, opposite
    start = heading_indexes[0]
    end = len(lines)
    for index in range(start + 1, len(lines)):
        if H2_HEADING.match(lines[index]):
            end = index
            break
    return (start, end), opposite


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
    spec = readme_spec(readme_rel)

    lines = read_text(readme_path).splitlines()
    section, opposite_heading_index = find_current_section(lines, spec)
    if section is None:
        message = (
            f"{readme_rel}: missing current-release section "
            f"(expected {spec.language} heading '{spec.heading_display}')"
        )
        if opposite_heading_index is not None:
            message += (
                f"; found wrong-language heading "
                f"'{lines[opposite_heading_index].strip()}'"
            )
        return [message]
    if opposite_heading_index is not None:
        errors.append(
            f"{readme_rel}: {spec.language} README must not use wrong-language "
            f"current-release heading '{lines[opposite_heading_index].strip()}'"
        )
    start, end = section
    section_lines = lines[start:end]

    parsed_version: Optional[Tuple[str, str]] = None
    wrong_declaration: Optional[str] = None
    declaration_seen = False
    for line in section_lines[1:]:
        if (
            spec.changelog_heading.match(line)
            or spec.opposite_changelog_heading.match(line)
            or ANY_H3_OR_H2_HEADING.match(line)
        ):
            break
        if spec.opposite_version_line.match(line):
            wrong_declaration = line.strip()
            declaration_seen = True
            continue
        match = spec.version_line.match(line)
        if not match:
            continue
        declaration_seen = True
        parsed = parse_version_and_code(match.group("rest"))
        if parsed is None:
            errors.append(
                f"{readme_rel}: malformed current version line; expected "
                "'<version>' (versionCode <code>)"
            )
        else:
            parsed_version = parsed
        break

    if wrong_declaration is not None:
        errors.append(
            f"{readme_rel}: {spec.language} README uses wrong-language current "
            f"version declaration '{wrong_declaration}'; expected '{spec.version_label}'"
        )
    if parsed_version is None:
        if not declaration_seen:
            errors.append(
                f"{readme_rel}: missing {spec.language} '{spec.version_label}' "
                "declaration in the current-release section"
            )
    else:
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
    opposite_changelog_line: Optional[str] = None
    for relative_index, line in enumerate(section_lines):
        if spec.opposite_changelog_heading.match(line):
            if opposite_changelog_line is None:
                opposite_changelog_line = line.strip()
            continue
        if spec.changelog_heading.match(line):
            if changelog_start is None:
                changelog_start = relative_index
    if opposite_changelog_line is not None:
        errors.append(
            f"{readme_rel}: {spec.language} README uses wrong-language release "
            f"notes heading '{opposite_changelog_line}'; expected '{spec.changelog_label}'"
        )
    if changelog_start is None:
        errors.append(
            f"{readme_rel}: missing {spec.language} '{spec.changelog_label}' "
            "changelog heading in the current-release section"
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


def run_git(root: Path, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=str(root),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )


def parse_tag_gradle_version(
    root: Path, tag: str
) -> Tuple[Optional[str], Optional[str], List[str]]:
    source = f"{tag}:{GRADLE_RELATIVE_PATH.as_posix()}"
    try:
        completed = run_git(root, "show", source)
    except OSError as exc:
        return None, None, [f"unable to run git to verify baseline tag {tag}: {exc}"]
    if completed.returncode != 0:
        detail = (completed.stderr or completed.stdout).strip() or f"exit {completed.returncode}"
        return (
            None,
            None,
            [
                f"published baseline tag {tag} cannot be verified: unable to read "
                f"{GRADLE_RELATIVE_PATH.as_posix()} ({detail})"
            ],
        )
    return parse_gradle_text(completed.stdout, source)


def verify_published_baseline(
    root: Path, version_name: str, version_code: str
) -> List[str]:
    errors: List[str] = []
    try:
        listed = run_git(root, "tag", "--list", "v*")
    except OSError as exc:
        return [f"unable to run git to verify published release baseline: {exc}"]
    if listed.returncode != 0:
        detail = (listed.stderr or listed.stdout).strip() or f"exit {listed.returncode}"
        return [
            "unable to list published release tags for versionCode baseline "
            f"verification: {detail}"
        ]

    tags = sorted({line.strip() for line in listed.stdout.splitlines() if line.strip()})
    if not tags:
        return [
            "no trusted published release baseline tags found (git tag v*); "
            "refusing release because versionCode monotonicity cannot be verified"
        ]

    target_tag = f"v{version_name}"
    prior_entries: List[BaselineEntry] = []
    for tag in tags:
        tag_name, tag_code, tag_errors = parse_tag_gradle_version(root, tag)
        if tag_errors:
            errors.extend(tag_errors)
            continue
        assert tag_name is not None and tag_code is not None
        if tag == target_tag:
            if tag_name != version_name or tag_code != version_code:
                errors.append(
                    f"existing release tag {target_tag} has {tag_name} "
                    f"(versionCode {tag_code}), but current source is {version_name} "
                    f"(versionCode {version_code}); do not move or reuse a tag with "
                    "a different versionCode"
                )
            continue
        prior_entries.append(BaselineEntry(tag, tag_name, tag_code))

    if errors:
        return errors
    if not prior_entries:
        return [
            f"no trusted published release baseline tags found before {target_tag}; "
            "refusing release because versionCode monotonicity cannot be verified"
        ]

    current_code = int(version_code)
    same_name = [entry for entry in prior_entries if entry.version_name == version_name]
    mismatched = [
        entry for entry in same_name if int(entry.version_code) != current_code
    ]
    if mismatched:
        details = ", ".join(
            f"{entry.tag} (versionCode {entry.version_code})" for entry in mismatched
        )
        errors.append(
            f"versionName {version_name} is already published as {details}, "
            f"but current source uses versionCode {version_code}; same-version "
            "changes must keep the published versionCode"
        )

    highest = max(prior_entries, key=lambda entry: int(entry.version_code))
    highest_code = int(highest.version_code)
    if current_code < highest_code:
        errors.append(
            f"current version {version_name} has versionCode {current_code}, lower "
            f"than published baseline {highest.tag} ({highest.version_name} "
            f"versionCode {highest_code}); versionCode rollback is not allowed"
        )
    elif current_code == highest_code:
        same_as_highest = (
            highest.version_name == version_name
            and not mismatched
            and bool(same_name)
        )
        if not same_as_highest:
            errors.append(
                f"current version {version_name} reuses versionCode {current_code} "
                f"already used by published baseline {highest.tag} "
                f"({highest.version_name} versionCode {highest_code}); a new "
                "versionName requires a strictly higher versionCode"
            )
    return errors


def check_release(
    root: Path,
    readmes: Sequence[str] = DEFAULT_READMES,
    check_published_baseline: bool = False,
) -> GateResult:
    root = Path(root)
    version_name, version_code, errors = parse_gradle_version(root)
    if errors:
        return GateResult(version_name, version_code, errors)
    assert version_name is not None and version_code is not None
    for readme in readmes:
        errors.extend(check_readme(root, readme, version_name, version_code))
    if check_published_baseline:
        errors.extend(verify_published_baseline(root, version_name, version_code))
    return GateResult(version_name, version_code, errors)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Offline gate: check that README.md and README.en.md match the "
            "current versionName/versionCode in app/build.gradle.kts and include "
            "release notes. Optionally verify release versionCode against "
            "trusted v* Git tags before publication."
        )
    )
    parser.add_argument(
        "--root",
        default=".",
        help="Repository root containing app/build.gradle.kts and the READMEs (default: current directory)",
    )
    parser.add_argument(
        "--check-published-baseline",
        action="store_true",
        help=(
            "Compare the current versionCode with existing v* Git release tags. "
            "Required in the Release validate job; fails closed when baseline "
            "tags are missing or unreadable."
        ),
    )
    args = parser.parse_args(argv)
    result = check_release(
        Path(args.root),
        check_published_baseline=args.check_published_baseline,
    )
    if result.errors:
        for error in result.errors:
            print(f"::error::{error}")
        print(
            f"README release gate FAILED with {len(result.errors)} error(s).",
            file=sys.stderr,
        )
        return 1
    readme_list = ", ".join(DEFAULT_READMES)
    suffix = (
        "; published release versionCode baseline verified."
        if args.check_published_baseline
        else "."
    )
    print(
        f"README release gate OK: version {result.version_name} "
        f"(versionCode {result.version_code}); {readme_list} are in sync{suffix}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
