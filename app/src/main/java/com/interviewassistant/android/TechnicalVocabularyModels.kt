package com.interviewassistant.android

import java.util.Locale

internal object TechnicalVocabularyLimits {
    const val SCHEMA_VERSION: Int = 1
    const val MAX_SEED_ENTRIES: Int = 300
    const val MAX_USER_ENTRIES: Int = 500
    const val MAX_TOTAL_ENTRIES: Int = 800
    const val MAX_PENDING_CANDIDATES: Int = 80
    const val MAX_EXTRACTION_CANDIDATES: Int = 40
    const val MAX_ALIASES_PER_TERM: Int = 12
    const val MIN_ALIAS_LENGTH: Int = 2
    const val MAX_TERM_LENGTH: Int = 64
    const val MAX_ALIAS_LENGTH: Int = 64
    const val MAX_NOTE_LENGTH: Int = 160
    const val MAX_JSON_BYTES: Int = 512 * 1024
    const val MAX_EXTRACTION_INPUT_CHARS: Int = 60_000
}

internal enum class TechnicalVocabularyCategory(val key: String) {
    AI("ai"),
    BACKEND("backend"),
    CLOUD("cloud"),
    DATABASE("database"),
    FRONTEND("frontend"),
    MOBILE("mobile"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromKey(raw: String?): TechnicalVocabularyCategory =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: CUSTOM
    }
}

internal enum class TechnicalVocabularySource(val key: String) {
    BUILTIN("builtin"),
    USER("user"),
    MATERIAL_CANDIDATE("material_candidate"),
    ;

    companion object {
        fun fromKey(raw: String?): TechnicalVocabularySource =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: USER
    }
}

internal enum class TechnicalVocabularyStatus(val key: String) {
    ACTIVE("active"),
    DISABLED("disabled"),
    PENDING_CONFIRMATION("pending_confirmation"),
    ;

    companion object {
        fun fromKey(raw: String?): TechnicalVocabularyStatus =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: ACTIVE
    }
}

internal enum class AliasMatchKind(val key: String) {
    EXACT_SPELLING("exact_spelling"),
    PHONETIC_OR_FUZZY("phonetic_or_fuzzy"),
    ;

    companion object {
        fun fromKey(raw: String?): AliasMatchKind =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: EXACT_SPELLING
    }
}

internal data class TechnicalVocabularyAlias(
    val text: String,
    val matchKind: AliasMatchKind = AliasMatchKind.EXACT_SPELLING,
    val confirmedByUser: Boolean = false,
    val requiresTechnicalContext: Boolean = matchKind == AliasMatchKind.PHONETIC_OR_FUZZY,
) {
    fun isEligibleForMatching(): Boolean {
        val cleaned = text.trim()
        if (!confirmedByUser || cleaned.length < TechnicalVocabularyLimits.MIN_ALIAS_LENGTH) {
            return false
        }
        // Phonetic or fuzzy aliases must always stay gated by same-sentence technical context.
        if (matchKind == AliasMatchKind.PHONETIC_OR_FUZZY && !requiresTechnicalContext) {
            return false
        }
        return true
    }
}

internal data class TechnicalVocabularyEntry(
    val id: String,
    val term: String,
    val category: TechnicalVocabularyCategory,
    val source: TechnicalVocabularySource,
    val status: TechnicalVocabularyStatus,
    val ambiguous: Boolean = false,
    val aliases: List<TechnicalVocabularyAlias> = emptyList(),
    val note: String = "",
    val updatedAtEpochMs: Long = 0L,
) {
    val isBuiltIn: Boolean get() = source == TechnicalVocabularySource.BUILTIN
    val isDeletable: Boolean get() = source != TechnicalVocabularySource.BUILTIN
    val isActive: Boolean get() = status == TechnicalVocabularyStatus.ACTIVE
    val isDisabled: Boolean get() = status == TechnicalVocabularyStatus.DISABLED
    val isPendingConfirmation: Boolean get() = status == TechnicalVocabularyStatus.PENDING_CONFIRMATION
    val confirmedAliases: List<TechnicalVocabularyAlias>
        get() = aliases.filter { it.isEligibleForMatching() }
}

