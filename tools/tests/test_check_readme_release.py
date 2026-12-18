"""Positive and negative tests for the offline bilingual README release gate."""

from __future__ import annotations

import importlib.util
import io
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


if __name__ == "__main__":
    unittest.main()
