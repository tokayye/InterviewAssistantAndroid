package com.interviewassistant.android

/** Conservative offline spelling fixes for common spoken technical terms. */
internal fun normalizeTechnicalTerms(
    text: String,
    contextHints: String = "",
    vocabularyEntries: List<TechnicalVocabularyEntry> = emptyList(),
): String {
    return TechnicalVocabularyIntegration.normalizeWithOptionalLegacy(
        text = text,
        entries = vocabularyEntries,
        contextHints = contextHints,
        legacyNormalizer = ::normalizeLegacyTechnicalTerms,
    ).suggestedText
}

private fun normalizeLegacyTechnicalTerms(text: String, contextHints: String): String {
    val hasMySqlContext = Regex("(?i)(?<![A-Za-z0-9_])mysql(?![A-Za-z0-9_])")
        .containsMatchIn(contextHints)
    val hasSpringBootContext = Regex("(?i)(?<![A-Za-z0-9_])spring[ -]?boot(?![A-Za-z0-9_])")
        .containsMatchIn(contextHints)
    val technicalCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:redis|jwt|spring[ -]?boot|sql|database|数据库|查询|区别|差异|不同|对比)(?![A-Za-z0-9_])",
    )
    val termPattern = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:my[ -]+circlecle|my[ -]+circle|my[ -]+sequel|my[ -]+sql|read[ -]?this|radis|spring[ -]?bot|spring[ -]?boot|mysql|redis|jwt)(?![A-Za-z0-9_])",
    )

    return termPattern.replace(text) { match ->
        val sentenceStart = text.lastIndexOfAny(
            charArrayOf('。', '.', '!', '?', '！', '？', ';', '；', '\n'),
            match.range.first - 1,
        ) + 1
        val sentenceEnd = text.indexOfAny(
            charArrayOf('。', '.', '!', '?', '！', '？', ';', '；', '\n'),
            match.range.last + 1,
        ).let { if (it < 0) text.length else it }
        val hasTechnicalCueNearby = technicalCue.findAll(text.substring(sentenceStart, sentenceEnd)).any { cue ->
            val cueStart = sentenceStart + cue.range.first
            val cueEnd = sentenceStart + cue.range.last
            (cueEnd < match.range.first || cueStart > match.range.last) &&
                minOf(kotlin.math.abs(match.range.first - cueEnd), kotlin.math.abs(cueStart - match.range.last)) <= 28
        }
        when (match.value.lowercase()) {
            "my circlecle", "my circle", "my sequel", "my-sequel", "my sql", "my-sql" ->
                if (hasMySqlContext && hasTechnicalCueNearby) "MySQL" else match.value
            "springbot", "spring bot", "spring-bot", "springboot", "spring boot", "spring-boot" ->
                if (hasSpringBootContext && hasTechnicalCueNearby) "Spring Boot" else match.value
            "radis", "read this" -> if (hasRedisContext(contextHints) && hasTechnicalCueNearby) "Redis" else match.value
            "mysql" -> "MySQL"
            "redis" -> "Redis"
            "jwt" -> "JWT"
            else -> match.value
        }
    }
}

private fun hasRedisContext(contextHints: String): Boolean = Regex(
    "(?i)(?<![A-Za-z0-9_])redis(?![A-Za-z0-9_])",
).containsMatchIn(contextHints)
