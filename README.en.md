<div align="center">

# InterviewAssistant Android

**Your phone listens to the questions and drafts the answers — an Android interview assistant that captures meeting audio, transcribes questions, and generates editable suggested answers, all on the phone.**

</div>

## ⚡ Get a first result in three steps

1. **Install**: [Download the latest APK](https://github.com/tokayye/InterviewAssistantAndroid/releases/latest), install it on an Android 10+ phone, and open the app.
2. **Open the demo**: On **Prepare**, tap **Offline preview answer · No API call** in the **Live Interview Assist** card.
3. **See the result**: The app switches to **实时** (Live) and displays a sample answer with one conclusion and three talking points.

This route needs no API key, resume, or meeting pairing. It shows a fixed sample, not an AI-generated response, and makes no AI service call.

**Ready for a real interview session?** Import a resume, add a job description, and configure a text model and transcription mode. On-phone meeting capture needs Android 11+ and Wireless debugging pairing. Follow the [English tutorial](docs/USAGE.en.md); online AI requests may incur charges.

<div align="center">

![InterviewAssistant Android](docs/assets/banner.png)

[![Android CI](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/android.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/android.yml)
[![Release automation](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/release.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/release.yml)
[![Secret scan](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/secrets.yml/badge.svg)](https://github.com/tokayye/InterviewAssistantAndroid/actions/workflows/secrets.yml)
[![Release](https://img.shields.io/github/v/release/tokayye/InterviewAssistantAndroid?include_prereleases)](https://github.com/tokayye/InterviewAssistantAndroid/releases)
[![Downloads](https://img.shields.io/github/downloads/tokayye/InterviewAssistantAndroid/total)](https://github.com/tokayye/InterviewAssistantAndroid/releases)
[![Stars](https://img.shields.io/github/stars/tokayye/InterviewAssistantAndroid)](https://github.com/tokayye/InterviewAssistantAndroid)
[![License: MIT](https://img.shields.io/github/license/tokayye/InterviewAssistantAndroid)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.10-7F52FF?logo=kotlin&logoColor=white)

[📥 Download the APK](https://github.com/tokayye/InterviewAssistantAndroid/releases) · [📖 English tutorial](docs/USAGE.en.md) · [简体中文](README.md)

</div>

---

## 📦 Current release

- **Current version**: `0.0.9` (versionCode `38`)

### Changes in this release

- **Local knowledge base and built-in recommended question bank**: Multiple libraries can be created, renamed, enabled/disabled, and deleted; import text-layer PDF/DOCX/TXT/Markdown/JSON files, public GitHub repositories, and public web page text with source retention and local full-text/optional local semantic/hybrid retrieval. Multiple enabled libraries can be selected for the current session, and enabled libraries can be opted in as per-session defaults. A bundled MIT-licensed snapshot of [tokayye/interview-assistant-question-bank](https://github.com/tokayye/interview-assistant-question-bank) includes only formal `data/` question files and is not added to session retrieval by default. Manual "Check for updates" and conditional background refresh are supported; failures or validation errors keep the previous bank, and deleted libraries/documents are not restored automatically.
- **Defaults and start notice**: The seeded recommended bank is not automatically included in current-session retrieval. "Use in current session" applies only to this session; "Use by default in new sessions" applies only to new sessions using enabled defaults. Tapping "Start assist" shows a non-blocking notice listing the libraries actually participating (or explicitly that none are selected), reminding that matched snippets may be sent to the selected model.
- **Pause and stop history**: Pausing assistance stops transcription and answer updates while keeping the current session, questions, and history intact for later resumption. Stopping waits for capture-service confirmation before archiving the session to History; confirmation failure or timeout preserves content for retry.
- **Chinese answer fix**: In Chinese answer mode, short and full answers keep the Simplified Chinese format even when the question, prior turns, or reference material is in English, preserving only technical terms, acronyms, and product names verbatim.

---

## ✨ What it does

No more scrambling to note down questions mid-interview: the phone captures meeting playback audio → transcribes each question in real time → generates an editable suggested answer grounded in your resume and the job description, shown in a floating overlay you can read and tweak at any moment. Documents and the overlay are managed locally on the phone; speech recognition and AI answers use service credentials you configure yourself.

## 📱 Screen guide

- **Prepare** shows capture and transcription status. Start live assistance, open the offline demo, or choose **Mock Interview** to practice one question at a time; open **Local knowledge base** to manage multiple libraries, the built-in recommended bank, imports, and retrieval tests.
- **Live** shows transcribed questions and suggested answers. You can edit and resubmit a question or turn on the floating overlay. **Pause assistance** stops transcription and answer updates while keeping the current session; use **End capture & assistance** / **Stop assist** to finish it.
- **History** persists live and mock interview sessions on-device across restarts, with editable company/position/round metadata, full-text search, question-by-question review (strictly separating AI suggestions from your actual answers with manual supplement support), user-triggered whole-session AI review, opt-in timestamped/source-attributed transcript timelines, SAF exports (Markdown, paginated PDF, JSON), cross-device backup & idempotent restore, and retention/deletion/recording controls. A confirmed stop-assist action archives the live session here.

On **Prepare**, open **Session materials** for your resume, job description, and project files; choose text, vision, and transcription models in **Model config**; and manage session retrieval material in **Local knowledge base**. The practical walkthrough below covers the path from materials to archiving.

### Practical entry steps

1. **Set up materials and models**: Open **Prepare → Session materials**, import a resume, enter the job description, and optionally add project documents. Choose a text model and transcription mode in **Model config**. Previewing files, offline preview, and local retrieval need no API credentials.
2. **Prepare a local library (optional)**: Open **Prepare → Local knowledge base**. After the first install or upgrade you will see the bundled **Built-in recommended question bank** (the [open-source repository](https://github.com/tokayye/interview-assistant-question-bank), MIT License), which is not selected for session retrieval by default. Create or select an enabled library, import local files, a public GitHub repository, or public web page text as needed, and verify it with **Test retrieval**.
3. **Choose session scope**: In a library card tap **Use in current session**; multiple enabled libraries can be selected. Only enabled libraries selected for this session participate in retrieval. Optionally tap **Use by default in new sessions**; multiple enabled libraries can be enabled as defaults, and the setting affects new sessions only without changing the current session.
4. **Update or delete the recommended bank**: Tap **Check for updates** on the recommended bank card to refresh manually; the app also checks automatically on the first foreground of each local day when conditions allow. Update failures, validation failures, or save failures preserve the previous bank. Deleted libraries or documents are not restored by later updates; after deleting the whole library only a manual **Re-import built-in recommended bank** brings it back.
5. **Start and finish**: When ready, tap **Start assist**. The start notice names the libraries actually participating (or explicitly says retrieval is off when none are selected) and reminds you that matched snippets may be sent to the selected model. Review, edit, or manually submit questions on **Live**. Tap **Pause assistance** to resume later; to finish completely, tap **End capture & assistance** / **Stop assist** and wait for capture-service confirmation before the session is archived to **History**; failures or timeouts can be retried.
6. **Review afterwards**: In **History**, review each session question by question, supplement your actual answers, search, export, or back up across devices. Whole-session AI review runs only when you tap it manually.

## 🚀 Highlights

- 🎧 **Capture meeting audio on the phone:** Android 11+ can pair through built-in Wireless ADB and start capture on the phone, without a PC ADB bridge or Shizuku. Shizuku is an explicit fallback. Core app features remain available on Android 10.
- 🎛️ **Meeting capture is separate from online processing:** “Capture meeting audio only” checks phone playback capture without starting a transcription provider. “Start assistance” starts the selected transcription and answer flow.
- 📝 **Voice Engine 2.0 (offline & online ASR + semantic detection + personal read-aloud calibration):** Choose on-device SenseVoice, Doubao streaming transcription, or DeepSeek audio recognition. Includes mixed Chinese-English technical hotword correction, local dynamic candidate extraction from resume/JD/project materials (pending explicit user confirmation), conservative context-bounded post-ASR correction (preserving low-confidence text and guarding names, ordinary English, acronyms, and code while always keeping raw transcripts inspectable), smart fragment merging with timeout, semantic question detection with anti-false-trigger guards, short follow-up context inheritance (“Why?”, “How is that implemented?”), and zero-extra-cost Chinese meaning for English questions piggybacked on the first line of the existing answer request (preserving the original English question). Technical Vocabulary also includes lightweight personal read-aloud calibration reusing only local offline SenseVoice ASR after explicit mic permission (zero network/paid APIs, zero saved recordings, not model training and not guaranteed for other speakers, isolated from live Q&A and voiceprints), extracting reliable Chinese-anchored differences into the editable/deletable local vocabulary only after per-item user confirmation.
- 🎙️ **Optional on-device voiceprint & local ASR model management:** Optionally authorize and enroll or one-tap clear your voiceprint locally using compact numeric acoustic features only (zero upload of audio or voiceprints, zero persistent raw recordings) to classify Self / Other / Uncertain in mixed audio while ensuring Uncertain speech never drops questions. Local ASR supports switching between the default SenseVoice INT8 weights and manually SAF-imported official FP32 `model.onnx` weights reusing verified `tokens.txt` (verified locally by exact byte size, SHA-256, and runtime load check with automatic fallback to INT8 on error; no untrusted auto-downloads).
- 🗂️ **Interview History & Post-Interview Review (HIS-01–10):** Persists live and mock sessions per session in app-private no-backup storage across restarts, with editable company, position, and round metadata. Transcript timeline storage is opt-in (off by default) and records timestamps, ASR source, and speaker only after explicit authorization. Question-by-question review strictly separates **AI Suggested Answers** from **My Actual Answers** (supporting manual entry/supplement); user-triggered whole-session AI reviews use your configured text model and forbid inferring delivery when candidate answer evidence is absent. Includes full-text search across all history, SAF export to full Markdown, paginated CJK/English PDF, and JSON, cross-device plaintext backup with privacy warning, size/format/checksum validation, and failure-safe idempotent merge, plus confirmed single-session delete, retention periods, recording-off enforcement, and async anti-revival guards. Pausing assistance does not end or clear the current session; stopping waits for capture-service confirmation before archiving the live session and rejects stale callbacks, while history load failures preserve data for retry.
- 🗣️ **Answers intended for speaking:** Ordinary questions request one conclusion and three short bullet points — ready to say out loud. Explicit coding exercises retain approach, steps, fenced code, and complexity sections. In Chinese answer mode, both short and full answers stay in Simplified Chinese even when the question, prior turns, or reference material is English, preserving only technical terms, acronyms, and product names verbatim.
- 📂 **Interview materials:** Import text-based PDF, DOCX, TXT, or Markdown resumes and project documents, enter the job description, and switch between Chinese and English answer languages. Project excerpts are retrieved locally before being supplied as context to an answer.
- 🪟 **Floating answers:** Drag, collapse, and scroll the overlay; adjust its size and background opacity; and enable automatic height. Android overlay permission is required the first time. Expanded overlays show a persistent compact live-transcript row (partial/final and latest other-party speech while ignored, answering, or after failure; tap to expand/collapse) and a local-mic status/on-off entry at the bottom (unauthorized by default, foreground-only, showing concrete permission/model/conflict/mute/route-change reasons with the immediate-answer fallback).
- 🔁 **Answer reliability:** Recoverable network interruptions, timeouts, 429 and 5xx retry automatically at most twice with backoff and Retry-After; cancellation, topic changes, pause and permanent errors never retry. Partial answers stay visible during retries and are replaced rather than duplicated when new tokens arrive; failures keep received text, and diagnostics use content-free classes. Spoken technical terms normalize JUC/J U C without touching true/Jack, and spoken self-introduction requests enter the normal answer flow.
- 🧠 **Bring your own providers:** Doubao Ark, DeepSeek (defaults to `deepseek-flash`), Qwen, OpenAI, Claude, Gemini, or your own OpenAI-compatible providers. Transcription and text answers are configured separately; Android Keystore protects credentials stored on the device.
- 📚 **Local knowledge base and built-in recommended question bank:** Manage multiple libraries with add/rename/enable/disable/delete; import text-layer PDF, DOCX, TXT, Markdown, and JSON files, public GitHub repositories (`https://github.com/owner/repo`), and public web page text, retaining source, path, license, commit, and content hash for source details. Retrieval uses only enabled libraries selected for this session, with local full-text, optional local semantic search, and hybrid deduplicated ranking; timeouts or retrieval failures fall back to other local material. The bundled snapshot of the MIT-licensed [tokayye/interview-assistant-question-bank](https://github.com/tokayye/interview-assistant-question-bank) includes only formal `data/` question files, is seeded on first install/upgrade, and is not added to session retrieval by default. Automatic refresh runs only when the recommended bank is seeded and still present, on the first foreground of each local calendar day; an unchanged commit skips content downloads, while manual **Check for updates** bypasses the daily marker. Updates verify the commit, tree, blob hashes, sizes, MIT license, and formal question files; failures, invalid content, limits, or save failures keep the previous bank. Deleting the recommended library cancels in-flight updates and records a deletion decision, and deleted libraries/documents are never resurrected by later updates. Local knowledge base and the **Remote question library** are separate features.
- 📚 **Optional remote question library (RAG):** Unlike the built-in recommended bank, this is a separate endpoint you enter under **Settings → Remote question library** and explicitly enable. It is off by default, with no endpoint in the default build. HTTP and HTTPS are supported (HTTPS is recommended; HTTP sends the current question unencrypted and should be used only on a trusted network), using `/api/ask` and `/health` under the configured root URL. Retrieval sends only the current question (up to 800 characters), never resumes, job descriptions, project documents, conversation history, or credentials. Regular answer generation waits at most two seconds; the Prepare page offers an explicit cancellable question-bank preparation that can wait up to 120 seconds. Failures distinguish connectivity, HTTP, malformed-response, and timeout cases, and valid hits are reused only within the matching session and configuration.
- 👀 **Offline preview:** Show a built-in sample answer without calling a cloud API, so you can learn the interface first.

## 📥 Download and verify

Get the formal `v0.0.9` release files from [GitHub Releases](https://github.com/tokayye/InterviewAssistantAndroid/releases/tag/v0.0.9):

- **Standard APK**: `InterviewAssistantAndroid-0.0.9.apk`. Includes transcription and answer capabilities; when using local offline transcription you can download the official SenseVoice model on demand in the app (network required; 163,002,883 bytes download, about 400 MiB free space), import it manually, or switch to online transcription.
- **Offline full APK**: `InterviewAssistantAndroid-0.0.9-offline.apk`. Bundles the pinned, verified offline SenseVoice model; first launch verifies and installs it from the package (about 245 MiB free space; works without network, larger file).
- **Verification and license files**: `SHA256SUMS.txt`, `build-info.txt`, `third-party-licenses.zip`, and `THIRD_PARTY_NOTICES.md`.

After downloading, verify the selected APK against `SHA256SUMS.txt` (for example `sha256sum -c SHA256SUMS.txt`) or compare it with the asset digest shown on the GitHub Release page. `build-info.txt` records the source commit, version name, version code, signing mode, and signing-certificate SHA-256 fingerprint.

Formal releases and prereleases are both signed with the long-lived Android Debug certificate (the same stable test signing key); this is not a Google Play release signature. An in-place update requires the same signing certificate as the installed app and a higher `versionCode` than the installed build. If Android reports a signature mismatch or ineligibility, back up your data and check the signature and version code first; do not uninstall or clear data to work around a version problem.

`v0.0.9` is the current formal release with `versionCode` 38 and supports in-place upgrades over `v0.0.8` (code 37) and earlier builds with the same signing certificate. Android determines in-place upgrades by strictly increasing `versionCode` and matching signing certificate; actual release assets, digests, and build metadata are authoritative on GitHub Releases.

## ⚙️ Configure a real interview session

1. Install and open the app on your Android phone. For built-in capture on Android 11+, enable **Wireless debugging** in Developer options and allow app notifications. Follow the [usage tutorial](docs/USAGE.en.md#1-set-up-phone-audio-capture) to pair with Android.
2. Open **Prepare → Session materials**, import a resume, enter the job description for this interview, and optionally import project documents. Previewing files, entering materials, local project retrieval, and offline preview do not require API credentials.
3. In **Model config**, use the model picker to search Doubao Ark, DeepSeek, Qwen, OpenAI, Claude, Gemini, or your own OpenAI-compatible providers. Interview answers, resume summaries, and project summaries use the selected text provider. Transcription has a separate provider choice and credentials. Android Keystore protects credentials stored on the device.
4. Choose Mandarin or English under **Answer language & HTTPS meeting link**. In **Meeting capture & connection diagnostics**, tap **Capture meeting audio only** to check capture first. Return to **Prepare** and tap **Start assist** when you want live transcription and answers. Online requests may incur provider charges.
5. Review questions and answers on **Live**. Expand the manual input area to edit or submit a question. To view answers above other apps, grant overlay permission and enable the overlay. Tap **Pause assistance** to stop transcription and answer updates while keeping the current session, questions, and history for later resumption. To finish completely, tap **End capture & assistance** / **Stop assist** and wait for capture-service confirmation before the session is archived to **History**; if confirmation fails or times out, content is preserved and can be retried as prompted.
6. The foreground capture service keeps an active assistance session running when you switch apps or rotate the screen. If an answer is interrupted, **Live** keeps the text already received and shows the reason. Transcription continues and queues new questions. Tap **重试本题** (Retry this question) or submit another question manually.

> ⚠️ DeepSeek transcription uses the `/v1/tools/asr` endpoint and the separately saved DeepSeek key. Access to a chat model does not necessarily include access to that speech endpoint. Confirm your account supports it, or configure Doubao transcription. Refresh the model directory explicitly in **Model config**. If a compatible service does not expose a model-list endpoint, enter the model ID manually. The selected text provider receives the resume, job description, question, project material, and conversation context needed for each operation; review its data handling policy before use.

The full [English usage tutorial](docs/USAGE.en.md) covers first-time pairing, manual port fallback, the Shizuku fallback, and troubleshooting.

## 🛠️ Tech stack

| Component | Details |
| --- | --- |
| Language / UI | Kotlin 2.1.10 · Jetpack Compose (Material 3) |
| Networking | OkHttp |
| On-device capture | Built-in Wireless ADB pairing with automatic reconnect (SPAKE2), Shizuku fallback |
| System requirements | Android 10 (API 29)+; in-app Wireless ADB requires Android 11 (API 30)+ |
| Build | JDK 21 · Android SDK Platform 35 · Build Tools 35.0.0 |

## 🔨 Build from source

Get the source first:

```sh
git clone https://github.com/tokayye/InterviewAssistantAndroid.git
cd InterviewAssistantAndroid
```

Windows PowerShell:

```powershell
& "$PWD\gradlew.bat" :app:assembleDebug
```

macOS / Linux:

```sh
bash ./gradlew :app:assembleDebug
```

The first Gradle build downloads dependencies; offline builds work only after the dependencies have been cached. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Developers can install it with Android Studio or, on a computer configured with Android Platform Tools and an authorized debugging connection, run `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Routine phone pairing, capture, and use do not require a computer connection. See [CONTRIBUTING.md](CONTRIBUTING.md) for build and contribution guidance.

## 🤖 Continuous integration and releases

### PR test builds

Every pull request automatically runs the offline bilingual README release gate, unit tests, lint, and a Debug APK build:

- The offline gate uses `versionName`/`versionCode` from `app/build.gradle.kts` as the source of truth and strictly checks `README.md` with the Chinese current-release heading/declaration/`本版变更` heading and `README.en.md` with the matching English headings/declaration; both READMEs' version codes must match Gradle and release notes must not be empty or placeholders. Missing, stale, swapped, or mixed-language headings/declarations fail the check.

- Open the PR → **Checks** → **Android CI** → **Artifacts**, and download `InterviewAssistantAndroid-<versionName>-<short-sha>` (contains the renamed APK, `build-info.txt`, and `SHA256SUMS.txt`).
- Artifacts are kept for **14 days**; after expiry, re-run the build.
- `build-info.txt` records the source commit, version, signing mode, APK SHA-256, and signing-certificate fingerprint, so you can confirm the build uses the same signature as the app installed on the phone.
- If the repository has no signing secrets configured, the PR build uses a temporary debug key generated on the runner and **cannot be installed over** the existing app (signature mismatch). Only builds signed with the stable key support overlay installs.

### Publishing a version with a tag

1. Bump `versionName` (for example `0.2.0-beta.3`) and `versionCode` (+1 per release) in `app/build.gradle.kts` and **update `README.md` and `README.en.md` according to the release checklist below in the same commit**, then merge to main.
2. Create and push the tag: `git tag v<versionName>`, for example `git tag v0.2.0-beta.3`, then `git push origin v0.2.0-beta.3`.
3. GitHub Actions runs the offline bilingual README gate and published `versionCode` baseline check in `validate` with full tag history, verifies the tag matches the Gradle version, builds the APK from that exact commit, and creates a release (a prerelease when the version carries a suffix such as `-beta`, a formal release otherwise) with the versioned APK, `-offline.apk`, `SHA256SUMS.txt`, `third-party-licenses.zip`, `THIRD_PARTY_NOTICES.md`, and `build-info.txt`.
4. The release and the phone install use the **same APK**: the release pipeline builds once and publishes that exact artifact.

Version rules:

- The tag must equal `v` + `versionName` (for example `v0.2.0-beta.3`); a mismatch fails the workflow and no release is created.
- A version with a suffix such as `-beta` or `-rc` is published as a prerelease; a version without a suffix (for example `0.0.1`) is published as a formal release.
- If a release already exists for the tag, the workflow refuses to overwrite it; do not delete an existing release to republish the same tag.
- `versionCode` must be strictly higher than the published baseline for every release, or Android may refuse the overlay install; the Release preflight reads full Git tag history and rejects rollback or reuse, failing closed if tags are unavailable or unverifiable.

### Release checklist (sync both READMEs for every version update)

Whenever `versionName` / `versionCode` is bumped, `README.md` and `README.en.md` must be updated in the same commit; otherwise both PR checks and the Release preflight fail:

1. Confirm the real `versionName` and `versionCode` in `app/build.gradle.kts`; do not infer the release version from old documentation.
2. Update the current-release block in both READMEs: `README.md` may use only the Chinese heading `## 📦 当前版本`, declaration `当前版本`, and release-notes heading `### 本版变更`; `README.en.md` may use only the English heading `## 📦 Current release`, declaration `Current version`, and release-notes heading `### Changes in this release`. Do not swap or mix them. The declared version and `versionCode` must match Gradle exactly; the release notes must contain at least one real change for this release, never empty or placeholder text.
3. Also review download asset names, upgrade-from versions, verification scope, and privacy/network boundaries in both READMEs and keep Chinese and English consistent. Only the current-release block is enforced; historical version notes or history sections elsewhere are allowed.
4. Run the offline checks locally (on Windows use `py -3` instead of `python3`):

   ```sh
   python3 tools/check_readme_release.py
   python3 -m unittest discover -s tools/tests -p "test_*.py"
   ```

5. Android CI runs the offline bilingual README gate. The Release workflow `validate` job runs the same gate plus `--check-published-baseline` before tag creation, build, or publication: it uses the repository's `v*` release tags and their `app/build.gradle.kts` version codes as the trusted baseline (including `v0.0.9` / `versionCode 38`). A new `versionName` must use a strictly higher `versionCode` than the highest published baseline; reusing or lowering the code, an existing same-version tag whose code differs from current source, or missing/unparseable baseline tags fail closed. Current-release documentation commits and legitimate same-tag reruns with the same published code remain allowed. The gate uses no network and does not change signing, Secrets, or workflow permissions.

### Signing setup (maintainer)

The test build installed on the phone is signed with a long-lived Android Debug certificate, SHA-256 fingerprint `FD:4A:E7:F9:76:1B:0E:8D:09:CC:95:E0:9E:21:C4:7C:E3:2F:00:55:CC:D3:19:E9:07:8D:37:ED:F5:63:63:11` (valid 2026-07-16 to 2056-07-08). For CI to produce overlay-installable builds, it must sign with the **same keystore**. Configure these secrets under **Settings → Secrets and variables → Actions**:

| Secret | Contents |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64 encoding of that keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias |
| `ANDROID_KEY_PASSWORD` | Key password |

The default credentials for a local debug keystore are `android` / `androiddebugkey` / `android`; verify your keystore actually uses them. Check the fingerprint first (Windows PowerShell, with `keytool` available):

```powershell
keytool -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android
```

The SHA-256 fingerprint must match the one above; if it does not, that keystore did not sign the app on the phone — do not use it for the secrets. Base64-encode it with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.android\debug.keystore"))
```

### Known limitations

- Formal releases and prereleases are signed with the long-lived Android Debug certificate (stable test signing key), not Google Play release signing. Switching to a new release key later would require uninstalling and reinstalling (losing app data), so do not change the signing key lightly.
- Without signing secrets, the release workflow fails outright and **never** publishes a temporarily signed APK.
- Pull requests from external forks receive no signing or release secrets; their builds use a temporary debug signature.
- The release pipeline can only be fully verified with a real tag; do not create version tags or republish just for testing.

## ✅ Verification scope

The earlier built-in Wireless ADB beta was exercised on a Redmi K50 Ultra running Android 13 and MIUI 14: uncached discovery, cached reconnection, discovery fallback after the system port changed, and capture-only startup and process cleanup were verified. The user previously confirmed stopping and restarting capture after unplugging USB; that unplugged scenario was not repeated separately on v0.0.9. No paid transcription or answer service was started during those checks.

Other phones, Android versions, meeting apps, device reboot, Wi-Fi address changes, extended English transcription, and the end-to-end paid AI flow do not have broad verification results. Wireless debugging must be enabled and confirmed by the user in Android settings; vendor background restrictions may interrupt services. Try **Capture only** on your device first.

The earlier v0.0.8 wrap-up changes (bounded answer retry and partial-answer retention, overlay live-transcript/mic-status rows, JUC and self-introduction recognition, local-mic foreground restriction and input-route safe stop) were verified only by offline compilation, full JVM unit tests, and a local build. Real-device wired/Bluetooth/USB input-route switching, vendor-specific foreground/background behavior, real paid-provider retry/Retry-After behavior, and on-device recording or privacy data-upload tests were not verified.

The v0.0.9 wrap-up changes (local knowledge base and built-in recommended question bank, recommended-bank updates and delete anti-revival, session multi-select/defaults/start-assist notice, pause and stop-assist history archiving, and the Chinese answer format fix) passed offline compilation, full JVM unit tests, and a local build, and completed formal-release build, signing, and Release asset verification through the release workflow. Real-device verification was not performed for recommended-bank online update failures/rate limits/large repositories, stop-confirmation timeout retries, real paid-provider answers, or actual generated Chinese answers, and no on-device recording or privacy data-upload tests were run. Release results are authoritative on GitHub Actions and GitHub Releases. Actual released code defines the scope of this release; KB-12 is not included.

## 🔒 Privacy and costs

Resumes, job descriptions, project documents, local-knowledge documents, and service settings are stored in Android app-private storage. Resume, job description, project, and knowledge-base text are not additionally encrypted by the app. API credentials are protected with Android Keystore. Local technical vocabulary extraction, post-ASR context correction, optional voiceprint verification, and local SenseVoice (INT8/FP32) inference run entirely on-device without uploading audio or voiceprint profiles and without persisting raw recordings. Chinese meanings for English questions reuse the existing single answer request with no extra translation service. Answer requests may include the selected resume context, job description, current question, locally retrieved project excerpts, local-knowledge matched snippets, and recent interview context. Explicit resume or project summaries also send the corresponding document text. Online transcription audio is sent only to the explicitly selected provider. Capture, local-file import, local project and local-knowledge retrieval, and offline preview do not call cloud services; importing a public GitHub repository or public web page only accesses the public URL you enter.

**Network boundaries for the local knowledge base and recommended bank**: Local file import, chunking, full-text retrieval, and optional local semantic retrieval in the local knowledge base run on-device; documents are never uploaded silently, and only enabled libraries selected for this session participate. Only when you explicitly choose **Import public GitHub repository** or **Import public web page text** does the app fetch content from the public URL you entered and store it on-device. Remote content sync is not available yet and never uploads local documents as a fallback. When local material is cited for an answer, matched snippets, source names/paths, and URLs are sent as reference to the currently selected text model; no OCR is used. The built-in recommended-bank snapshot is bundled offline. Only when the recommended bank is seeded and not deleted does the app contact GitHub public API/raw content on the first foreground of each local calendar day or when you manually tap **Check for updates**, reading and verifying the pinned commit, tree, blob hashes, file sizes, MIT license, and formal `data/` question files; this check sends no resume, job description, question, history, or credentials, and a failure keeps the previous bank. Deleting the recommended bank cancels in-flight updates and records a deletion decision; deleted libraries or documents are not restored by later updates. The **remote question library** is independent from the built-in recommended bank: only after you enter and enable it does the app send the current question (up to 800 characters) to the configured `/api/ask` endpoint; `/health` is only for connection checks. It receives no resumes, job descriptions, project documents, conversation history, or credentials.

Provider privacy terms, retention, and fees are determined by each provider. Process only meeting audio and personal information you are authorized to use. Before starting online assistance, ensure participants are informed and follow applicable rules. See [PRIVACY.md](PRIVACY.md).

Read the [security guidance](SECURITY.md) before contributing or filing an issue, and keep real credentials, resumes, and meeting recordings private.

## 🙏 Project lineage and thanks

This independently maintained Android project builds on the source and interview-assistance capabilities of [pennyzhaozhao/AI-interview-Assistant](https://github.com/pennyzhaozhao/AI-interview-Assistant). This repository adds and maintains the Kotlin/Compose phone UI, on-device Wireless ADB pairing and automatic reconnect, playback capture, document import, and floating overlay. It is not an official Android distribution from upstream. The original copyright and MIT license text are retained in [LICENSE](LICENSE); dependencies are documented in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## ⭐ Star History

<div align="center">

[![Star History Chart](https://api.star-history.com/svg?repos=tokayye/InterviewAssistantAndroid&type=Date)](https://star-history.com/#tokayye/InterviewAssistantAndroid&Date)

**If you find this useful, leave a Star ⭐ — every Star helps more people preparing for interviews discover this project.**

</div>

## 📄 License

This project carries forward the MIT license and copyright attribution from upstream [AI-interview-Assistant](https://github.com/pennyzhaozhao/AI-interview-Assistant); see [LICENSE](LICENSE). Dependencies and bundled components have their own licenses. In particular, review the LGPL distribution requirements for the SPAKE2 component before redistributing, along with [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and the license texts in `licenses/`. This repository does not provide a hosted AI service or cloud credentials.
