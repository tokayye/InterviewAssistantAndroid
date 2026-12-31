package com.interviewassistant.android

/**
 * Prompt context pieces assembled for one answer request.
 *
 * Shared by the production prompt-plan pipeline (`InterviewViewModel`) and the offline benchmark so
 * both exercise the same follow-up note, unified retrieval query, topic-switch history filtering,
 * and project retrieval rules.
 */
internal data class PromptContextParts(
    val renderedHistory: List<InterviewTurn>,
    val followUpNote: String,
    val retrievalQuery: String,
    val projectContext: String,
    val queryChangedDuringRequest: Boolean,
)

internal object PromptContextAssembler {
    /**
     * Builds the history/follow-up/retrieval parts for a prompt from a resolved question context.
     *
     * [retrievalQueryAtRetrieval] is the query that was actually used for local/remote retrieval
     * before this (possibly post-revocation) rebuild. If the rebuilt query differs, retrieval
     * results are discarded instead of leaking material derived from no-longer-authorized context.
     * [reuseProjectContext] lets the conservative fallback plan reuse the formal plan's project
     * context when the query is unchanged and still valid.
     */
    fun assemble(
        question: String,
        resolved: ResolvedQuestionContext,
        authorizedHistory: List<InterviewTurn>,
        lastTurn: InterviewTurn?,
        retrievalQueryAtRetrieval: String,
        projectDocuments: List<ProjectDocument>,
        reuseProjectContext: PromptContextParts? = null,
    ): PromptContextParts {
        val renderedHistory = if (resolved.relation == QuestionRelation.NEW_TOPIC) {
            emptyList()
        } else {
            authorizedHistory
        }
        val followUpNote = when {
            resolved.relation == QuestionRelation.NEW_TOPIC -> ""
            resolved.promptContext.isNotBlank() -> ""
            else -> FollowUpContextResolver.buildPromptFollowUpNote(question, lastTurn)
        }
        val retrievalQuery = resolved.retrievalQuery.ifBlank { question }
        val queryChangedDuringRequest = retrievalQuery != retrievalQueryAtRetrieval
        val projectContext = when {
            queryChangedDuringRequest -> ""
            reuseProjectContext != null &&
                !reuseProjectContext.queryChangedDuringRequest &&
                reuseProjectContext.retrievalQuery == retrievalQuery -> reuseProjectContext.projectContext
            else -> ProjectRetrieval.retrieve(
                projectDocuments,
                retrievalQuery,
                renderedHistory,
                topK = 3,
                maxChars = 6_000,
                inheritHistoryOnFollowUp = false,
            )
        }
        return PromptContextParts(
            renderedHistory = renderedHistory,
            followUpNote = followUpNote,
            retrievalQuery = retrievalQuery,
            projectContext = projectContext,
            queryChangedDuringRequest = queryChangedDuringRequest,
        )
    }
}
