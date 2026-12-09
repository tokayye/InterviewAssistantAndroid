package com.interviewassistant.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal object TechnicalVocabularySeedLoader {
    const val ASSET_FILE_NAME: String = "technical_vocabulary_seed.json"

    fun loadFromAssets(context: Context): TechnicalVocabularySeedDocument {
        val raw = context.assets.open(ASSET_FILE_NAME).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        return parseSeedJson(raw)
    }

    fun parseSeedJson(rawJson: String): TechnicalVocabularySeedDocument {
        val bytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= TechnicalVocabularyLimits.MAX_JSON_BYTES) {
            "Seed vocabulary JSON exceeds size limit (${TechnicalVocabularyLimits.MAX_JSON_BYTES} bytes)"
        }
        val root = JSONObject(rawJson)
        val schemaVersion = root.optInt("schemaVersion", -1)
        require(schemaVersion == TechnicalVocabularyLimits.SCHEMA_VERSION) {
            "Unsupported seed vocabulary schemaVersion: $schemaVersion"
        }
        val purpose = TechnicalVocabularyValidator.sanitizeSingleLine(
            root.optString("purpose", ""),
            240,
        )
        val verificationNote = TechnicalVocabularyValidator.sanitizeSingleLine(
            root.optString("verificationNote", ""),
            400,
        )
        val sourceScope = root.optJSONObject("sourceScope")
        val collectedAt = sourceScope?.optString("collectedAt", "") ?: root.optString("collectedAt", "")
        val referenceUrls = buildList {
            val urls = sourceScope?.optJSONArray("referenceUrls") ?: root.optJSONArray("sources")
            if (urls != null) {
                for (i in 0 until urls.length()) {
                    val url = urls.optString(i).trim()
                    if (url.isNotEmpty()) add(url)
                }
            }
        }
        val domains = buildList {
            val arr = sourceScope?.optJSONArray("domains")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val domain = arr.optString(i).trim()
                    if (domain.isNotEmpty()) add(domain)
                }
            }
        }

        val termsArray = root.getJSONArray("terms")
        require(termsArray.length() <= TechnicalVocabularyLimits.MAX_SEED_ENTRIES) {
            "Seed vocabulary exceeds max entries (${TechnicalVocabularyLimits.MAX_SEED_ENTRIES})"
        }
        val seenTerms = HashSet<String>()
        val seenIds = HashSet<String>()
        val entries = ArrayList<TechnicalVocabularyEntry>(termsArray.length())

        for (index in 0 until termsArray.length()) {
            val item = termsArray.getJSONObject(index)
            val term = TechnicalVocabularyValidator.validateTerm(item.optString("term", ""))
                .getOrElse { throw IllegalArgumentException("Invalid seed term at index $index: ${it.message}") }
            val key = TechnicalVocabularyValidator.canonicalKey(term)
            require(seenTerms.add(key)) { "Duplicate seed term detected: $term" }

            val rawId = item.optString("id", "").trim()
            val id = if (rawId.isNotEmpty()) rawId else "builtin:${TechnicalVocabularyValidator.slugify(term)}"
            require(seenIds.add(id)) { "Duplicate seed id detected: $id" }

            val category = TechnicalVocabularyCategory.fromKey(item.optString("category", "custom"))
            val ambiguous = if (item.has("ambiguous")) {
                item.optBoolean("ambiguous", false)
            } else {
                TechnicalVocabularyValidator.isLikelyAmbiguousTerm(term)
            }
            val aliasesArray = item.optJSONArray("aliases")
            // Seed file intentionally keeps aliases empty; reject unexpected pre-populated aliases.
            require(aliasesArray == null || aliasesArray.length() == 0) {
                "Built-in seed term '$term' must not pre-populate unconfirmed aliases"
            }
            val note = TechnicalVocabularyValidator.sanitizeSingleLine(
                item.optString("note", ""),
                TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
            )

            entries.add(
                TechnicalVocabularyEntry(
                    id = id,
                    term = term,
                    category = category,
                    source = TechnicalVocabularySource.BUILTIN,
                    status = TechnicalVocabularyStatus.ACTIVE,
                    ambiguous = ambiguous,
                    aliases = emptyList(),
                    note = note,
                    updatedAtEpochMs = 0L,
                ),
            )
        }

        return TechnicalVocabularySeedDocument(
            schemaVersion = schemaVersion,
            purpose = purpose,
            verificationNote = verificationNote,
            collectedAt = collectedAt,
            referenceUrls = referenceUrls,
            domains = domains,
            entries = entries,
        )
    }
}

