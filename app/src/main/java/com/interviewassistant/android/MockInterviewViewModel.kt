package com.interviewassistant.android

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call

internal class MockInterviewViewModel(application: Application) : AndroidViewModel(application) {
    private val store = MockInterviewSessionStore(application)
    private val saved = runCatching { store.load() }.getOrDefault(emptyList())
    private var session = saved.firstOrNull() ?: MockInterviewSession()
    private val mutable = MutableStateFlow(MockInterviewUiState())
    val state = mutable.asStateFlow()
    private val main = Handler(Looper.getMainLooper())
    private var request: Call? = null
    private var requestGeneration = 0L
    private var microphone: MockInterviewMicrophone? = null
    private var microphoneGeneration = 0L
    private var resumes: List<ResumeDocument> = emptyList()
    private var projects: List<ProjectDocument> = emptyList()
    private var providerLabel: String? = null
    private var providerReady = false
    private var localAsrReady = false
    private var meetingActive = false
    private var initializeMaterialDefaults = saved.isEmpty()

    init { publish(history = saved) }

    fun refresh(materialState: InterviewState, projectState: ProjectLibraryState, captureActive: Boolean,
                modelReady: Boolean, textCredentials: Credentials) {
        if (captureActive && microphone != null) stopRecording()
        resumes = materialState.resumes
        projects = projectState.documents
        if (initializeMaterialDefaults) {
            initializeMaterialDefaults = false
            session = session.copy(settings = session.settings.copy(
                resumeId = materialState.selectedResumeId?.takeIf { id -> resumes.any { it.id == id } }
                    ?: resumes.lastOrNull()?.id,
                projectIds = projects.takeLast(3).map { it.id },
            ))
            save()
        }
        meetingActive = captureActive
        localAsrReady = modelReady
        val provider = selectedTextProvider(textCredentials)
        providerReady = provider != null
        providerLabel = provider?.let { "${it.name} · ${it.model}" }
        publish()
    }

    fun dispatch(action: MockInterviewAction, interview: InterviewViewModel, onExternal: (MockInterviewAction) -> Unit = {}) {
        when (action) {
            MockInterviewAction.NavigateBack -> { stopRecording(); onExternal(action) }
            MockInterviewAction.OpenProviderSettings -> onExternal(action)
            MockInterviewAction.RequestImportResume, MockInterviewAction.RequestImportProject,
            MockInterviewAction.RequestImportJdFromScreenshots -> onExternal(action)
            MockInterviewAction.StartNewSession -> { cancelRequest(); stopRecording(); session = MockInterviewSession(settings = session.settings); save(); publish(tab = MockInterviewTab.PRACTICE) }
            is MockInterviewAction.SelectTab -> publish(tab = action.tab)
            is MockInterviewAction.UpdateRole -> updateSettings(session.settings.copy(role = action.role))
            is MockInterviewAction.SelectQuestionCount -> runCatching { updateSettings(session.settings.copy(questionCount = action.count)) }
                .onFailure { publish(error = MockInterviewUiError(it.message ?: "Invalid question count")) }
            is MockInterviewAction.SelectInterviewLanguage -> updateSettings(session.settings.copy(language = action.language))
            is MockInterviewAction.UpdateJobDescription -> updateSettings(session.settings.copy(jobDescription = action.jobDescription))
            is MockInterviewAction.SelectResume -> updateSettings(session.settings.copy(resumeId = action.resumeId))
            is MockInterviewAction.ToggleProject -> updateSettings(session.settings.copy(projectIds =
                if (action.projectId in session.settings.projectIds) session.settings.projectIds - action.projectId
                else session.settings.projectIds + action.projectId))
            MockInterviewAction.RequestGenerateQuestions, MockInterviewAction.RetryError(MockInterviewRetryAction.GENERATE_QUESTIONS) -> generate(interview)
            MockInterviewAction.RequestEvaluateAnswers, MockInterviewAction.RequestReEvaluate,
            MockInterviewAction.RetryError(MockInterviewRetryAction.EVALUATE_ANSWERS) -> evaluate(interview)
            MockInterviewAction.CancelActiveRequest -> cancelRequest()
            is MockInterviewAction.SelectQuestion -> publish(questionIndex = action.index)
            MockInterviewAction.PreviousQuestion -> publish(questionIndex = state.value.currentQuestionIndex - 1)
            MockInterviewAction.NextQuestion -> publish(questionIndex = state.value.currentQuestionIndex + 1)
            is MockInterviewAction.UpdateAnswerDraft -> { session = session.withAnswerDraft(action.questionId, action.draft); save(); publish() }
            is MockInterviewAction.ConfirmCurrentAnswer -> { publish(confirmed = state.value.confirmedQuestionIds + action.questionId) }
            is MockInterviewAction.AppendTranscriptToDraft -> {
                val current = session.answers[action.questionId].orEmpty()
                session = session.withAnswerDraft(action.questionId, listOf(current.trim(), action.transcript.trim()).filter(String::isNotBlank).joinToString("\n"))
                save(); publish(recording = MockInterviewRecordingState())
            }
            MockInterviewAction.ClearTranscriptPreview -> publish(recording = MockInterviewRecordingState())
            MockInterviewAction.StartRecording -> onExternal(action)
            MockInterviewAction.StopRecording -> stopRecording()
            MockInterviewAction.ReturnToSetup -> { cancelRequest(); session = session.copy(stage = MockInterviewStage.SETUP); save(); publish() }
            MockInterviewAction.ReturnToAnswering -> { session = session.copy(stage = MockInterviewStage.ANSWERING); save(); publish() }
            is MockInterviewAction.ResumeHistorySession -> {
                savedSession(action.sessionId)?.let { session = it; publish(tab = MockInterviewTab.PRACTICE) }
            }
            is MockInterviewAction.DeleteHistorySession -> deleteSession(action.sessionId)
            is MockInterviewAction.RetryError -> when (action.retryAction) {
                MockInterviewRetryAction.GENERATE_QUESTIONS -> generate(interview)
                MockInterviewRetryAction.EVALUATE_ANSWERS -> evaluate(interview)
                MockInterviewRetryAction.START_RECORDING, MockInterviewRetryAction.LOAD_HISTORY,
                MockInterviewRetryAction.RESUME_SESSION -> onExternal(action)
                MockInterviewRetryAction.NONE -> Unit
            }
            MockInterviewAction.DismissError -> publish(error = null)
            MockInterviewAction.DismissNotice -> publish(notice = null)
            is MockInterviewAction.CopySuggestedAnswer -> onExternal(action)
        }
    }

