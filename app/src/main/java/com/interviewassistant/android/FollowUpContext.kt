package com.interviewassistant.android

/**
 * Provenance that contributed to one concrete answer prompt: the local-knowledge sources actually
 * rendered into the prompt plus the direct/derived provenance of the history turns actually
 * rendered in the bounded `previous_turns` window. Nothing is truncated: every source and library
 * that influenced the prompt must remain verifiable after persistence and restart.
 */
internal data class AnswerPromptProvenance(
    val localKnowledgeSources: List<KnowledgeSourceRef> = emptyList(),
    val derivedKnowledgeSources: List<KnowledgeSourceRef> = emptyList(),
    val derivedKnowledgeLibraryIds: Set<String> = emptySet(),
) {
    val hasKnowledgeProvenance: Boolean
        get() = localKnowledgeSources.isNotEmpty() ||
            derivedKnowledgeSources.isNotEmpty() ||
            derivedKnowledgeLibraryIds.isNotEmpty()

    companion object {
        val EMPTY = AnswerPromptProvenance()
    }
}

internal data class RenderedAnswerPrompt(
    val prompt: String,
    val provenance: AnswerPromptProvenance = AnswerPromptProvenance.EMPTY,
)

/**
 * Enforces the post-revocation history boundary: any turn whose answer/question was produced with
 * material from a local-knowledge library (directly or through a follow-up chain) may only be
 * re-sent while every provenance source/library is still authorized. Turns without local-knowledge
 * provenance remain unrelated history and stay eligible only when their completeness is proven:
 * modern records carry the completeness marker and all three collections; legacy records with no
 * provenance fields at all are trusted old unrelated history. Records flagged incomplete, with
 * missing/null/corrupt provenance fields or with unproven legacy provenance fail closed.
 */
internal object LocalKnowledgeHistoryGuard {
    data class DerivedProvenance(
        val sources: List<KnowledgeSourceRef> = emptyList(),
        val libraryIds: Set<String> = emptySet(),
    )

    fun isTurnAuthorized(turn: InterviewTurn, controller: LocalKnowledgeController?): Boolean {
        // Completeness is checked before the empty-provenance shortcut: a turn marked incomplete
        // must never be re-sent even if its provenance lists are empty because fields were lost.
        if (!turn.knowledgeProvenanceComplete) return false
        val hasProvenance = turn.localKnowledgeSources.isNotEmpty() ||
            turn.derivedKnowledgeSources.isNotEmpty() ||
            turn.derivedKnowledgeLibraryIds.isNotEmpty()
        if (!hasProvenance) return true
        if (controller == null) return false
        if (turn.localKnowledgeSources.any { source -> !controller.isSourceStillAuthorized(source) }) return false
        if (turn.derivedKnowledgeSources.any { source -> !controller.isSourceStillAuthorized(source) }) return false
        return turn.derivedKnowledgeLibraryIds.all { libraryId ->
            controller.isLibraryAuthorizedForHistory(libraryId)
        }
    }

    fun isProvenanceAuthorized(
        provenance: AnswerPromptProvenance,
        controller: LocalKnowledgeController?,
    ): Boolean {
        if (!provenance.hasKnowledgeProvenance) return true
        if (controller == null) return false
        if (provenance.localKnowledgeSources.any { source -> !controller.isSourceStillAuthorized(source) }) return false
        if (provenance.derivedKnowledgeSources.any { source -> !controller.isSourceStillAuthorized(source) }) return false
        return provenance.derivedKnowledgeLibraryIds.all { libraryId ->
            controller.isLibraryAuthorizedForHistory(libraryId)
        }
    }

    fun authorizedHistory(history: List<InterviewTurn>, controller: LocalKnowledgeController?): List<InterviewTurn> =
        history.filter { turn -> isTurnAuthorized(turn, controller) }

    /**
     * Only the actual immediately preceding turn may seed follow-up context. If that turn is
     * withheld, never fall back to an older unrelated turn as if it were the follow-up target.
     */
    fun followUpSourceTurn(history: List<InterviewTurn>, controller: LocalKnowledgeController?): InterviewTurn? =
        history.lastOrNull()?.takeIf { turn -> isTurnAuthorized(turn, controller) }

