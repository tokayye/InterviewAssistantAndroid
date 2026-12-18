# Contributing

Contributions are welcome. Keep changes focused, preserve upstream attribution and third-party licenses, and do not add private resumes, meeting recordings, credentials, device identifiers, local paths, generated builds, or APKs.

## Build and verify

Use JDK 21 and Android SDK Platform 35 with Build Tools 35.0.0. The first build downloads Gradle dependencies. To build the debug APK, run on Windows:

```powershell
& "$PWD\gradlew.bat" :app:assembleDebug
```

On macOS/Linux use `bash ./gradlew :app:assembleDebug`. No provider credentials are required to build. Remote question retrieval is optional; its URL can be entered in app settings. HTTP is unencrypted and should be used only on a trusted network. Keep local endpoint configuration private.

Please describe the behavior changed and the verification run in your pull request. Do not contribute API keys, `.env` files, local configuration, resumes, meeting audio, transcripts, logs containing personal information, signing keys, generated builds, or APKs. Preserve upstream attribution and third-party license requirements described in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Pull-request builds and version releases are described in the “Continuous integration and releases” section of [README.md](README.md) and [README.en.md](README.en.md). A pull request produces a downloadable test APK; a version is published by pushing a `v<versionName>` tag, which must match `versionName` in `app/build.gradle.kts`.

Whenever you change `versionName` or `versionCode`, update the current-release block in both `README.md` and `README.en.md` in the same commit and run the offline release gate before opening a PR:

```sh
python3 tools/check_readme_release.py
python3 -m unittest discover -s tools/tests -p "test_*.py"
```

`README.md` must use only the Chinese current-release heading, version declaration, and `本版变更` heading; `README.en.md` must use only the English equivalents (`Current release`, `Current version`, `Changes in this release`). Swapping or mixing languages fails the gate.

The offline gate runs in Android CI and validates Gradle's `versionName`/`versionCode` against both READMEs, rejecting missing, stale, wrong-language, empty, or placeholder content while allowing historical version notes elsewhere. The Release workflow `validate` job additionally runs `python3 tools/check_readme_release.py --check-published-baseline` with full Git history and tags (`fetch-depth: 0`) before resolving the tag, building, or publishing. It compares against trusted `v*` release tags and their `app/build.gradle.kts` version codes (including `v0.0.9` / `versionCode 38`), rejects lower or reused `versionCode` for a new version and mismatched existing tags, and fails closed when baseline tags are missing or unreadable. Current-release documentation commits and legitimate same-tag reruns with the matching published code remain allowed. You can run the baseline check locally in a full clone with `--check-published-baseline`.