internal data class TechnicalVocabularySeedDocument(
    val schemaVersion: Int,
    val purpose: String,
    val verificationNote: String,
    val collectedAt: String,
    val referenceUrls: List<String>,
    val domains: List<String>,
    val entries: List<TechnicalVocabularyEntry>,
)

internal data class TechnicalVocabularyBuiltInOverride(
    val builtInId: String,
    val enabled: Boolean = true,
    val aliases: List<TechnicalVocabularyAlias> = emptyList(),
    val note: String? = null,
    val updatedAtEpochMs: Long = 0L,
)

internal data class TechnicalVocabularyLocalOverlay(
    val schemaVersion: Int = TechnicalVocabularyLimits.SCHEMA_VERSION,
    val builtInOverrides: List<TechnicalVocabularyBuiltInOverride> = emptyList(),
    val userEntries: List<TechnicalVocabularyEntry> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
)

internal data class TechnicalVocabularyOverlayLoadResult(
    val overlay: TechnicalVocabularyLocalOverlay,
    val recoveredFromBackup: Boolean = false,
    val primaryCorrupted: Boolean = false,
    val warningMessage: String? = null,
)

internal data class TechnicalVocabularyCandidate(
    val id: String,
    val term: String,
    val suggestedCategory: TechnicalVocabularyCategory,
    val evidenceSnippet: String,
    val ambiguous: Boolean = TechnicalVocabularyValidator.isLikelyAmbiguousTerm(term),
    val status: TechnicalVocabularyStatus = TechnicalVocabularyStatus.PENDING_CONFIRMATION,
)

internal data class TechnicalVocabularyImportSkippedItem(
    val rawLabel: String,
    val reason: String,
)

internal data class TechnicalVocabularyImportPreview(
    val sourceSchemaVersion: Int,
    val newUserEntries: List<TechnicalVocabularyEntry>,
    val updatedUserEntries: List<TechnicalVocabularyEntry>,
    val updatedBuiltInOverrides: List<TechnicalVocabularyBuiltInOverride>,
    val skippedItems: List<TechnicalVocabularyImportSkippedItem>,
    val warnings: List<String>,
    val resultingOverlay: TechnicalVocabularyLocalOverlay,
) {
    val totalApplicableChanges: Int
        get() = newUserEntries.size + updatedUserEntries.size + updatedBuiltInOverrides.size
}

internal object TechnicalVocabularyValidator {
    private val controlCharsRegex = Regex("[\\p{Cc}\\p{Cf}]")
    private val whitespaceRegex = Regex("\\s+")
    private val slugReplaceRegex = Regex("[^a-z0-9]+")

    private val knownAmbiguousLowercase = setOf(
        "ai", "rag", "agent", "embedding", "transformer", "attention", "whisper", "gemini", "claude",
        "gc", "spring", "maven", "hibernate", "flask", "go", "rust", "rest",
        "pod", "deployment", "ingress", "service", "secret", "helm", "git", "consul", "sentinel",
        "acid", "wal", "sql",
        "react", "vue", "dom",
        "flow", "room", "lifecycle",
        "read", "this", "map", "set", "list", "lock", "key", "node", "edge", "graph", "tree",
        "spark", "storm", "hive", "swift", "dart", "ruby", "perl", "echo", "gin", "fiber", "actix",
        "expo", "next", "nuxt", "nest", "prisma", "drizzle", "turbo", "bun", "deno",
    )

    fun sanitizeSingleLine(raw: String, maxLength: Int): String {
        val noControl = controlCharsRegex.replace(raw, " ")
        val collapsed = whitespaceRegex.replace(noControl, " ").trim()
        return if (collapsed.length <= maxLength) collapsed else collapsed.take(maxLength).trimEnd()
    }

