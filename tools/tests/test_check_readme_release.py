"""Positive and negative tests for the offline bilingual README release gate."""

from __future__ import annotations

import importlib.util
import io
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

SCRIPT_PATH = Path(__file__).resolve().parents[1] / "check_readme_release.py"
REPO_ROOT = Path(__file__).resolve().parents[2]

_spec = importlib.util.spec_from_file_location("check_readme_release", SCRIPT_PATH)
assert _spec is not None and _spec.loader is not None
gate = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(gate)


GRADLE_TEMPLATE = """\
android {{
    defaultConfig {{
        applicationId = "com.interviewassistant.android"
        versionCode = {code}
        versionName = "{version}"
    }}
}}
"""

ZH_README_TEMPLATE = """\
# Demo

## 📦 当前版本

- **当前版本**：`{version}`（versionCode `{code}`）

### 本版变更

{bullets}

## 📥 下载 APK

`v0.0.8`（code 37）可升级到当前版本；历史版本说明不影响当前版本检查。
"""

EN_README_TEMPLATE = """\
# Demo

## 📦 Current release

- **Current version**: `{version}` (versionCode `{code}`)

### Changes in this release

{bullets}

## 📥 Download the APK

`v0.0.8` (code 37) upgrades to this release; historical mentions are allowed.
"""


def write_repo(root: Path, *, version: str = "0.0.9", code: int = 38,
               zh: str | None = None, en: str | None = None,
               zh_bullets: str = "- 本地知识库更新\n- 中文回答修复",
               en_bullets: str = "- Local knowledge base update\n- Chinese answer fix") -> None:
    (root / "app").mkdir(parents=True, exist_ok=True)
    (root / "app" / "build.gradle.kts").write_text(
        GRADLE_TEMPLATE.format(version=version, code=code), encoding="utf-8"
    )
    if zh is None:
        zh = ZH_README_TEMPLATE.format(version=version, code=code, bullets=zh_bullets)
    if en is None:
        en = EN_README_TEMPLATE.format(version=version, code=code, bullets=en_bullets)
    (root / "README.md").write_text(zh, encoding="utf-8")
    (root / "README.en.md").write_text(en, encoding="utf-8")


def run_git(root: Path, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args], cwd=root, check=True, capture_output=True,
        text=True, encoding="utf-8", errors="replace",
    )


def init_git(root: Path) -> None:
    run_git(root, "init", "-q")
    run_git(root, "config", "user.name", "Test User")
    run_git(root, "config", "user.email", "test@example.com")
    run_git(root, "config", "commit.gpgsign", "false")
    run_git(root, "config", "tag.gpgsign", "false")


def commit_gradle(root: Path, version: str, code: int, message: str) -> None:
    (root / "app").mkdir(parents=True, exist_ok=True)
    (root / "app" / "build.gradle.kts").write_text(
        GRADLE_TEMPLATE.format(version=version, code=code), encoding="utf-8"
    )
    run_git(root, "add", "-A")
    run_git(root, "commit", "-q", "-m", message)


def init_history(
    root: Path,
    releases: list[tuple[str, int]],
    *,
    current: tuple[str, int] | None = None,
    tag_current: bool = False,
) -> None:
    init_git(root)
    for version, code in releases:
        commit_gradle(root, version, code, f"release {version}")
        run_git(root, "tag", f"v{version}")
    if current is not None:
        write_repo(root, version=current[0], code=current[1])
        run_git(root, "add", "-A")
        run_git(root, "commit", "-q", "-m", "current release docs")
        if tag_current:
            run_git(root, "tag", f"v{current[0]}")


