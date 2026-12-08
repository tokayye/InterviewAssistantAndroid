# Mock Interview UI Contract & Screen Architecture

This document describes the pure UI layer implemented on branch `feature/mock-interview-ui` for cherry-pick integration with the business core on `feature/mock-interview`.

## Scope & Files Added

- `app/src/main/java/com/interviewassistant/android/MockInterviewUiContract.kt`
- `app/src/main/java/com/interviewassistant/android/MockInterviewScreen.kt`
- `app/src/main/res/values/strings_mock_interview.xml` (English)
- `app/src/main/res/values-zh-rCN/strings_mock_interview.xml` (Simplified Chinese)
- `app/src/test/java/com/interviewassistant/android/MockInterviewUiContractTest.kt`
- `docs/MOCK_INTERVIEW_UI_CONTRACT.md`

No existing app files (`MainActivity.kt`, global `strings.xml`, Gradle build files, AI clients, or capture services) were modified on this branch.

## Zero-Conflict Compatibility with `MockInterviewCore.kt`

Both branches live in `package com.interviewassistant.android`. Every UI-layer type is prefixed (`MockInterviewUi*`, `MockInterviewAction`, `MockInterviewMaterialOption`, `MockInterviewRecording*`, `MockInterviewHistorySummary`) so cherry-picking onto `feature/mock-interview` introduces zero class/enum redeclaration conflicts with `MockInterviewCore.kt`.

| Business Core (`MockInterviewCore.kt`) | UI Contract (`MockInterviewUiContract.kt`) | Mapping Notes |
| --- | --- | --- |
| `MockInterviewStage` | `MockInterviewUiStage` | Identical enum names (`SETUP`, `GENERATING`, `ANSWERING`, `EVALUATING`, `REPORT`); map via `MockInterviewUiStage.valueOf(session.stage.name)` |
| `MockInterviewSettings` | `MockInterviewUiSettings` | Exact `questionCount` (`5`/`10`/`20`) and `language` (`"zh-CN"`/`"en"`); adds metadata-only `availableResumes`/`availableProjects` and `textProviderReady`/`localAsrModelReady` flags |
| `MockInterviewQuestion` | `MockInterviewUiQuestion` | Map `category` via `MockInterviewQuestionCategory.fromWireValue(question.category)` |
| `MockInterviewSession.answers` | `MockInterviewUiState.answerDrafts` | Direct `Map<String, String>` keyed by `questionId` |
| `MockInterviewAnswerReport` | `MockInterviewUiAnswerReport` | 1:1 fields (`questionId`, `score`, `feedback`, `suggestedAnswer`) |
| `MockInterviewReport` | `MockInterviewUiReport` | 1:1 fields plus `isValidated`; if `null` or unvalidated, UI displays missing-report recovery and never fabricates a default score |
| `MockInterviewSessionStore.load()` | `MockInterviewUiState.history` | List of `MockInterviewHistorySummary` (`overallScore` nullable; no resume/project body or credentials) |

## Entry Composable & Action Flow

```kotlin
@Composable
internal fun MockInterviewScreen(
    state: MockInterviewUiState,
    onAction: (MockInterviewAction) -> Unit,
    modifier: Modifier = Modifier,
)
```

All side effects are delegated through `MockInterviewAction`:
- **Setup**: `UpdateRole`, `SelectQuestionCount`, `SelectInterviewLanguage`, `UpdateJobDescription`, `SelectResume`, `ToggleProject`, `RequestImportResume`, `RequestImportProject`, `RequestImportJdFromScreenshots`, `OpenProviderSettings`, `RequestGenerateQuestions`.
- **In-flight cancellation**: `CancelActiveRequest`.
- **Answering & local microphone**: `SelectQuestion`, `PreviousQuestion`, `NextQuestion`, `UpdateAnswerDraft`, `ConfirmCurrentAnswer`, `AppendTranscriptToDraft`, `ClearTranscriptPreview`, `StartRecording`, `StopRecording`, `RequestEvaluateAnswers`, `ReturnToSetup`.
- **Report**: `ReturnToAnswering`, `RequestReEvaluate`, `CopySuggestedAnswer`, `StartNewSession`.
- **History**: `SelectTab`, `ResumeHistorySession`, `DeleteHistorySession`.
- **Errors & Notices**: `RetryError(retryAction)`, `DismissError`, `DismissNotice`.

### Host Integration Notes
- **Online request disclosure**: The UI explicitly discloses online requests before Generate and Evaluate (including an evaluation confirmation dialog showing answered/unanswered counts). The business layer should not trigger AI calls until `RequestGenerateQuestions`, `RequestEvaluateAnswers`, `RequestReEvaluate`, or explicit `RetryError` is received.
- **Duplicate submit protection**: Set `isSubmitting = true` immediately when starting an async call; buttons disable automatically until the call finishes or is cancelled.
- **Meeting capture exclusion**: Set `isMeetingCaptureActive = true` while formal meeting capture is running; the UI disables mock microphone start and explains the exclusion.
- **No fabricated scores**: When evaluation fails, times out, or produces invalid JSON, keep `report = null`, preserve `answerDrafts`, and populate `error` with `retryAction = MockInterviewRetryAction.EVALUATE_ANSWERS`.

## Accessibility, Scrolling, Long Answers & Keyboard Handling

- Uses `safeDrawingPadding().imePadding()` matching `MainActivity.kt` so multiline inputs remain visible above the soft keyboard.
- Main content is vertically scrollable (`verticalScroll`) and the question index strip is horizontally scrollable (`horizontalScroll`), handling 5/10/20 questions and long multi-paragraph drafts or feedback cleanly.
- Clears keyboard focus (`LocalFocusManager.current.clearFocus()`) on navigation, question switching, recording start, and confirmation actions.
- Uses `LiveRegionMode.Polite` on error banners, notices, recording status, and progress status; `heading()` semantics on section titles; explicit `contentDescription` on progress bars, audio level meter, and question state chips so color is never the sole indicator.
- All interactive controls enforce >= 44-48dp touch targets and high contrast in both light and dark themes.
- Uses zero emoji icons and zero external icon/tooling dependencies (all icons are crisp Compose `Canvas` vectors).

## Interactive Synthetic Preview

`MockInterviewInteractivePreview` and `MockInterviewPreviewFixtures` (in `MockInterviewScreen.kt`) provide a self-contained interactive state switcher covering Setup, Generating, Answering (with recording & partial transcript), Evaluating, Report, Error/Retry (null report, no fabricated score), and History.

- Every fixture sets `isOfflineSyntheticPreview = true`, rendering a prominent offline synthetic preview banner so it can never be mistaken for live integrated business data.
- `@Preview` annotations are intentionally omitted because `androidx.compose.ui:ui-tooling-preview` is not declared in `app/build.gradle.kts` and Gradle dependencies are out of scope for this UI branch.

## Verification Status

UI source files, resources, unit tests, and docs were authored and statically reviewed in this headless run. Local `git` commands and Gradle compilation/unit-test execution were **not** run in this session per tool restrictions and must be executed during management/OpenCode integration and audit.