    fun canonicalKey(term: String): String =
        sanitizeSingleLine(term, TechnicalVocabularyLimits.MAX_TERM_LENGTH).lowercase(Locale.ROOT)

    fun slugify(term: String): String {
        val expanded = term.trim().lowercase(Locale.ROOT)
            .replace("+", "-plus-")
            .replace("#", "-sharp-")
        val slug = slugReplaceRegex.replace(expanded, "-").trim('-')
        return slug.ifEmpty { "term" }
    }

    fun validateTerm(rawTerm: String): Result<String> {
        val rawTrimmed = rawTerm.trim()
        if (rawTrimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Term cannot be empty"))
        }
        if (rawTrimmed.length > TechnicalVocabularyLimits.MAX_TERM_LENGTH) {
            return Result.failure(
                IllegalArgumentException("Term exceeds max length (${TechnicalVocabularyLimits.MAX_TERM_LENGTH})"),
            )
        }
        val cleaned = sanitizeSingleLine(rawTrimmed, TechnicalVocabularyLimits.MAX_TERM_LENGTH)
        if (cleaned.length < 2) {
            return Result.failure(IllegalArgumentException("Term must be at least 2 characters"))
        }
        return Result.success(cleaned)
    }

    fun validateAlias(rawAlias: String, canonicalTerm: String): Result<String> {
        val rawTrimmed = rawAlias.trim()
        if (rawTrimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Alias cannot be empty"))
        }
        if (rawTrimmed.length > TechnicalVocabularyLimits.MAX_ALIAS_LENGTH) {
            return Result.failure(
                IllegalArgumentException("Alias exceeds max length (${TechnicalVocabularyLimits.MAX_ALIAS_LENGTH})"),
            )
        }
        val cleaned = sanitizeSingleLine(rawTrimmed, TechnicalVocabularyLimits.MAX_ALIAS_LENGTH)
        if (cleaned.length < TechnicalVocabularyLimits.MIN_ALIAS_LENGTH) {
            return Result.failure(
                IllegalArgumentException("Alias must be at least ${TechnicalVocabularyLimits.MIN_ALIAS_LENGTH} characters"),
            )
        }
        if (canonicalKey(cleaned) == canonicalKey(canonicalTerm)) {
            return Result.failure(IllegalArgumentException("Alias must differ from the canonical term"))
        }
        return Result.success(cleaned)
    }

    fun sanitizeAliases(
        aliases: List<TechnicalVocabularyAlias>,
        canonicalTerm: String,
    ): List<TechnicalVocabularyAlias> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<TechnicalVocabularyAlias>()
        for (alias in aliases) {
            if (result.size >= TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM) break
            val validated = validateAlias(alias.text, canonicalTerm).getOrNull() ?: continue
            val key = canonicalKey(validated)
            if (!seen.add(key)) continue
            val normalizedRequiresContext = when (alias.matchKind) {
                AliasMatchKind.PHONETIC_OR_FUZZY -> true
                AliasMatchKind.EXACT_SPELLING -> alias.requiresTechnicalContext || isLikelyAmbiguousTerm(validated)
            }
            result.add(
                alias.copy(
                    text = validated,
                    requiresTechnicalContext = normalizedRequiresContext,
                ),
            )
        }
        return result
    }

    fun isLikelyAmbiguousTerm(term: String): Boolean {
        val normalized = canonicalKey(term)
        if (normalized in knownAmbiguousLowercase) return true
        // Single short ordinary-looking English word (<= 4 ASCII letters, no digits/symbols)
        if (normalized.length <= 4 && normalized.all { it in 'a'..'z' }) {
            return normalized in setOf(
                "go", "rust", "room", "flow", "rest", "acid", "pod", "git", "helm", "vue", "dom", "rag", "ai", "wal", "sql",
            )
        }
        return false
    }
}