/**
 * App-private atomic local store for user vocabulary entries and built-in overrides.
 * Stored strictly under Context.filesDir/technical_vocabulary/ so it never touches
 * credentials, resumes, ADB keys, project library, or interview history.
 */
internal class TechnicalVocabularyStore(
    private val storageDir: File,
) {
    constructor(context: Context) : this(File(context.filesDir, DEFAULT_STORAGE_DIR))

    private val primaryFile: File get() = File(storageDir, PRIMARY_FILE_NAME)
    private val tempFile: File get() = File(storageDir, TEMP_FILE_NAME)
    private val backupFile: File get() = File(storageDir, BACKUP_FILE_NAME)

    fun loadOverlay(): TechnicalVocabularyOverlayLoadResult {
        if (!primaryFile.exists()) {
            return TechnicalVocabularyOverlayLoadResult(
                overlay = TechnicalVocabularyLocalOverlay(),
            )
        }

        val primaryAttempt = readOverlayFile(primaryFile)
        if (primaryAttempt.isSuccess) {
            return TechnicalVocabularyOverlayLoadResult(
                overlay = primaryAttempt.getOrThrow(),
            )
        }

        val primaryError = primaryAttempt.exceptionOrNull()?.message ?: "Unknown storage read error"
        if (backupFile.exists()) {
            val backupAttempt = readOverlayFile(backupFile)
            if (backupAttempt.isSuccess) {
                return TechnicalVocabularyOverlayLoadResult(
                    overlay = backupAttempt.getOrThrow(),
                    recoveredFromBackup = true,
                    primaryCorrupted = true,
                    warningMessage = "Primary vocabulary file was unreadable ($primaryError); loaded backup copy.",
                )
            }
        }

        return TechnicalVocabularyOverlayLoadResult(
            overlay = TechnicalVocabularyLocalOverlay(),
            recoveredFromBackup = false,
            primaryCorrupted = true,
            warningMessage = "Local vocabulary file could not be read ($primaryError); falling back to built-in seed without overwriting existing file.",
        )
    }

    fun saveOverlay(overlay: TechnicalVocabularyLocalOverlay): Result<Unit> {
        val validationError = validateOverlayBounds(overlay)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }

        val encoded = encodeOverlayJson(overlay)
        val payloadBytes = encoded.toByteArray(StandardCharsets.UTF_8)
        if (payloadBytes.size > TechnicalVocabularyLimits.MAX_JSON_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Vocabulary data exceeds storage limit (${TechnicalVocabularyLimits.MAX_JSON_BYTES} bytes)",
                ),
            )
        }

        return try {
            if (!storageDir.exists() && !storageDir.mkdirs()) {
                return Result.failure(IOException("Unable to create vocabulary directory"))
            }
            if (!storageDir.isDirectory) {
                return Result.failure(IOException("Vocabulary storage path is not a directory"))
            }

            // Write and fsync temp file before touching primary or backup.
            FileOutputStream(tempFile).use { output ->
                output.write(payloadBytes)
                output.flush()
                output.fd.sync()
            }

            // Preserve previous valid primary as backup before atomic swap.
            if (primaryFile.exists() && primaryFile.isFile) {
                runCatching {
                    Files.copy(
                        primaryFile.toPath(),
                        backupFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }

            try {
                Files.move(
                    tempFile.toPath(),
                    primaryFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: UnsupportedOperationException) {
                Files.move(
                    tempFile.toPath(),
                    primaryFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    primaryFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            Result.success(Unit)
        } catch (e: Exception) {
            runCatching { if (tempFile.exists()) tempFile.delete() }
            Result.failure(e)
        }
    }

    fun mergeEntries(
        seed: TechnicalVocabularySeedDocument,
        overlay: TechnicalVocabularyLocalOverlay,
    ): List<TechnicalVocabularyEntry> {
        val overrideById = overlay.builtInOverrides.associateBy { it.builtInId }
        val builtInKeys = HashSet<String>(seed.entries.size * 2)
        val merged = ArrayList<TechnicalVocabularyEntry>(seed.entries.size + overlay.userEntries.size)

        for (seedEntry in seed.entries) {
            builtInKeys.add(TechnicalVocabularyValidator.canonicalKey(seedEntry.term))
            val override = overrideById[seedEntry.id]
            if (override == null) {
                merged.add(seedEntry)
            } else {
                merged.add(
                    seedEntry.copy(
                        status = if (override.enabled) TechnicalVocabularyStatus.ACTIVE else TechnicalVocabularyStatus.DISABLED,
                        aliases = TechnicalVocabularyValidator.sanitizeAliases(override.aliases, seedEntry.term),
                        note = override.note?.let {
                            TechnicalVocabularyValidator.sanitizeSingleLine(it, TechnicalVocabularyLimits.MAX_NOTE_LENGTH)
                        } ?: seedEntry.note,
                        updatedAtEpochMs = override.updatedAtEpochMs,
                    ),
                )
            }
        }

        val seenUserKeys = HashSet<String>()
        for (userEntry in overlay.userEntries) {
            if (merged.size >= TechnicalVocabularyLimits.MAX_TOTAL_ENTRIES) break
            val cleanedTerm = TechnicalVocabularyValidator.validateTerm(userEntry.term).getOrNull() ?: continue
            val key = TechnicalVocabularyValidator.canonicalKey(cleanedTerm)
            if (key in builtInKeys || !seenUserKeys.add(key)) continue
            merged.add(
                userEntry.copy(
                    term = cleanedTerm,
                    source = TechnicalVocabularySource.USER,
                    status = if (userEntry.status == TechnicalVocabularyStatus.DISABLED) {
                        TechnicalVocabularyStatus.DISABLED
                    } else {
                        TechnicalVocabularyStatus.ACTIVE
                    },
                    aliases = TechnicalVocabularyValidator.sanitizeAliases(userEntry.aliases, cleanedTerm),
                    note = TechnicalVocabularyValidator.sanitizeSingleLine(
                        userEntry.note,
                        TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
                    ),
                ),
            )
        }
        return merged
    }

    private fun readOverlayFile(file: File): Result<TechnicalVocabularyLocalOverlay> {
        return try {
            val length = file.length()
            if (length > TechnicalVocabularyLimits.MAX_JSON_BYTES) {
                return Result.failure(
                    IllegalArgumentException("Overlay file exceeds size limit ($length bytes)"),
                )
            }
            val raw = file.readText(StandardCharsets.UTF_8)
            Result.success(decodeOverlayJson(raw))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val DEFAULT_STORAGE_DIR: String = "technical_vocabulary"
        const val PRIMARY_FILE_NAME: String = "vocabulary_v1.json"
        private const val TEMP_FILE_NAME: String = "vocabulary_v1.json.tmp"
        private const val BACKUP_FILE_NAME: String = "vocabulary_v1.json.bak"

        fun validateOverlayBounds(overlay: TechnicalVocabularyLocalOverlay): String? {
            if (overlay.schemaVersion != TechnicalVocabularyLimits.SCHEMA_VERSION) {
                return "Unsupported vocabulary schemaVersion: ${overlay.schemaVersion}"
            }
            if (overlay.userEntries.size > TechnicalVocabularyLimits.MAX_USER_ENTRIES) {
                return "User entries exceed limit (${TechnicalVocabularyLimits.MAX_USER_ENTRIES})"
            }
            if (overlay.builtInOverrides.size > TechnicalVocabularyLimits.MAX_SEED_ENTRIES) {
                return "Built-in overrides exceed limit (${TechnicalVocabularyLimits.MAX_SEED_ENTRIES})"
            }
            val seenUserTerms = HashSet<String>()
            for (entry in overlay.userEntries) {
                val termResult = TechnicalVocabularyValidator.validateTerm(entry.term)
                if (termResult.isFailure) {
                    return "Invalid user term '${entry.term}': ${termResult.exceptionOrNull()?.message}"
                }
                val key = TechnicalVocabularyValidator.canonicalKey(termResult.getOrThrow())
                if (!seenUserTerms.add(key)) {
                    return "Duplicate user term: ${termResult.getOrThrow()}"
                }
                if (entry.aliases.size > TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM) {
                    return "Aliases exceed limit (${TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM}) for '${entry.term}'"
                }
            }
            for (override in overlay.builtInOverrides) {
                if (override.builtInId.isBlank()) {
                    return "Built-in override id cannot be empty"
                }
                if (override.aliases.size > TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM) {
                    return "Aliases exceed limit (${TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM}) for '${override.builtInId}'"
                }
            }
            return null
        }

        fun encodeOverlayJson(overlay: TechnicalVocabularyLocalOverlay): String {
            val root = JSONObject()
            root.put("schemaVersion", overlay.schemaVersion)
            root.put("updatedAtEpochMs", overlay.updatedAtEpochMs)

            val overridesArray = JSONArray()
            overlay.builtInOverrides.forEach { override ->
                overridesArray.put(
                    JSONObject().apply {
                        put("builtInId", override.builtInId)
                        put("enabled", override.enabled)
                        put("aliases", encodeAliases(override.aliases))
                        if (override.note != null) {
                            put("note", override.note)
                        }
                        put("updatedAtEpochMs", override.updatedAtEpochMs)
                    },
                )
            }
            root.put("builtInOverrides", overridesArray)

            val userArray = JSONArray()
            overlay.userEntries.forEach { entry ->
                userArray.put(
                    JSONObject().apply {
                        put("id", entry.id)
                        put("term", entry.term)
                        put("category", entry.category.key)
                        put("status", entry.status.key)
                        put("ambiguous", entry.ambiguous)
                        put("aliases", encodeAliases(entry.aliases))
                        put("note", entry.note)
                        put("updatedAtEpochMs", entry.updatedAtEpochMs)
                    },
                )
            }
            root.put("userEntries", userArray)
            return root.toString(2)
        }

        fun decodeOverlayJson(rawJson: String): TechnicalVocabularyLocalOverlay {
            val bytes = rawJson.toByteArray(StandardCharsets.UTF_8)
            require(bytes.size <= TechnicalVocabularyLimits.MAX_JSON_BYTES) {
                "Vocabulary JSON exceeds size limit (${TechnicalVocabularyLimits.MAX_JSON_BYTES} bytes)"
            }
            val root = JSONObject(rawJson)
            val schemaVersion = root.optInt("schemaVersion", -1)
            require(schemaVersion == TechnicalVocabularyLimits.SCHEMA_VERSION) {
                "Unsupported vocabulary schemaVersion: $schemaVersion"
            }
            val updatedAtEpochMs = root.optLong("updatedAtEpochMs", 0L)

            val overridesArray = root.optJSONArray("builtInOverrides") ?: JSONArray()
            require(overridesArray.length() <= TechnicalVocabularyLimits.MAX_SEED_ENTRIES) {
                "Built-in overrides exceed limit (${TechnicalVocabularyLimits.MAX_SEED_ENTRIES})"
            }
            val builtInOverrides = ArrayList<TechnicalVocabularyBuiltInOverride>(overridesArray.length())
            val seenBuiltInIds = HashSet<String>()
            for (i in 0 until overridesArray.length()) {
                val obj = overridesArray.getJSONObject(i)
                val builtInId = obj.optString("builtInId", "").trim()
                if (builtInId.isEmpty() || !seenBuiltInIds.add(builtInId)) continue
                val enabled = obj.optBoolean("enabled", true)
                val aliases = decodeAliases(obj.optJSONArray("aliases"))
                val note = if (obj.has("note") && !obj.isNull("note")) {
                    TechnicalVocabularyValidator.sanitizeSingleLine(
                        obj.optString("note", ""),
                        TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
                    )
                } else {
                    null
                }
                builtInOverrides.add(
                    TechnicalVocabularyBuiltInOverride(
                        builtInId = builtInId,
                        enabled = enabled,
                        aliases = aliases,
                        note = note,
                        updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                    ),
                )
            }

            val userArray = root.optJSONArray("userEntries") ?: JSONArray()
            require(userArray.length() <= TechnicalVocabularyLimits.MAX_USER_ENTRIES) {
                "User entries exceed limit (${TechnicalVocabularyLimits.MAX_USER_ENTRIES})"
            }
            val userEntries = ArrayList<TechnicalVocabularyEntry>(userArray.length())
            val seenUserKeys = HashSet<String>()
            for (i in 0 until userArray.length()) {
                val obj = userArray.getJSONObject(i)
                val term = TechnicalVocabularyValidator.validateTerm(obj.optString("term", "")).getOrElse {
                    throw IllegalArgumentException("Invalid stored user term at index $i: ${it.message}")
                }
                val key = TechnicalVocabularyValidator.canonicalKey(term)
                if (!seenUserKeys.add(key)) continue
                val id = obj.optString("id", "").trim().ifEmpty { "user:${UUID.randomUUID()}" }
                val category = TechnicalVocabularyCategory.fromKey(obj.optString("category", "custom"))
                val status = when (TechnicalVocabularyStatus.fromKey(obj.optString("status", "active"))) {
                    TechnicalVocabularyStatus.DISABLED -> TechnicalVocabularyStatus.DISABLED
                    else -> TechnicalVocabularyStatus.ACTIVE
                }
                val ambiguous = obj.optBoolean("ambiguous", TechnicalVocabularyValidator.isLikelyAmbiguousTerm(term))
                val aliases = TechnicalVocabularyValidator.sanitizeAliases(
                    decodeAliases(obj.optJSONArray("aliases")),
                    term,
                )
                val note = TechnicalVocabularyValidator.sanitizeSingleLine(
                    obj.optString("note", ""),
                    TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
                )
                userEntries.add(
                    TechnicalVocabularyEntry(
                        id = id,
                        term = term,
                        category = category,
                        source = TechnicalVocabularySource.USER,
                        status = status,
                        ambiguous = ambiguous,
                        aliases = aliases,
                        note = note,
                        updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                    ),
                )
            }

            return TechnicalVocabularyLocalOverlay(
                schemaVersion = schemaVersion,
                builtInOverrides = builtInOverrides,
                userEntries = userEntries,
                updatedAtEpochMs = updatedAtEpochMs,
            )
        }

        internal fun encodeAliases(aliases: List<TechnicalVocabularyAlias>): JSONArray {
            val array = JSONArray()
            aliases.take(TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM).forEach { alias ->
                array.put(
                    JSONObject().apply {
                        put("text", alias.text)
                        put("matchKind", alias.matchKind.key)
                        put("confirmedByUser", alias.confirmedByUser)
                        put("requiresTechnicalContext", alias.requiresTechnicalContext)
                    },
                )
            }
            return array
        }

        internal fun decodeAliases(array: JSONArray?): List<TechnicalVocabularyAlias> {
            if (array == null) return emptyList()
            val limit = minOf(array.length(), TechnicalVocabularyLimits.MAX_ALIASES_PER_TERM)
            val result = ArrayList<TechnicalVocabularyAlias>(limit)
            for (i in 0 until limit) {
                val obj = array.optJSONObject(i) ?: continue
                val text = obj.optString("text", "").trim()
                if (text.length < TechnicalVocabularyLimits.MIN_ALIAS_LENGTH) continue
                val matchKind = AliasMatchKind.fromKey(obj.optString("matchKind", "exact_spelling"))
                val confirmedByUser = obj.optBoolean("confirmedByUser", false)
                val requiresContext = if (matchKind == AliasMatchKind.PHONETIC_OR_FUZZY) {
                    true
                } else {
                    obj.optBoolean("requiresTechnicalContext", false)
                }
                result.add(
                    TechnicalVocabularyAlias(
                        text = TechnicalVocabularyValidator.sanitizeSingleLine(
                            text,
                            TechnicalVocabularyLimits.MAX_ALIAS_LENGTH,
                        ),
                        matchKind = matchKind,
                        confirmedByUser = confirmedByUser,
                        requiresTechnicalContext = requiresContext,
                    ),
                )
            }
            return result
        }
    }
}

/**
 * Bounded JSON import/export codec.
 * Always requires previewing and explicit user confirmation before writing to storage,
 * and operates strictly on in-memory strings (no arbitrary filesystem paths).
 */
internal object TechnicalVocabularyTransferCodec {
    const val FORMAT_IDENTIFIER: String = "interview_assistant_technical_vocabulary"

    fun exportToJson(
        overlay: TechnicalVocabularyLocalOverlay,
        exportedAtEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject()
        root.put("format", FORMAT_IDENTIFIER)
        root.put("schemaVersion", TechnicalVocabularyLimits.SCHEMA_VERSION)
        root.put("exportedAtEpochMs", exportedAtEpochMs)
        root.put("scope", "local_user_vocabulary_and_overrides_only")

        val overrides = JSONArray()
        overlay.builtInOverrides.forEach { override ->
            overrides.put(
                JSONObject().apply {
                    put("builtInId", override.builtInId)
                    put("enabled", override.enabled)
                    put("aliases", TechnicalVocabularyStore.encodeAliases(override.aliases.filter { it.confirmedByUser }))
                    if (override.note != null) put("note", override.note)
                },
            )
        }
        root.put("builtInOverrides", overrides)

        val userEntries = JSONArray()
        overlay.userEntries.forEach { entry ->
            userEntries.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("term", entry.term)
                    put("category", entry.category.key)
                    put("status", entry.status.key)
                    put("ambiguous", entry.ambiguous)
                    put("aliases", TechnicalVocabularyStore.encodeAliases(entry.aliases.filter { it.confirmedByUser }))
                    put("note", entry.note)
                },
            )
        }
        root.put("userEntries", userEntries)
        return root.toString(2)
    }

    fun previewImport(
        rawJson: String,
        seed: TechnicalVocabularySeedDocument,
        currentOverlay: TechnicalVocabularyLocalOverlay,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<TechnicalVocabularyImportPreview> {
        val payloadBytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        if (payloadBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Import JSON is empty"))
        }
        if (payloadBytes.size > TechnicalVocabularyLimits.MAX_JSON_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Import JSON exceeds size limit (${TechnicalVocabularyLimits.MAX_JSON_BYTES} bytes)",
                ),
            )
        }

        val root = try {
            JSONObject(rawJson)
        } catch (e: JSONException) {
            return Result.failure(IllegalArgumentException("Invalid JSON format: ${e.message}"))
        }

        val format = root.optString("format", "")
        if (format.isNotEmpty() && format != FORMAT_IDENTIFIER) {
            return Result.failure(IllegalArgumentException("Unsupported vocabulary export format: $format"))
        }

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion != TechnicalVocabularyLimits.SCHEMA_VERSION) {
            return Result.failure(IllegalArgumentException("Unsupported schemaVersion: $schemaVersion"))
        }

        val seedById = seed.entries.associateBy { it.id }
        val seedByKey = seed.entries.associateBy { TechnicalVocabularyValidator.canonicalKey(it.term) }
        val existingOverrides = currentOverlay.builtInOverrides.associateBy { it.builtInId }.toMutableMap()
        val existingUserByKey = currentOverlay.userEntries
            .associateBy { TechnicalVocabularyValidator.canonicalKey(it.term) }
            .toMutableMap()

        val newUserEntries = ArrayList<TechnicalVocabularyEntry>()
        val updatedUserEntries = ArrayList<TechnicalVocabularyEntry>()
        val updatedBuiltInOverrides = ArrayList<TechnicalVocabularyBuiltInOverride>()
        val skippedItems = ArrayList<TechnicalVocabularyImportSkippedItem>()
        val warnings = ArrayList<String>()

        val overridesArray = root.optJSONArray("builtInOverrides")
        if (overridesArray != null) {
            if (overridesArray.length() > TechnicalVocabularyLimits.MAX_SEED_ENTRIES) {
                warnings.add(
                    "Built-in overrides truncated to ${TechnicalVocabularyLimits.MAX_SEED_ENTRIES} entries.",
                )
            }
            val limit = minOf(overridesArray.length(), TechnicalVocabularyLimits.MAX_SEED_ENTRIES)
            for (i in 0 until limit) {
                val obj = overridesArray.optJSONObject(i)
                if (obj == null) {
                    skippedItems.add(TechnicalVocabularyImportSkippedItem("builtInOverrides[$i]", "Not a JSON object"))
                    continue
                }
                val builtInId = obj.optString("builtInId", "").trim()
                val seedEntry = seedById[builtInId]
                if (seedEntry == null) {
                    skippedItems.add(
                        TechnicalVocabularyImportSkippedItem(
                            builtInId.ifEmpty { "builtInOverrides[$i]" },
                            "Unknown built-in term id",
                        ),
                    )
                    continue
                }
                val enabled = obj.optBoolean("enabled", true)
                val parsedAliases = TechnicalVocabularyValidator.sanitizeAliases(
                    TechnicalVocabularyStore.decodeAliases(obj.optJSONArray("aliases")),
                    seedEntry.term,
                )
                val unconfirmedDropped = parsedAliases.count { !it.confirmedByUser }
                if (unconfirmedDropped > 0) {
                    warnings.add("Skipped $unconfirmedDropped unconfirmed alias(es) on '${seedEntry.term}'.")
                }
                val confirmedAliases = parsedAliases.filter { it.confirmedByUser }
                val note = if (obj.has("note") && !obj.isNull("note")) {
                    TechnicalVocabularyValidator.sanitizeSingleLine(
                        obj.optString("note", ""),
                        TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
                    )
                } else {
                    existingOverrides[builtInId]?.note
                }
                val override = TechnicalVocabularyBuiltInOverride(
                    builtInId = builtInId,
                    enabled = enabled,
                    aliases = confirmedAliases,
                    note = note,
                    updatedAtEpochMs = nowEpochMs,
                )
                existingOverrides[builtInId] = override
                updatedBuiltInOverrides.add(override)
            }
        }

        val userArray = root.optJSONArray("userEntries")
        if (userArray != null) {
            if (userArray.length() > TechnicalVocabularyLimits.MAX_USER_ENTRIES) {
                warnings.add(
                    "User entries in import exceed limit (${TechnicalVocabularyLimits.MAX_USER_ENTRIES}); extra entries will be skipped.",
                )
            }
            for (i in 0 until userArray.length()) {
                val obj = userArray.optJSONObject(i)
                if (obj == null) {
                    skippedItems.add(TechnicalVocabularyImportSkippedItem("userEntries[$i]", "Not a JSON object"))
                    continue
                }
                val rawTerm = obj.optString("term", "")
                val validatedResult = TechnicalVocabularyValidator.validateTerm(rawTerm)
                if (validatedResult.isFailure) {
                    skippedItems.add(
                        TechnicalVocabularyImportSkippedItem(
                            rawTerm.ifBlank { "userEntries[$i]" },
                            validatedResult.exceptionOrNull()?.message ?: "Invalid term",
                        ),
                    )
                    continue
                }
                val validatedTerm = validatedResult.getOrThrow()
                val key = TechnicalVocabularyValidator.canonicalKey(validatedTerm)
                if (key in seedByKey) {
                    skippedItems.add(
                        TechnicalVocabularyImportSkippedItem(
                            validatedTerm,
                            "Matches built-in term; edit built-in override instead",
                        ),
                    )
                    continue
                }
                val existing = existingUserByKey[key]
                if (existing == null && existingUserByKey.size >= TechnicalVocabularyLimits.MAX_USER_ENTRIES) {
                    skippedItems.add(
                        TechnicalVocabularyImportSkippedItem(
                            validatedTerm,
                            "Reached max user entries limit (${TechnicalVocabularyLimits.MAX_USER_ENTRIES})",
                        ),
                    )
                    continue
                }
                val category = TechnicalVocabularyCategory.fromKey(obj.optString("category", "custom"))
                val status = when (TechnicalVocabularyStatus.fromKey(obj.optString("status", "active"))) {
                    TechnicalVocabularyStatus.DISABLED -> TechnicalVocabularyStatus.DISABLED
                    else -> TechnicalVocabularyStatus.ACTIVE
                }
                val ambiguous = obj.optBoolean(
                    "ambiguous",
                    TechnicalVocabularyValidator.isLikelyAmbiguousTerm(validatedTerm),
                )
                val parsedAliases = TechnicalVocabularyValidator.sanitizeAliases(
                    TechnicalVocabularyStore.decodeAliases(obj.optJSONArray("aliases")),
                    validatedTerm,
                )
                val unconfirmedDropped = parsedAliases.count { !it.confirmedByUser }
                if (unconfirmedDropped > 0) {
                    warnings.add("Skipped $unconfirmedDropped unconfirmed alias(es) on '$validatedTerm'.")
                }
                val confirmedAliases = parsedAliases.filter { it.confirmedByUser }
                val note = TechnicalVocabularyValidator.sanitizeSingleLine(
                    obj.optString("note", ""),
                    TechnicalVocabularyLimits.MAX_NOTE_LENGTH,
                )
                val entry = TechnicalVocabularyEntry(
                    id = existing?.id ?: "user:${TechnicalVocabularyValidator.slugify(validatedTerm)}-${UUID.randomUUID().toString().take(8)}",
                    term = validatedTerm,
                    category = category,
                    source = TechnicalVocabularySource.USER,
                    status = status,
                    ambiguous = ambiguous,
                    aliases = confirmedAliases,
                    note = note,
                    updatedAtEpochMs = nowEpochMs,
                )
                existingUserByKey[key] = entry
                if (existing == null) {
                    newUserEntries.add(entry)
                } else {
                    updatedUserEntries.add(entry)
                }
            }
        }

        if (overridesArray == null && userArray == null) {
            return Result.failure(
                IllegalArgumentException("Import JSON must contain 'userEntries' or 'builtInOverrides'"),
            )
        }

        val resultingOverlay = TechnicalVocabularyLocalOverlay(
            schemaVersion = TechnicalVocabularyLimits.SCHEMA_VERSION,
            builtInOverrides = existingOverrides.values.sortedBy { it.builtInId },
            userEntries = existingUserByKey.values.sortedBy { TechnicalVocabularyValidator.canonicalKey(it.term) },
            updatedAtEpochMs = nowEpochMs,
        )
        return Result.success(
            TechnicalVocabularyImportPreview(
                sourceSchemaVersion = schemaVersion,
                newUserEntries = newUserEntries,
                updatedUserEntries = updatedUserEntries,
                updatedBuiltInOverrides = updatedBuiltInOverrides,
                skippedItems = skippedItems,
                warnings = warnings,
                resultingOverlay = resultingOverlay,
            ),
        )
    }
}
