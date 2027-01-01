package com.interviewassistant.android

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Real InterviewViewModel production-entry regressions for the AI-170 review items:
 * remote question-bank data isolation, UI source commit timing/revocation, and the real
 * spoken queue binding (stop A -> dispatch B, late responses, manual retry).
 *
 * All network and model calls are synthetic/offline. No device or online provider is used.
 */
class InterviewViewModelContextTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun loadSeed(): TechnicalVocabularySeedDocument {
        val file = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        ).firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        return TechnicalVocabularySeedLoader.parseSeedJson(file.readText(Charsets.UTF_8))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = this

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                removed += key
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearRequested = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) values.clear()
                removed.forEach(values::remove)
                pending.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    private class RecordingCallFactory(
        private val respond: (Request) -> Response,
    ) : Call.Factory {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()

        override fun newCall(request: Request): Call = object : Call {
            private var canceled = false
            private var executed = false

            override fun request(): Request = request

            override fun execute(): Response {
                executed = true
                requests += request
                return respond(request)
            }

            override fun enqueue(responseCallback: Callback) {
                executed = true
                if (canceled) {
                    responseCallback.onFailure(this, IOException("Canceled"))
                    return
                }
                try {
                    requests += request
                    responseCallback.onResponse(this, respond(request))
                } catch (error: IOException) {
                    responseCallback.onFailure(this, error)
                }
            }

            override fun cancel() {
                canceled = true
            }

            override fun isCanceled(): Boolean = canceled

            override fun isExecuted(): Boolean = executed

            override fun timeout(): Timeout = Timeout.NONE

            override fun clone(): Call = newCall(request)
        }
    }

    private inner class Harness(
        private val tempFolder: TemporaryFolder,
        prefs: InMemorySharedPreferences,
        initialHistory: List<InterviewTurn> = emptyList(),
        localKnowledgeController: LocalKnowledgeController? = null,
        requester: LiveAnswerRequester,
    ) {
        val root: File = tempFolder.newFolder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val historyController = InterviewHistoryController(
            InterviewHistoryStore(File(root, "history")),
            nowProvider = { 1_700_000_000_000L },
        )
        val vocabulary = TechnicalVocabularyController(
            loadSeed(),
            TechnicalVocabularyStore(File(root, "vocab")),
            nowProvider = { 1_700_000_000_000L },
        )
        val voiceprint = VoiceprintController(VoiceprintStore(File(root, "vp")), { false }, {})
        val viewModel = InterviewViewModel(
            Application(),
            InterviewViewModelTestHooks(
                scope = scope,
                postMain = { it() },
                backgroundDispatcher = Dispatchers.Unconfined,
                initialHistory = initialHistory,
                historyController = historyController,
                localKnowledgeController = localKnowledgeController,
                projectDocuments = emptyList(),
                contextPrefs = prefs,
                technicalVocabulary = vocabulary,
                voiceprint = voiceprint,
            ),
        ).also { it.answerRequesterForTest = requester }

        fun close() {
            TranscriptStore.clear()
            scope.cancel()
        }
    }

    private fun prefsWithResumeAndRemote(
        resumeText: String = "RESUME_SECRET_170 简历内容",
        jdText: String = "JD_SECRET_170 岗位描述",
    ) = InMemorySharedPreferences().apply {
        values["remote_question_enabled"] = true
        values["remote_question_base_url"] = "https://rag.example.invalid"
        values["selected_resume"] = "r1"
        values["resume_library"] = JSONArray().put(
            JSONObject()
                .put("id", "r1")
                .put("name", "简历")
                .put("text", resumeText)
                .put("aiSummary", ""),
        ).toString()
        values["jd"] = jdText
        values["language"] = "zh-CN"
        values["bilingual_translation_enabled"] = false
    }

    private fun localKnowledgeController(libraryName: String, docName: String, docText: String): Triple<LocalKnowledgeController, String, String> {
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val library = controller.createLibrary(libraryName).getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(library.id, true).isSuccess)
        val imported = kotlinx.coroutines.runBlocking {
            controller.importLocalFile(library.id, docName, docText.toByteArray(Charsets.UTF_8))
        }
        assertTrue("local knowledge import failed: $imported", imported is KnowledgeImportOutcome.Success)
        imported as KnowledgeImportOutcome.Success
        return Triple(controller, library.id, imported.documents.first().id)
    }

    private fun remoteJsonResponse(request: Request, context: String = "Remote reference 170", title: String = "RemoteDoc", path: String = "docs/remote.md"): Response {
        val body = JSONObject()
            .put("answer", "Retrieved content:\n\n[$title]\n$context")
            .put("sources", JSONArray().put(JSONObject().put("title", title).put("path", path)))
            .put("key_set", false)
            .toString()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun remoteQuestionRequestAtViewModelEntryNeverCarriesProtectedLocalDerivedContent() {
        val privateActual = "PRIVATE_ACTUAL_ANSWER_170"
        val historySecret = "HISTORY_SECRET_170"
        val localSecret = "SENSITIVE_LOCAL_MARKER_170"
        val resumeSecret = "RESUME_SECRET_170"
        val jdSecret = "JD_SECRET_170"

        val (knowledgeController, libraryId, documentId) = localKnowledgeController(
            "AI-170 隐私测试",
            "cache.md",
            "$localSecret Redis 分布式锁与缓存过期策略说明。",
        )
        val knowledgeSource = KnowledgeSourceRef(
            libraryId = libraryId,
            libraryName = "AI-170 隐私测试",
            documentId = documentId,
            documentTitle = "cache.md",
            sourceType = KnowledgeSourceType.MARKDOWN,
        )
        val history = listOf(
            InterviewTurn(
                question = "Redis 分布式锁怎么设计？",
                answer = "AI 建议：使用 SETNX 和过期时间。$historySecret",
                id = "turn-0",
                candidateActualAnswer = "$privateActual 使用 Caffeine 本地缓存。",
                candidateAnswerSource = CandidateAnswerSource.MANUAL_SUPPLEMENT,
                localKnowledgeSources = listOf(knowledgeSource),
                knowledgeProvenanceComplete = true,
            ),
        )
        val prefs = prefsWithResumeAndRemote(resumeText = "$resumeSecret 简历内容", jdText = "$jdSecret 岗位描述")
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request) }
        var capturedPrompt = ""
        var capturedQuestion = ""
        val requester: LiveAnswerRequester = { _, prompt, question, _, _ ->
            capturedPrompt = prompt
            capturedQuestion = question
            null
        }
        val harness = Harness(tempFolder, prefs, history, knowledgeController, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.setQuestion("那它的过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals(1, remoteFactory.requests.size)
            val remoteBody = remoteFactory.requests.single().bodyText()
            val remoteQuestion = JSONObject(remoteBody).getString("question")
            assertTrue("remote question should contain the current interviewer question", remoteQuestion.contains("过期策略"))
            assertFalse(remoteBody.contains(localSecret))
            assertFalse(remoteBody.contains(privateActual))
            assertFalse(remoteBody.contains(historySecret))
            assertFalse(remoteBody.contains(resumeSecret))
            assertFalse(remoteBody.contains(jdSecret))
            assertFalse(remoteBody.contains("local_knowledge_reference"))

            // The local model prompt still gets the local knowledge + candidate context, proving
            // the markers existed in the request and were specifically excluded from the remote query.
            val debugState = harness.viewModel.state.value
            assertTrue(
                "local knowledge marker should reach the local prompt; status=${debugState.localKnowledgeStatus}, sources=${debugState.localKnowledgeSources}, prompt=$capturedPrompt",
                capturedPrompt.contains(localSecret),
            )
            assertTrue("candidate actual answer should reach local prompt: $capturedPrompt", capturedPrompt.contains(privateActual))
            assertTrue("resume should reach local prompt: $capturedPrompt", capturedPrompt.contains(resumeSecret))
            assertEquals("那它的过期策略怎么调整？", capturedQuestion)
            assertEquals(listOf(RemoteQuestionSource("RemoteDoc", "docs/remote.md")), harness.viewModel.state.value.remoteQuestionSources)
            assertEquals("题库引用 1 个来源", harness.viewModel.state.value.remoteQuestionStatus)
        } finally {
            harness.close()
        }
    }

    @Test
    fun uiSourcesStayEmptyUntilSafeRebuildAndRevocationDuringRetrievalDropsRemoteAndLocalContext() {
        val localSecret = "SENSITIVE_LOCAL_MARKER_170"
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val (knowledgeController, libraryId, _) = localKnowledgeController(
            "AI-170 授权测试",
            "cache.md",
            "$localSecret Redis 分布式锁与缓存过期策略说明。",
        )
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request ->
            remoteJsonResponse(request, context = remoteSecret)
        }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), knowledgeController, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            var sawSourcesDuringHook = "unset"
            var sawStatusDuringHook = "unset"
            harness.viewModel.retrievalSuspendHookForTest = {
                val state = harness.viewModel.state.value
                sawSourcesDuringHook = "remote=${state.remoteQuestionSources.size},local=${state.localKnowledgeSources.size}"
                sawStatusDuringHook = "${state.remoteQuestionStatus}|${state.localKnowledgeStatus}"
                assertTrue(knowledgeController.setLibrarySelectedForSession(libraryId, false).isSuccess)
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            // Nothing may be published to the UI before the post-suspension safe rebuild.
            assertEquals("remote=0,local=0", sawSourcesDuringHook)
            assertTrue(sawStatusDuringHook.contains("正在查找"))
            // The remote request already left the device before the revocation, but its result must be
            // discarded because the authorization revision changed while suspended.
            assertEquals(1, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库结果已失效，使用本地资料继续回答", state.remoteQuestionStatus)
            assertEquals(emptyList<KnowledgeSourceRef>(), state.localKnowledgeSources)
            assertEquals("本地知识库授权、启停或文档已变更，旧命中已废弃", state.localKnowledgeStatus)
            assertFalse(capturedPrompt.contains(localSecret))
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    @Test
    fun revocationAtPreSendHookRebuildsPromptWithoutLocalKnowledgeAndRemoteContext() {
        val localSecret = "SENSITIVE_LOCAL_MARKER_170"
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val (knowledgeController, libraryId, _) = localKnowledgeController(
            "AI-170 发送边界测试",
            "cache.md",
            "$localSecret Redis 分布式锁与缓存过期策略说明。",
        )
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request ->
            remoteJsonResponse(request, context = remoteSecret)
        }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), knowledgeController, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            var sawSourcesBeforeRebuild = "unset"
            harness.viewModel.retrievalSuspendHookForTest = {
                val state = harness.viewModel.state.value
                sawSourcesBeforeRebuild = "remote=${state.remoteQuestionSources.size},local=${state.localKnowledgeSources.size}"
            }
            harness.viewModel.preSendHookForTest = {
                assertTrue(knowledgeController.setLibrarySelectedForSession(libraryId, false).isSuccess)
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals("remote=0,local=0", sawSourcesBeforeRebuild)
            assertEquals(1, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库结果已失效，使用本地资料继续回答", state.remoteQuestionStatus)
            assertEquals(emptyList<KnowledgeSourceRef>(), state.localKnowledgeSources)
            assertEquals("本地知识库授权、启停或文档已变更，旧命中已废弃", state.localKnowledgeStatus)
            assertFalse(capturedPrompt.contains(localSecret))
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    private data class CapturedCall(
        val question: String,
        val prompt: String,
        val onToken: (String) -> Unit,
        val onDone: (String?) -> Unit,
    )

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    private fun tagBlock(text: String, tag: String): String =
        text.substringAfter("<$tag>", "").substringBefore("</$tag>")

    @Test
    fun realViewModelQueueDispatchBindsParentQuestionIgnoresLateAAndRetriesBWithOwnBinding() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
            values["spoken_trigger_mode"] = "auto"
        }
        val calls = mutableListOf<CapturedCall>()
        val requester: LiveAnswerRequester = { _, prompt, question, onToken, onDone ->
            calls += CapturedCall(question, prompt, onToken, onDone)
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            harness.viewModel.setAutoAssist(true)
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("请介绍一下 Redis 分布式锁的设计原理是什么？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals(
                "first finalized interviewer question should dispatch A; state=${harness.viewModel.state.value.activeQuestion}",
                1,
                calls.size,
            )
            val first = calls[0]
            assertTrue("A question mismatch: ${first.question}", first.question.contains("Redis 分布式锁"))
            assertTrue(harness.viewModel.state.value.generating)

            // User stops A; its late callbacks will still be in flight.
            harness.viewModel.stopAnswerGeneration()
            assertFalse(harness.viewModel.state.value.generating)
            assertEquals(1, calls.size)

            // B arrives as a real spoken follow-up after stop; it must dispatch through the real
            // TranscriptStore -> SpokenQuestionSession -> QuestionQueue -> startAnswer path with
            // A's confirmed interviewer question bound as its queued parent.
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("那它的过期策略怎么调整？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals("B should dispatch after A was stopped", 2, calls.size)
            val b = calls[1]
            assertTrue("B question mismatch: ${b.question}", b.question.contains("过期策略"))
            assertTrue("B prompt should carry A as queued parent", b.prompt.contains("Redis 分布式锁"))
            assertEquals(
                "A parent must appear exactly once in queued_parent_questions: ${b.prompt}",
                1,
                countOccurrences(tagBlock(b.prompt, "queued_parent_questions"), "Redis 分布式锁"),
            )
            assertTrue(tagBlock(b.prompt, "topic_root").contains("Redis 分布式锁"))
            assertFalse(
                "stopped A must not be injected as a previous turn: ${b.prompt}",
                tagBlock(b.prompt, "previous_turns").contains("Redis 分布式锁"),
            )
            assertTrue(harness.viewModel.state.value.generating)

            // Late callbacks from stopped A must never leak into the UI or finish B.
            first.onToken("LATE_A_TOKEN_170")
            first.onDone(null)
            assertFalse(harness.viewModel.state.value.answer.contains("LATE_A_TOKEN_170"))
            assertTrue("B must still be generating after late A done", harness.viewModel.state.value.generating)

            // B fails, then manual retry keeps B's own id/revision and its parent context.
            b.onDone("synthetic failure 170")
            assertTrue(harness.viewModel.state.value.answerError.contains("synthetic failure 170"))
            harness.viewModel.retryAnswer()
            assertEquals("retry should issue exactly one new request", 3, calls.size)
            val retried = calls[2]
            assertTrue("retried question should still be B: ${retried.question}", retried.question.contains("过期策略"))
            assertTrue(retried.prompt.contains("Redis 分布式锁"))
            assertEquals(
                1,
                countOccurrences(tagBlock(retried.prompt, "queued_parent_questions"), "Redis 分布式锁"),
            )
            assertFalse(tagBlock(retried.prompt, "previous_turns").contains("Redis 分布式锁"))

            // Stopping B invalidates the dispatched parent binding: a later manual question must not
            // inherit A as stale parent context.
            harness.viewModel.stopAnswerGeneration()
            harness.viewModel.setQuestion("Kafka 如何保证消息顺序？")
            harness.viewModel.submit(TranscriptStore.state.value)
            assertEquals(4, calls.size)
            val manual = calls[3]
            assertTrue(manual.question.contains("Kafka"))
            assertFalse("stale parent leaked into manual question prompt: ${manual.prompt}", manual.prompt.contains("Redis 分布式锁"))
        } finally {
            harness.close()
        }
    }

    // ---------- Round 2 P1-1: remote question-bank pre-send authorization/config race ----------

    @Test
    fun revocationBeforeRemoteRequestPreventsOutboundPostAndDropsLocalKnowledge() {
        val localSecret = "SENSITIVE_LOCAL_MARKER_170"
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val (controller, libraryId, _) = localKnowledgeController(
            "AI-170 发送前撤销",
            "cache.md",
            "$localSecret Redis 分布式锁与缓存过期策略说明。",
        )
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), controller, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.preRemoteRequestHookForTest = {
                assertTrue(controller.setLibrarySelectedForSession(libraryId, false).isSuccess)
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals("revocation before remote send must suppress the POST", 0, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库暂不可用或无匹配，使用本地资料继续回答", state.remoteQuestionStatus)
            assertEquals(emptyList<KnowledgeSourceRef>(), state.localKnowledgeSources)
            assertEquals("本地知识库授权、启停或文档已变更，旧命中已废弃", state.localKnowledgeStatus)
            assertFalse(capturedPrompt.contains(localSecret))
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    @Test
    fun toggleOffBeforeRemoteRequestPreventsOutboundPost() {
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.preRemoteRequestHookForTest = {
                harness.viewModel.setRemoteQuestionEnabled(false)
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals("toggle-off before remote send must suppress the POST", 0, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库已关闭", state.remoteQuestionStatus)
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    @Test
    fun postReturnBaseUrlChangeDiscardsRemoteResultAndRevokesUiSources() {
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.retrievalSuspendHookForTest = {
                assertTrue(harness.viewModel.setRemoteQuestionBaseUrl("https://changed.example.invalid"))
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals(1, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库结果已失效，使用本地资料继续回答", state.remoteQuestionStatus)
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    @Test
    fun postReturnToggleOffDiscardsRemoteResultAndShowsClosedStatus() {
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.retrievalSuspendHookForTest = {
                harness.viewModel.setRemoteQuestionEnabled(false)
            }
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals(1, remoteFactory.requests.size)
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库已关闭", state.remoteQuestionStatus)
            assertFalse(capturedPrompt.contains(remoteSecret))
        } finally {
            harness.close()
        }
    }

    // ---------- Round 2 P1-2: completed voice dispatch binding must not leak into manual new question ----------

    @Test
    fun realViewModelVoiceQuestionSuccessThenManualQuestionDoesNotInheritCompletedBinding() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
            values["spoken_trigger_mode"] = "auto"
        }
        val calls = mutableListOf<CapturedCall>()
        val requester: LiveAnswerRequester = { _, prompt, question, onToken, onDone ->
            calls += CapturedCall(question, prompt, onToken, onDone)
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            harness.viewModel.setAutoAssist(true)
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("请介绍一下 Redis 分布式锁的设计原理是什么？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals(1, calls.size)
            harness.viewModel.stopAnswerGeneration()
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("那它的过期策略怎么调整？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals(2, calls.size)
            val b = calls[1]
            assertTrue(b.prompt.contains("Redis 分布式锁"))
            assertTrue(harness.viewModel.state.value.generating)

            // B succeeds and completes delivery without any stop/cancel.
            b.onToken("B 的完整回答。")
            b.onDone(null)
            assertFalse("B should finish generating", harness.viewModel.state.value.generating)
            assertTrue("B answer should be delivered", harness.viewModel.state.value.answer.contains("B 的完整回答"))

            // Manual C immediately afterwards must not reuse B's completed dispatch binding or leak A.
            harness.viewModel.setQuestion("Kafka 如何保证消息顺序？")
            harness.viewModel.submit(TranscriptStore.state.value)
            assertEquals("manual C should dispatch one new request", 3, calls.size)
            val manual = calls[2]
            assertTrue(manual.question.contains("Kafka"))
            assertEquals("", tagBlock(manual.prompt, "queued_parent_questions").trim())
            assertFalse(
                "completed B binding / stopped A leaked into manual C prompt: ${manual.prompt}",
                manual.prompt.contains("Redis 分布式锁"),
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun realViewModelManualSubmitWhilePendingQueueExistsDoesNotLeakBindingOrDropQueue() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
            values["spoken_trigger_mode"] = "auto"
        }
        val calls = mutableListOf<CapturedCall>()
        val requester: LiveAnswerRequester = { _, prompt, question, onToken, onDone ->
            calls += CapturedCall(question, prompt, onToken, onDone)
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            harness.viewModel.setAutoAssist(true)
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("请介绍一下 Redis 分布式锁的设计原理是什么？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals(1, calls.size)
            assertTrue(harness.viewModel.state.value.generating)

            // B is enqueued while A is generating and stays in the pending queue.
            harness.viewModel.enqueueQuestionForTest("Kafka 如何保证消息顺序？")
            assertEquals("queued B must not dispatch while A is generating", 1, calls.size)
            assertEquals(1, harness.viewModel.state.value.queuedQuestions)

            // Manual C while A is generating is rejected as concurrent and must not disturb the queue.
            harness.viewModel.setQuestion("MySQL 索引失效场景？")
            harness.viewModel.submit(TranscriptStore.state.value)
            assertEquals("concurrent manual submit must not dispatch", 1, calls.size)
            assertEquals(1, harness.viewModel.state.value.queuedQuestions)

            // Stop A (binding invalidated, B still queued), then manually submit C.
            harness.viewModel.stopAnswerGeneration()
            harness.viewModel.setQuestion("MySQL 索引失效场景？")
            harness.viewModel.submit(TranscriptStore.state.value)
            assertEquals("manual C should dispatch while B stays queued", 2, calls.size)
            val manual = calls[1]
            assertTrue(manual.question.contains("MySQL"))
            assertEquals("", tagBlock(manual.prompt, "queued_parent_questions").trim())
            assertFalse(
                "stopped A / queued B leaked into manual C prompt: ${manual.prompt}",
                manual.prompt.contains("Redis 分布式锁"),
            )
            assertFalse(manual.prompt.contains("Kafka 如何保证消息顺序"))

            // Completing C drains the pending B queue with B's own question, never A/C's binding.
            manual.onToken("C 的回答。")
            manual.onDone(null)
            assertEquals("pending B should dispatch after C completes", 3, calls.size)
            val queuedB = calls[2]
            assertTrue("queued B question mismatch: ${queuedB.question}", queuedB.question.contains("Kafka"))
            assertFalse("stopped A leaked into queued B prompt: ${queuedB.prompt}", queuedB.prompt.contains("Redis 分布式锁"))
        } finally {
            harness.close()
        }
    }

    // ---------- Round 2 P2-3: UI sources must mirror the actual rendered/filtered send ----------

    @Test
    fun uiLocalSourcesMatchActualPromptFilteringWhenQueryChangesDuringRequest() {
        val controller = LocalKnowledgeController(
            storage = InMemoryKnowledgeStorage(),
            remoteImporter = KnowledgeRemoteImporter(
                object : KnowledgeHttpClient {
                    override suspend fun get(url: String, maxBytes: Int, accept: String?): KnowledgeHttpResult =
                        error("unexpected network call: $url")
                },
            ),
            semanticEncoder = HashedKnowledgeSemanticEncoder(),
            now = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val libA = controller.createLibrary("libA").getOrThrow()
        val libB = controller.createLibrary("libB").getOrThrow()
        assertTrue(controller.setLibrarySelectedForSession(libA.id, true).isSuccess)
        assertTrue(controller.setLibrarySelectedForSession(libB.id, true).isSuccess)
        val docA = kotlinx.coroutines.runBlocking {
            controller.importLocalFile(
                libA.id,
                "lock.md",
                "LOCAL_A_SECRET Redis 分布式锁 SETNX 说明。".toByteArray(),
            )
        } as KnowledgeImportOutcome.Success
        val docB = kotlinx.coroutines.runBlocking {
            controller.importLocalFile(
                libB.id,
                "ttl.md",
                "LOCAL_B_SECRET Redis 分布式锁与过期策略 TTL 调整说明。".toByteArray(),
            )
        } as KnowledgeImportOutcome.Success
        val sourceA = KnowledgeSourceRef(
            libraryId = libA.id,
            libraryName = "libA",
            documentId = docA.documents.single().id,
            documentTitle = "lock.md",
            sourceType = KnowledgeSourceType.MARKDOWN,
        )
        val history = listOf(
            InterviewTurn(
                question = "Redis 分布式锁怎么设计？",
                answer = "AI 建议：使用 SETNX 和过期时间。",
                id = "turn-a",
                candidateActualAnswer = "使用 SETNX 并设置过期时间。",
                candidateAnswerSource = CandidateAnswerSource.MANUAL_SUPPLEMENT,
                localKnowledgeSources = listOf(sourceA),
                knowledgeProvenanceComplete = true,
            ),
        )
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, history, controller, requester)
        try {
            // Revoking libA changes the authorized history and therefore the resolved retrieval query,
            // while libB (still authorized) still produces local hits for the original query.
            harness.viewModel.retrievalSuspendHookForTest = {
                assertTrue(controller.setLibrarySelectedForSession(libA.id, false).isSuccess)
            }
            harness.viewModel.setQuestion("那它的过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            val state = harness.viewModel.state.value
            assertEquals("UI must publish no local sources when queryChanged discards injection", emptyList<KnowledgeSourceRef>(), state.localKnowledgeSources)
            assertEquals("", state.localKnowledgeStatus)
            assertTrue("UI highlights must be empty when injection was discarded", state.localAnswerHighlights.isEmpty())
            assertFalse("discarded libB material must not reach prompt", capturedPrompt.contains("LOCAL_B_SECRET"))
            assertFalse("revoked libA material must not reach prompt", capturedPrompt.contains("LOCAL_A_SECRET"))
        } finally {
            harness.close()
        }
    }

    @Test
    fun retryAttemptAfterRemoteBaseUrlChangeRevokesPublishedRemoteSourcesAndPrompt() {
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals(1, remoteFactory.requests.size)
            assertTrue(capturedPrompt.contains(remoteSecret))
            assertEquals(1, harness.viewModel.state.value.remoteQuestionSources.size)
            assertEquals("题库引用 1 个来源", harness.viewModel.state.value.remoteQuestionStatus)

            val gate = harness.viewModel.latestAttemptGateForTest
            assertNotNull("attempt gate must be exposed for the real send/retry boundary", gate)
            // Address changes after the first attempt; the next actual attempt (auto-retry boundary)
            // must rebuild the prompt without the stale remote result and revoke the UI sources.
            assertTrue(harness.viewModel.setRemoteQuestionBaseUrl("https://changed.example.invalid"))
            val retryPrompt = gate!!.prepareAttempt(1)
            assertNotNull(retryPrompt)
            assertFalse(retryPrompt!!.contains(remoteSecret))
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库结果已失效，使用本地资料继续回答", state.remoteQuestionStatus)
        } finally {
            harness.close()
        }
    }

    @Test
    fun retryAttemptAfterLibraryRevocationRevokesPublishedRemoteAndLocalSources() {
        val localSecret = "SENSITIVE_LOCAL_MARKER_170"
        val remoteSecret = "REMOTE_CONTEXT_SECRET_170"
        val (controller, libraryId, _) = localKnowledgeController(
            "AI-170 重试撤销",
            "cache.md",
            "$localSecret Redis 分布式锁与缓存过期策略说明。",
        )
        val prefs = prefsWithResumeAndRemote()
        val remoteFactory = RecordingCallFactory { request -> remoteJsonResponse(request, context = remoteSecret) }
        var capturedPrompt = ""
        val requester: LiveAnswerRequester = { _, prompt, _, _, _ ->
            capturedPrompt = prompt
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), controller, requester)
        try {
            harness.viewModel.remoteQuestionCallFactoryForTest = remoteFactory
            harness.viewModel.setQuestion("Redis 分布式锁与缓存过期策略怎么调整？")
            harness.viewModel.submit(TranscriptStore.state.value)

            assertEquals(1, remoteFactory.requests.size)
            assertTrue(capturedPrompt.contains(remoteSecret))
            assertTrue(capturedPrompt.contains(localSecret))
            val stateBefore = harness.viewModel.state.value
            assertEquals(1, stateBefore.remoteQuestionSources.size)
            assertEquals(1, stateBefore.localKnowledgeSources.size)

            val gate = harness.viewModel.latestAttemptGateForTest
            assertNotNull("attempt gate must be exposed for the real send/retry boundary", gate)
            // Revocation happens between attempts, outside the ViewModel; the retry attempt gate must
            // rebuild the prompt and revoke both UI-published remote and local sources.
            assertTrue(controller.setLibrarySelectedForSession(libraryId, false).isSuccess)
            val retryPrompt = gate!!.prepareAttempt(1)
            assertNotNull(retryPrompt)
            assertFalse(retryPrompt!!.contains(remoteSecret))
            assertFalse(retryPrompt.contains(localSecret))
            val state = harness.viewModel.state.value
            assertEquals(emptyList<RemoteQuestionSource>(), state.remoteQuestionSources)
            assertEquals("题库结果已失效，使用本地资料继续回答", state.remoteQuestionStatus)
            assertEquals(emptyList<KnowledgeSourceRef>(), state.localKnowledgeSources)
            assertEquals("本地知识库授权、启停或文档已变更，旧命中已废弃", state.localKnowledgeStatus)
        } finally {
            harness.close()
        }
    }

    @Test
    fun oyoOauthCorrectionKeepsRawQuestionForViewModelResolution() {
        val prefs = prefsWithResumeAndRemote()
        val requester: LiveAnswerRequester = { _, _, _, _, _ -> null }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            val raw = "OYO怎么实现？"
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf(raw),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            val corrected = harness.viewModel.correctionResultFor(raw)
            assertEquals(raw, corrected.rawText)
            assertEquals("OAuth 2.0怎么实现？", corrected.correctedText)
            assertTrue(corrected.spans.any { it.replacement == "OAuth 2.0" })

            val (resolvedRaw, spans) = harness.viewModel.resolveRawQuestionAndCorrections(corrected.correctedText.trim())
            assertEquals(raw, resolvedRaw)
            assertTrue(spans.any { it.replacement == "OAuth 2.0" && it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION })
        } finally {
            harness.close()
        }
    }

    @Test
    fun triggerSubmittedQuestionRecoversRawQuestionFromTriggerPrefixedFinal() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val calls = mutableListOf<CapturedCall>()
        val requester: LiveAnswerRequester = { _, prompt, question, onToken, onDone ->
            calls += CapturedCall(question, prompt, onToken, onDone)
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            harness.viewModel.setAutoAssist(true)
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("好，多素材没有。"),
                speaker = SpeakerIdentity.SELF,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals("trigger utterance should dispatch one answer", 1, calls.size)
            assertEquals("多素材没有。", calls[0].question)
            assertEquals("好，多素材没有。", harness.viewModel.state.value.activeQuestionRaw)
            assertFalse(harness.viewModel.state.value.activeQuestionRaw.isBlank())
        } finally {
            harness.close()
        }
    }

    @Test
    fun sameBatchDoubleFinalTriggerRecoversRawFromSourceFinalIndex() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val calls = mutableListOf<CapturedCall>()
        val requester: LiveAnswerRequester = { _, prompt, question, onToken, onDone ->
            calls += CapturedCall(question, prompt, onToken, onDone)
            null
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null, requester)
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            harness.viewModel.setAutoAssist(true)
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("好，Oth2.0怎么用？", "好，Oth 2.0怎么用？"),
                speaker = SpeakerIdentity.SELF,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            assertEquals("same-batch trigger should dispatch one answer", 1, calls.size)
            assertEquals("OAuth 2.0怎么用？", calls[0].question)
            val state = harness.viewModel.state.value
            assertEquals("好，Oth2.0怎么用？", state.activeQuestionRaw)
            assertTrue(
                state.activeQuestionCorrections.any {
                    it.original == "Oth2.0" &&
                        it.replacement == "OAuth 2.0" &&
                        it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                },
            )
            assertFalse(
                "second same-batch final must not supply raw/spans",
                state.activeQuestionCorrections.any { it.original == "Oth 2.0" },
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun manualShortQuestionDoesNotInheritOlderTurnRawOrSpans() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null) { _, _, _, _, _ -> null }
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("Oth2.0怎么用？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            val (oldRaw, oldSpans) = harness.viewModel.resolveRawQuestionAndCorrections("OAuth 2.0怎么用？")
            assertEquals("Oth2.0怎么用？", oldRaw)
            assertTrue(oldSpans.any { it.replacement == "OAuth 2.0" })

            // Manual typed short question has no source final and must not inherit the old turn.
            val (manualRaw, manualSpans) = harness.viewModel.resolveRawQuestionAndCorrections("怎么用？")
            assertEquals("", manualRaw)
            assertTrue(manualSpans.isEmpty())

            // Even an explicit trigger-path flag cannot bypass the real trigger-prefix-strip check.
            val (mismatchRaw, mismatchSpans) = harness.viewModel.resolveRawQuestionAndCorrections(
                "怎么用？",
                fromSpokenTrigger = true,
            )
            assertEquals("", mismatchRaw)
            assertTrue(mismatchSpans.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun crossTurnShortQuestionUsesNewestFinalInsteadOfOlderOthRawAndSpans() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null) { _, _, _, _, _ -> null }
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("Oth2.0怎么用？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("怎么用？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            val (resolvedRaw, spans) = harness.viewModel.resolveRawQuestionAndCorrections("怎么用？")
            assertEquals("怎么用？", resolvedRaw)
            assertTrue(spans.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun exactDoubleFragmentMergeWinsBeforeTriggerPrefixFallback() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null) { _, _, _, _, _ -> null }
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("好，OAuth 2.0怎么用？"),
                speaker = SpeakerIdentity.SELF,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("Oth2.0"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf("怎么用？"),
                speaker = SpeakerIdentity.OTHER,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            val (resolvedRaw, spans) = harness.viewModel.resolveRawQuestionAndCorrections(
                "OAuth 2.0怎么用？",
                fromSpokenTrigger = true,
            )
            assertEquals("Oth2.0怎么用？", resolvedRaw)
            assertTrue(
                spans.any {
                    it.original == "Oth2.0" &&
                        it.replacement == "OAuth 2.0" &&
                        it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                },
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun triggerPrefixStripRecoversFinalizedRawAndCorrectionSpans() {
        val prefs = prefsWithResumeAndRemote().apply {
            values["remote_question_enabled"] = false
        }
        val harness = Harness(tempFolder, prefs, emptyList(), null) { _, _, _, _, _ -> null }
        try {
            TranscriptStore.clear()
            val generation = TranscriptStore.begin()
            val raw = "好，Oth2.0怎么用？"
            TranscriptStore.appendFinalized(
                id = generation,
                confirmed = listOf(raw),
                speaker = SpeakerIdentity.SELF,
                source = TranscriptEntrySource.DOUBAO_ASR,
                partial = "",
                stage = AssistPipelineStage.WAITING_FOR_SPEECH,
            )
            val sequence = TranscriptStore.state.value.finalizedCount
            assertTrue(TranscriptStore.applyOnlineCorrection(sequence = sequence, correctedText = "好，OAuth 2.0怎么用？"))
            val transcript = TranscriptStore.state.value
            assertEquals("好，OAuth 2.0怎么用？", transcript.finalized.single())
            assertEquals(raw, transcript.finalizedRaw.single())

            val (resolvedRaw, spans) = harness.viewModel.resolveRawQuestionAndCorrections(
                "OAuth 2.0怎么用？",
                fromSpokenTrigger = true,
            )
            assertEquals(raw, resolvedRaw)
            assertTrue(
                spans.any {
                    it.original == "Oth2.0" &&
                        it.replacement == "OAuth 2.0" &&
                        it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                },
            )
        } finally {
            harness.close()
        }
    }
}