class ReadmeReleaseGateTests(unittest.TestCase):
    def test_valid_bilingual_readmes_pass_and_allow_historical_versions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root)
            result = gate.check_release(root)
            self.assertEqual(result.errors, [])
            self.assertEqual(result.version_name, "0.0.9")
            self.assertEqual(result.version_code, "38")

    def test_prerelease_version_and_custom_code_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, version="0.2.0-beta.3", code=42)
            result = gate.check_release(root)
            self.assertEqual(result.errors, [])

    def test_repository_readmes_match_gradle_current_version(self) -> None:
        result = gate.check_release(REPO_ROOT)
        self.assertEqual(result.errors, [])

    def test_missing_chinese_current_release_section_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, zh="# Demo\n\nv0.0.9 code 38\n")
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "missing current-release section" in e
                                for e in result.errors), result.errors)

    def test_missing_english_current_release_section_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, en="# Demo\n\nHistorical v0.0.8 code 37 only.\n")
            result = gate.check_release(root)
            self.assertTrue(any("README.en.md" in e and "missing current-release section" in e
                                for e in result.errors), result.errors)

    def test_stale_version_in_one_readme_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, en=EN_README_TEMPLATE.format(
                version="0.0.8", code=38, bullets="- Old release entry"))
            result = gate.check_release(root)
            self.assertTrue(any("README.en.md" in e and "stale README" in e
                                for e in result.errors), result.errors)

    def test_stale_version_code_in_one_readme_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, zh=ZH_README_TEMPLATE.format(
                version="0.0.9", code=37, bullets="- 当前版本内容"))
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "versionCode" in e and "stale README" in e
                                for e in result.errors), result.errors)

    def test_empty_changelog_fails_both_readmes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, zh_bullets="", en_bullets="")
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "changelog is empty" in e
                                for e in result.errors), result.errors)
            self.assertTrue(any("README.en.md" in e and "changelog is empty" in e
                                for e in result.errors), result.errors)

    def test_placeholder_only_changelog_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root, zh_bullets="- TODO", en_bullets="- TBD")
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "placeholders" in e
                                for e in result.errors), result.errors)
            self.assertTrue(any("README.en.md" in e and "placeholders" in e
                                for e in result.errors), result.errors)

    def test_missing_changelog_heading_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = "# Demo\n\n## 📦 当前版本\n\n- **当前版本**：`0.0.9`（versionCode `38`）\n"
            write_repo(root, zh=zh)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "本版变更" in e
                                for e in result.errors), result.errors)

    def test_missing_version_code_in_declaration_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = ZH_README_TEMPLATE.format(version="0.0.9", code=38, bullets="- 更新").replace(
                "（versionCode `38`）", "")
            write_repo(root, zh=zh)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "malformed current version line" in e
                                for e in result.errors), result.errors)

    def test_historical_section_does_not_replace_missing_current_section(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = (
                "# Demo\n\n## 🗂️ 历史版本\n\n"
                "- **当前版本**：`0.0.9`（versionCode `38`）\n\n"
                "### 本版变更\n\n- 旧版本内容\n"
            )
            write_repo(root, zh=zh)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "missing current-release section" in e
                                for e in result.errors), result.errors)

    def test_history_section_after_current_release_is_allowed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 当前版本更新") + (
                "\n## 🗂️ 历史版本\n\n- **当前版本**：`0.0.8`（versionCode `37`）\n"
                "- **本版变更**：旧版本说明\n"
            )
            write_repo(root, zh=zh)
            result = gate.check_release(root)
            self.assertEqual(result.errors, [])

    def test_missing_readme_file_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root)
            (root / "README.en.md").unlink()
            result = gate.check_release(root)
            self.assertTrue(any("missing README: README.en.md" in e for e in result.errors),
                            result.errors)

    def test_missing_or_duplicate_gradle_version_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root)
            (root / "app" / "build.gradle.kts").write_text(
                "android { defaultConfig { versionName = \"0.0.9\" } }\n", encoding="utf-8")
            result = gate.check_release(root)
            self.assertTrue(any("versionCode" in e for e in result.errors), result.errors)

    def test_cli_exit_codes_positive_and_negative(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root)
            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(gate.main(["--root", str(root)]), 0)
            self.assertIn("README release gate OK", out.getvalue())

            write_repo(root, zh_bullets="")
            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(gate.main(["--root", str(root)]), 1)
            self.assertIn("README release gate FAILED", err.getvalue())

    # Bilingual language pairing (P2).

    def test_chinese_readme_rejects_english_current_section_markers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            english = EN_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- Local knowledge base update")
            write_repo(root, zh=english)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "wrong-language heading" in e
                                for e in result.errors), result.errors)

    def test_english_readme_rejects_chinese_current_section_markers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            chinese = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 本地知识库更新")
            write_repo(root, en=chinese)
            result = gate.check_release(root)
            self.assertTrue(any("README.en.md" in e and "wrong-language heading" in e
                                for e in result.errors), result.errors)

    def test_swapped_language_readmes_fail_both_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            chinese = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 本地知识库更新")
            english = EN_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- Local knowledge base update")
            write_repo(root, zh=english, en=chinese)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "wrong-language" in e
                                for e in result.errors), result.errors)
            self.assertTrue(any("README.en.md" in e and "wrong-language" in e
                                for e in result.errors), result.errors)

    def test_wrong_language_version_declaration_fails_for_each_readme(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 本地知识库更新"
            ).replace("- **当前版本**：`0.0.9`（versionCode `38`）",
                      "- **Current version**: `0.0.9` (versionCode `38`)")
            en = EN_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- Local knowledge base update"
            ).replace("- **Current version**: `0.0.9` (versionCode `38`)",
                      "- **当前版本**：`0.0.9`（versionCode `38`）")
            write_repo(root, zh=zh, en=en)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "wrong-language current version declaration" in e
                                for e in result.errors), result.errors)
            self.assertTrue(any("README.en.md" in e and "wrong-language current version declaration" in e
                                for e in result.errors), result.errors)

    def test_wrong_language_changelog_heading_fails_for_each_readme(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 本地知识库更新"
            ).replace("### 本版变更", "### Changes in this release")
            en = EN_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- Local knowledge base update"
            ).replace("### Changes in this release", "### 本版变更")
            write_repo(root, zh=zh, en=en)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "wrong-language release notes heading" in e
                                for e in result.errors), result.errors)
            self.assertTrue(any("README.en.md" in e and "wrong-language release notes heading" in e
                                for e in result.errors), result.errors)

    def test_mixed_language_markers_in_same_readme_fail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            zh = ZH_README_TEMPLATE.format(
                version="0.0.9", code=38, bullets="- 本地知识库更新"
            ) + "\n## 📦 Current release\n\n- **Current version**: `0.0.9` (versionCode `38`)\n"
            write_repo(root, zh=zh)
            result = gate.check_release(root)
            self.assertTrue(any("README.md" in e and "wrong-language current-release heading" in e
                                for e in result.errors), result.errors)

    # Published versionCode baseline (P1).

    def test_baseline_allows_current_version_docs_and_same_tag_rerun(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.8", 37), ("0.0.9", 38)], current=("0.0.9", 38))
            result = gate.check_release(root, check_published_baseline=True)
            self.assertEqual(result.errors, [])

    def test_baseline_allows_new_version_increment_with_new_tag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.9", 38)], current=("0.1.0", 39), tag_current=True)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertEqual(result.errors, [])

    def test_baseline_allows_manual_release_before_tag_exists(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.9", 38)], current=("0.1.0", 39))
            result = gate.check_release(root, check_published_baseline=True)
            self.assertEqual(result.errors, [])

    def test_baseline_rejects_version_code_rollback(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.9", 38)], current=("0.1.0", 37), tag_current=True)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("rollback is not allowed" in e for e in result.errors),
                            result.errors)

    def test_baseline_rejects_version_code_reuse_for_new_version(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.9", 38)], current=("0.1.0", 38), tag_current=True)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("reuses versionCode 38" in e for e in result.errors),
                            result.errors)

    def test_baseline_rejects_existing_tag_version_code_mismatch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.8", 37), ("0.0.9", 38)])
            write_repo(root, version="0.0.9", code=39)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("existing release tag v0.0.9" in e and "versionCode 38" in e
                                for e in result.errors), result.errors)

    def test_baseline_rejects_missing_tags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [], current=("0.0.9", 38))
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("no trusted published release baseline tags" in e
                                for e in result.errors), result.errors)

    def test_baseline_rejects_non_git_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_repo(root)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("unable to list published release tags" in e
                                for e in result.errors), result.errors)

    def test_baseline_rejects_unreadable_tag_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_git(root)
            (root / "README.md").write_text("# Demo\n", encoding="utf-8")
            run_git(root, "add", "-A")
            run_git(root, "commit", "-q", "-m", "tag without gradle")
            run_git(root, "tag", "v0.0.9")
            write_repo(root, version="0.1.0", code=39)
            result = gate.check_release(root, check_published_baseline=True)
            self.assertTrue(any("published baseline tag v0.0.9 cannot be verified" in e
                                for e in result.errors), result.errors)

    def test_cli_published_baseline_flag_positive_and_negative(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            init_history(root, [("0.0.9", 38)], current=("0.1.0", 39))
            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(
                    gate.main(["--root", str(root), "--check-published-baseline"]), 0
                )
            self.assertIn("published release versionCode baseline verified", out.getvalue())

            write_repo(root, version="0.1.0", code=38)
            out = io.StringIO()
            err = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(
                    gate.main(["--root", str(root), "--check-published-baseline"]), 1
                )
            self.assertIn("README release gate FAILED", err.getvalue())
            self.assertIn("reuses versionCode 38", out.getvalue())


if __name__ == "__main__":
    unittest.main()
