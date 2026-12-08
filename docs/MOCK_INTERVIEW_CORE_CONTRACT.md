# Mock interview business core contract

This contract describes the business layer while the separate screen implementation is blocked. It does not define screen layout or write the UI worktree's contract files.

## Domain state

- `MockInterviewSettings`: role, 5/10/20 question count, `zh-CN`/`en` interview language, job description, and selected resume/project IDs.
- `MockInterviewSession`: independent session ID, `SETUP`/`GENERATING`/`ANSWERING`/`EVALUATING`/`REPORT` stage, generated questions, per-question answer drafts, optional validated report, and update time.
- `MockInterviewQuestion`, `MockInterviewAnswerReport`, and `MockInterviewReport`: UI-safe DTOs. Question categories use `behavioral`, `technical`, `situational`, or `general`, matching the UI category contract. No credential or source-document body is included in session history.
- `MockInterviewSessionStore` uses the app-private `mock_interview_sessions_v1` preference and schema version 1; it does not access meeting transcript history. A saved session retains its role/JD settings and answer drafts, plus selected resume/project IDs, but does not copy resume/project bodies or credentials into session history.

## Operations for a screen or view model

1. Construct settings and session state; resolve the most recently imported resume, selected projects, and editable job description with `mockInterviewContext`.
2. On an explicit Generate action, call `MockInterviewAi.generate`. It uses the currently selected configured text provider and returns a cancellable OkHttp `Call`. A missing provider produces a clear configuration error.
3. Persist every answer draft with `withAnswerDraft` and save the session. For a transcription action, request microphone permission, ensure formal meeting capture is idle, then use `MockInterviewMicrophone`; microphone PCM is forwarded to the existing local SenseVoice decoder and its session-local transcript store.
4. On an explicit Evaluate action, call `MockInterviewAi.evaluate`. Only a complete response matching the score schema is returned as a report. Keep the existing session and drafts when the call fails or is cancelled; retry explicitly.
5. Save the validated report and move the session to `REPORT`. Restore sessions from `MockInterviewSessionStore.load` after process recreation.

## Provider and data handling

The AI client reuses the selected provider's existing OpenAI-compatible, Anthropic Messages, or Gemini protocol. Mock interview requests use a dedicated 8,000-token output budget and 180-second timeout. No request is made until Generate or Evaluate is called. Resume, project, and JD content is bounded and labeled as untrusted reference. No empty retrieval result is represented as connected question-bank context.

The screen integration still needs to map these DTOs/actions into its state and localized text, coordinate microphone lifetime with meeting-capture controls, and provide the entry point. The independent UI executor is blocked before implementation; no screen files are part of this branch yet.