    fun startRecording(meetingCaptureActive: () -> Boolean) {
        if (meetingCaptureActive()) {
            publish(recording = MockInterviewRecordingState(MockInterviewRecordingStatus.MEETING_CAPTURE_BUSY))
            return
        }
        val app = getApplication<Application>()
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            publish(recording = MockInterviewRecordingState(MockInterviewRecordingStatus.PERMISSION_DENIED))
            return
        }
        publish(recording = MockInterviewRecordingState(MockInterviewRecordingStatus.STARTING))
        val generation = ++microphoneGeneration
        runCatching {
            val asrLanguage = if (session.settings.language == MOCK_INTERVIEW_LANG_EN) "en" else "zh"
            MockInterviewMicrophone(app, OfflineAsrModelStore.get(app).modelDirectory(), asrLanguage,
                meetingCaptureActive,
                onTranscript = { update -> onTranscript(generation, update) },
                onAudioLevel = { level, seconds -> onAudioLevel(generation, level, seconds) },
            ).also { microphone = it; it.start() }
        }.onFailure { publish(recording = MockInterviewRecordingState(
            if (!localAsrReady) MockInterviewRecordingStatus.MODEL_MISSING else MockInterviewRecordingStatus.ERROR,
            statusMessage = it.message)) }
    }

    fun permissionDenied() {
        publish(recording = MockInterviewRecordingState(MockInterviewRecordingStatus.PERMISSION_DENIED))
    }

    fun stopRecording() {
        microphoneGeneration++
        val transcript = microphone?.transcripts?.state?.value
        microphone?.stop()
        microphone = null
        publish(recording = if (transcript == null) MockInterviewRecordingState() else MockInterviewRecordingState(
            partialTranscript = transcript.partial, committedTranscript = transcript.finalized.joinToString(" "),
            statusMessage = transcript.status))
    }

    private fun onTranscript(generation: Long, transcript: TranscriptState) {
        main.post {
            if (generation != microphoneGeneration) return@post
        publish(recording = MockInterviewRecordingState(
                status = when {
                    transcript.stage == AssistPipelineStage.ASR_ERROR -> MockInterviewRecordingStatus.ERROR
                    transcript.active -> MockInterviewRecordingStatus.RECORDING
                    else -> MockInterviewRecordingStatus.IDLE
                },
                partialTranscript = transcript.partial,
                committedTranscript = transcript.finalized.joinToString(" "),
                statusMessage = transcript.status,
            ))
        }
    }

    private fun onAudioLevel(generation: Long, level: Float, durationSeconds: Int) {
        main.post {
            if (generation == microphoneGeneration) {
                publish(recording = state.value.recording.copy(audioLevel = level, durationSeconds = durationSeconds))
            }
        }
    }

    private fun generate(interview: InterviewViewModel) {
        cancelRequest()
        val operationId = requestGeneration
        val previous = session
        session = session.copy(stage = MockInterviewStage.GENERATING); publish(submitting = true)
        runCatching {
            MockInterviewAi.generate(interview.credentials(), session.settings,
                mockInterviewContext(session.settings, resumes, projects)) { result ->
                main.post {
                    if (operationId != requestGeneration) return@post
                    result.onSuccess { questions ->
                        session = previous.copy(stage = MockInterviewStage.ANSWERING, questions = questions, answers = emptyMap(), report = null)
                        save(); publish(submitting = false, error = null)
                    }.onFailure { session = previous; save(); publish(submitting = false,
                        error = MockInterviewUiError(it.message ?: "题目生成失败", retryAction = MockInterviewRetryAction.GENERATE_QUESTIONS)) }
                    request = null
                }
            }
        }.onSuccess { request = it }.onFailure {
            session = previous
            publish(submitting = false, error = MockInterviewUiError(it.message ?: "题目生成失败",
                retryAction = MockInterviewRetryAction.GENERATE_QUESTIONS))
        }
    }

    private fun evaluate(interview: InterviewViewModel) {
        if (session.questions.isEmpty()) return
        cancelRequest()
        val operationId = requestGeneration
        val previous = session
        session = session.copy(stage = MockInterviewStage.EVALUATING); publish(submitting = true)
        runCatching {
            MockInterviewAi.evaluate(interview.credentials(), session.settings, session.questions, session.answers,
                mockInterviewContext(session.settings, resumes, projects)) { result ->
                main.post {
                    if (operationId != requestGeneration) return@post
                    result.onSuccess { report -> session = previous.copy(stage = MockInterviewStage.REPORT, report = report); save(); publish(submitting = false, error = null) }
                        .onFailure { session = previous; save(); publish(submitting = false,
                            error = MockInterviewUiError(it.message ?: "评估失败", retryAction = MockInterviewRetryAction.EVALUATE_ANSWERS)) }
                    request = null
                }
            }
        }.onSuccess { request = it }.onFailure {
            session = previous
            publish(submitting = false, error = MockInterviewUiError(it.message ?: "评估失败",
                retryAction = MockInterviewRetryAction.EVALUATE_ANSWERS))
        }
    }

    private fun cancelRequest() {
        requestGeneration++
        request?.cancel(); request = null
        if (session.stage == MockInterviewStage.GENERATING) session = session.copy(stage = MockInterviewStage.SETUP)
        if (session.stage == MockInterviewStage.EVALUATING) session = session.copy(stage = MockInterviewStage.ANSWERING)
        save(); publish(submitting = false)
    }

    private fun updateSettings(settings: MockInterviewSettings) { session = session.copy(settings = settings); save(); publish() }
    private fun savedSession(id: String) = runCatching { store.load().firstOrNull { it.id == id } }.getOrNull()
    private fun deleteSession(id: String) { runCatching { store.delete(id) }.onFailure { publish(error = MockInterviewUiError(it.message ?: "删除失败")) }; publish(history = runCatching { store.load() }.getOrDefault(emptyList())) }
    private fun save() { runCatching { store.save(session) }.onFailure { publish(error = MockInterviewUiError(it.message ?: "历史保存失败")) } }

    private fun publish(tab: MockInterviewTab = state.value.activeTab, questionIndex: Int = state.value.currentQuestionIndex,
                        confirmed: Set<String> = state.value.confirmedQuestionIds, recording: MockInterviewRecordingState = state.value.recording,
                        submitting: Boolean = state.value.isSubmitting, error: MockInterviewUiError? = state.value.error,
                        notice: String? = state.value.notice, history: List<MockInterviewSession> = runCatching { store.load() }.getOrDefault(emptyList())) {
        val options = MockInterviewUiSettings(role = session.settings.role, questionCount = session.settings.questionCount,
            language = session.settings.language, jobDescription = session.settings.jobDescription,
            selectedResumeId = session.settings.resumeId, selectedProjectIds = session.settings.projectIds,
            availableResumes = resumes.map { MockInterviewMaterialOption(it.id, it.name, hasSummary = it.aiSummary.isNotBlank()) },
            availableProjects = projects.map { MockInterviewMaterialOption(it.id, it.name, hasSummary = it.aiSummary.isNotBlank()) },
            textProviderLabel = providerLabel, textProviderReady = providerReady, localAsrModelReady = localAsrReady)
        mutable.value = MockInterviewUiState(session.id, tab, MockInterviewUiStage.valueOf(session.stage.name), options,
            session.questions.map { MockInterviewUiQuestion(it.id, it.text, MockInterviewQuestionCategory.fromWireValue(it.category)) },
            questionIndex.coerceIn(0, (session.questions.size - 1).coerceAtLeast(0)), session.answers,
            confirmed.filter { id -> session.answers[id].isNullOrBlank().not() }.toSet(), recording,
            session.report?.let { MockInterviewUiReport(it.overallScore, it.summary, it.strengths, it.improvements,
                it.answers.map { answer -> MockInterviewUiAnswerReport(answer.questionId, answer.score, answer.feedback, answer.suggestedAnswer) }) },
            history.map { item -> MockInterviewHistorySummary(item.id, item.settings.role, item.settings.language,
                MockInterviewUiStage.valueOf(item.stage.name), item.questions.size, item.answers.values.count(String::isNotBlank),
                item.report?.overallScore, item.updatedAt) }, error, notice, submitting, meetingActive)
    }

    override fun onCleared() { cancelRequest(); stopRecording(); super.onCleared() }
}