    /**
     * Every turn produced while authorized, provenance-bearing history was rendered into the prompt
     * inherits that provenance (including plain retellings and follow-up chains, not only short
     * follow-ups). Only the last [INTERVIEW_PROMPT_RENDERED_TURNS] authorized turns are actually
     * rendered by [interviewPrompt], so provenance is aggregated from that exact window and is
     * never truncated by a hard cap.
     */
    fun derivedProvenanceFor(
        history: List<InterviewTurn>,
        controller: LocalKnowledgeController?,
        referencedTurnIds: Collection<String> = emptyList(),
    ): DerivedProvenance {
        // Aggregate both the rendered window and every turn actually referenced by the resolved
        // topic summary/cross-turn context (which may be older than the rendered window). Only
        // authorized turns are eligible, so a revoked library invalidates derived state too.
        val authorized = authorizedHistory(history, controller)
        val renderedTurns = authorized.takeLast(INTERVIEW_PROMPT_RENDERED_TURNS)
        val referencedSet = referencedTurnIds.filter { it.isNotBlank() }.toSet()
        val referencedTurns = if (referencedSet.isEmpty()) emptyList() else {
            authorized.filter { turn -> turn.id in referencedSet }
        }
        val contributing = LinkedHashSet<InterviewTurn>()
        contributing.addAll(renderedTurns)
        contributing.addAll(referencedTurns)
        val sources = LinkedHashSet<KnowledgeSourceRef>()
        val libraryIds = LinkedHashSet<String>()
        for (turn in contributing) {
            turn.localKnowledgeSources.forEach { source -> sources.add(source) }
            turn.derivedKnowledgeSources.forEach { source -> sources.add(source) }
            libraryIds.addAll(turn.knowledgeLibraryIds)
        }
        if (sources.isEmpty() && libraryIds.isEmpty()) return DerivedProvenance()
        return DerivedProvenance(
            sources = sources.toList(),
            libraryIds = libraryIds.toSet(),
        )
    }
}

/**
 * AI-170: compatibility facade over [ConversationContextResolver]. The resolver handles
 * multi-turn / cross-turn / long / implicit / mixed-language follow-ups and topic lifecycle;
 * these helpers keep existing call sites and tests working with the same unified logic.
 */
internal object FollowUpContextResolver {
    private val normalizedEndPunctuation = charArrayOf('.', '!', '?', '。', '！', '？', ',', '，', ' ')

    private val contextRequiredChineseFollowUp = Regex(
        "^(?:还有吗|还有呢|然后呢|接下来呢|除此之外呢|别的呢|其他的呢|还有其他的吗|有什么问题吗|会有问题吗|能优化吗|还能优化吗|怎么优化呢|缺点呢|优点呢|复杂度呢|性能呢|细节呢|为什么这么选|为什么不用别的|为什么不用其他的)$",
    )

    private val contextRequiredEnglishFollowUp = Regex(
        "^(?:and\\s+then|anything\\s+else|what\\s+else|how\\s+about\\s+that|what\\s+about\\s+that|why\\s+that|details\\s+please)$",
        RegexOption.IGNORE_CASE,
    )

    fun isContextRequiredFollowUp(text: String): Boolean {
        val clean = text.substringAfterLast("\nQuestion: ").trim().trimEnd(*normalizedEndPunctuation)
        if (clean.isEmpty() || clean.length > 48) return false
        return contextRequiredChineseFollowUp.matches(clean) || contextRequiredEnglishFollowUp.matches(clean)
    }

    /** True when the question is a follow-up that relies on previous turn context to be answered accurately. */
    fun isShortFollowUp(text: String, hasConversationContext: Boolean = true): Boolean {
        val clean = text.substringAfterLast("\nQuestion: ").trim()
        if (clean.isEmpty()) return false
        // Keep the legacy context-required check (short utterances) and extend to the unified
        // resolver so long/implicit/cross-turn/English/mixed follow-ups are recognised too.
        if (isContextRequiredFollowUp(clean) && hasConversationContext) return true
        return ConversationContextResolver.looksLikeFollowUp(clean, hasConversationContext)
    }

    /**
     * Builds an augmented search query using the same resolved context as the answer prompt.
     */
    fun buildRetrievalQuery(question: String, lastTurn: InterviewTurn?): String {
        val clean = stripLocalKnowledgeReferenceBlocks(question.substringAfterLast("\nQuestion: ").trim())
        if (lastTurn == null) return clean
        val resolved = ConversationContextResolver.resolve(
            ConversationContextInput(
                sessionId = "legacy",
                currentQuestion = clean,
                authorizedHistory = listOf(lastTurn),
            ),
        )
        if (!resolved.isFollowUp && resolved.relation != QuestionRelation.UNCERTAIN) return clean
        val query = resolved.retrievalQuery
        if (query.isBlank()) return clean
        // Preserve the legacy contract that the previous topic and current question both appear.
        val previousTopic = stripLocalKnowledgeReferenceBlocks(
            lastTurn.question.substringAfterLast("\nQuestion: ").trim(),
        ).take(200)
        return when {
            query.contains(clean) && (previousTopic.isBlank() || query.contains(previousTopic)) -> query
            else -> sanitizeLegacyQuery("$previousTopic $query")
        }
    }

    /**
     * Builds explicit prompt context telling the model which prior turn a follow-up drills into,
     * with strict role separation between the interviewer, AI suggestions and candidate answers.
     */
    fun buildPromptFollowUpNote(question: String, lastTurn: InterviewTurn?): String {
        val clean = stripLocalKnowledgeReferenceBlocks(question.substringAfterLast("\nQuestion: ").trim())
        if (lastTurn == null || clean.isBlank()) return ""
        return ConversationContextResolver.buildLegacyFollowUpNote(clean, lastTurn)
    }

    private fun sanitizeLegacyQuery(value: String): String =
        ConversationContextResolver.sanitizeContextValue(value, 320)
}
