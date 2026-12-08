package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockInterviewUiContractTest {

    @Test
    fun stageNamesMatchCoreDomainContract() {
        assertEquals(
            listOf("SETUP", "GENERATING", "ANSWERING", "EVALUATING", "REPORT"),
            MockInterviewUiStage.entries.map { it.name },
        )
    }

    @Test
    fun questionCategoryParsesCoreWireValuesAndFallback() {
        assertEquals(MockInterviewQuestionCategory.BEHAVIORAL, MockInterviewQuestionCategory.fromWireValue("behavioral"))
        assertEquals(MockInterviewQuestionCategory.TECHNICAL, MockInterviewQuestionCategory.fromWireValue("TECHNICAL"))
        assertEquals(MockInterviewQuestionCategory.SITUATIONAL, MockInterviewQuestionCategory.fromWireValue(" situational "))
        assertEquals(MockInterviewQuestionCategory.GENERAL, MockInterviewQuestionCategory.fromWireValue("other"))
        assertEquals(MockInterviewQuestionCategory.GENERAL, MockInterviewQuestionCategory.fromWireValue(null))
    }

    @Test
    fun canGenerateRequiresProviderMaterialAndIdleSetupStage() {
        val ready = MockInterviewUiState(
            stage = MockInterviewUiStage.SETUP,
            settings = MockInterviewUiSettings(
                role = "Android Engineer",
                questionCount = 10,
                language = MOCK_INTERVIEW_LANG_ZH,
                textProviderReady = true,
            ),
        )
        assertTrue(ready.canGenerate)
        assertFalse(ready.copy(isSubmitting = true).canGenerate)
        assertFalse(ready.copy(stage = MockInterviewUiStage.ANSWERING).canGenerate)
        assertFalse(ready.copy(settings = ready.settings.copy(textProviderReady = false)).canGenerate)
        assertFalse(ready.copy(settings = ready.settings.copy(role = "   ")).canGenerate)
        assertFalse(ready.copy(settings = ready.settings.copy(questionCount = 7)).canGenerate)
        assertTrue(
            ready.copy(
                settings = ready.settings.copy(
                    role = "",
                    selectedResumeId = "resume-1",
                ),
            ).canGenerate,
        )
    }

    @Test
    fun canEvaluateBlocksWhenRecordingUnansweredOrUnconfigured() {
        val questions = listOf(
            MockInterviewUiQuestion("q1", "Question 1", MockInterviewQuestionCategory.TECHNICAL),
            MockInterviewUiQuestion("q2", "Question 2", MockInterviewQuestionCategory.BEHAVIORAL),
        )
        val answering = MockInterviewUiState(
            stage = MockInterviewUiStage.ANSWERING,
            settings = MockInterviewUiSettings(textProviderReady = true),
            questions = questions,
            answerDrafts = mapOf("q1" to "Draft answer"),
        )
        assertTrue(answering.canEvaluate)
        assertEquals(1, answering.answeredCount)
        assertEquals(1, answering.unansweredCount)
        assertEquals(0.5f, answering.progressFraction, 0.001f)

        assertFalse(
            answering.copy(
                recording = MockInterviewRecordingState(status = MockInterviewRecordingStatus.RECORDING),
            ).canEvaluate,
        )
        assertFalse(answering.copy(answerDrafts = emptyMap()).canEvaluate)
        assertFalse(answering.copy(answerDrafts = mapOf("q1" to "   ")).canEvaluate)
        assertFalse(answering.copy(settings = MockInterviewUiSettings(textProviderReady = false)).canEvaluate)
        assertFalse(answering.copy(isSubmitting = true).canEvaluate)
    }

    @Test
    fun canStartRecordingRespectsMeetingCaptureExclusionAndLocalAsrModel() {
        val answering = MockInterviewUiState(
            stage = MockInterviewUiStage.ANSWERING,
            settings = MockInterviewUiSettings(localAsrModelReady = true),
        )
        assertTrue(answering.canStartRecording)
        assertFalse(answering.copy(isMeetingCaptureActive = true).canStartRecording)
        assertFalse(answering.copy(settings = MockInterviewUiSettings(localAsrModelReady = false)).canStartRecording)
        assertFalse(
            answering.copy(
                recording = MockInterviewRecordingState(status = MockInterviewRecordingStatus.RECORDING),
            ).canStartRecording,
        )
        assertTrue(
            answering.copy(
                recording = MockInterviewRecordingState(status = MockInterviewRecordingStatus.PERMISSION_DENIED),
            ).canStartRecording,
        )
    }

    @Test
    fun safeQuestionIndexClampsBoundsAndCombinesTranscriptPreview() {
        val questions = listOf(
            MockInterviewUiQuestion("q1", "First"),
            MockInterviewUiQuestion("q2", "Second"),
        )
        val state = MockInterviewUiState(
            stage = MockInterviewUiStage.ANSWERING,
            questions = questions,
            currentQuestionIndex = 99,
            answerDrafts = mapOf("q2" to "Answer 2"),
        )
        assertEquals(1, state.safeQuestionIndex)
        assertEquals("q2", state.currentQuestion?.id)
        assertEquals("Answer 2", state.currentAnswerDraft)

        val emptyState = MockInterviewUiState(currentQuestionIndex = 3)
        assertEquals(0, emptyState.safeQuestionIndex)
        assertNull(emptyState.currentQuestion)

        val recording = MockInterviewRecordingState(
            status = MockInterviewRecordingStatus.RECORDING,
            committedTranscript = "Committed text",
            partialTranscript = "partial tail",
        )
        assertTrue(recording.isActive)
        assertTrue(recording.hasTranscriptPreview)
        assertEquals("Committed text partial tail", recording.combinedTranscriptPreview)
    }

    @Test
    fun syntheticPreviewFixturesAreFlaggedOfflineAndNeverFabricateMissingReports() {
        val fixtures = listOf(
            MockInterviewPreviewFixtures.setupState(),
            MockInterviewPreviewFixtures.generatingState(),
            MockInterviewPreviewFixtures.answeringRecordingState(),
            MockInterviewPreviewFixtures.evaluatingState(),
            MockInterviewPreviewFixtures.reportState(),
            MockInterviewPreviewFixtures.errorRetryState(),
            MockInterviewPreviewFixtures.historyState(),
        )
        assertTrue(fixtures.all { it.isOfflineSyntheticPreview })

        val errorState = MockInterviewPreviewFixtures.errorRetryState()
        assertEquals(MockInterviewUiStage.REPORT, errorState.stage)
        assertNull(errorState.report)
        assertEquals(MockInterviewRetryAction.EVALUATE_ANSWERS, errorState.error?.retryAction)

        val reportState = MockInterviewPreviewFixtures.reportState()
        val report = requireNotNull(reportState.report)
        assertTrue(report.isValidated)
        assertEquals(reportState.questions.size, report.answers.size)
        reportState.questions.forEach { question ->
            assertEquals(question.id, report.answerFor(question.id)?.questionId)
        }
    }
}
