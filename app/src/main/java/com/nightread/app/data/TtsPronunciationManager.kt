package com.nightread.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class TtsPronunciationRule(
    val id: String = UUID.randomUUID().toString(),
    val pattern: String,
    val replacement: String,
    val matchWholeWord: Boolean = true,
    val ignoreCase: Boolean = true,
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

object TtsPronunciationManager {

    private const val RULES_FILE_NAME = "tts_pronunciation_rules.json"
    private const val SYNC_META_PREFS = "tts_sync_meta"
    private const val KEY_DELETED_RULES = "deleted_rules_json"
    private const val KEY_LAST_MODIFIED = "tts_dict_last_modified"
    private const val TOMBSTONE_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L
    private val lock = Any()
    @Volatile
    private var cachedRules: List<TtsPronunciationRule>? = null

    fun getRules(context: Context): List<TtsPronunciationRule> {
        cachedRules?.let { return it }
        synchronized(lock) {
            cachedRules?.let { return it }
            val loaded = loadFromDisk(context.applicationContext)
            cachedRules = loaded
            return loaded
        }
    }

    fun getLastUpdatedAt(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getLong(KEY_LAST_MODIFIED, 0L)
        if (stored > 0L) return stored
        val maxRuleTs = getRules(context).maxOfOrNull { it.updatedAt } ?: 0L
        val maxTombstoneTs = readDeletedMap(context.applicationContext).values.maxOrNull() ?: 0L
        return maxOf(maxRuleTs, maxTombstoneTs)
    }

    fun saveRules(context: Context, rules: List<TtsPronunciationRule>, notifySync: Boolean = true) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val cleaned = rules
            .mapNotNull { rule ->
                val p = rule.pattern.trim()
                if (p.isEmpty()) null else rule.copy(pattern = p, updatedAt = if (rule.updatedAt > 0L) rule.updatedAt else now)
            }
        synchronized(lock) {
            cachedRules = cleaned
            writeToDisk(appCtx, cleaned)
            if (notifySync) {
                appCtx.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_LAST_MODIFIED, now)
                    .apply()
            }
        }
        if (notifySync) {
            SyncOutboxManager.markTtsDictionaryDirty(appCtx, now)
            runCatching {
                com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
            }
        }
        SettingsManager.notifyTtsChanged()
    }

    fun upsertRule(context: Context, rule: TtsPronunciationRule): List<TtsPronunciationRule> {
        val trimmedPattern = rule.pattern.trim()
        if (trimmedPattern.isEmpty()) return getRules(context)
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val normalized = rule.copy(pattern = trimmedPattern, updatedAt = now)
        val current = getRules(appCtx).toMutableList()
        val idx = current.indexOfFirst { it.id == normalized.id }
        if (idx >= 0) {
            current[idx] = normalized
        } else {
            current.add(0, normalized)
        }
        synchronized(lock) {
            val tombstones = readDeletedMap(appCtx).toMutableMap()
            if (tombstones.remove(normalized.id) != null) {
                writeDeletedMap(appCtx, tombstones, now)
            }
        }
        saveRules(appCtx, current, notifySync = true)
        return current
    }

    fun toggleRule(context: Context, ruleId: String): List<TtsPronunciationRule> {
        val now = System.currentTimeMillis()
        val updated = getRules(context).map { rule ->
            if (rule.id == ruleId) rule.copy(enabled = !rule.enabled, updatedAt = now) else rule
        }
        saveRules(context, updated, notifySync = true)
        return updated
    }

    fun deleteRule(context: Context, ruleId: String): List<TtsPronunciationRule> {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val current = getRules(appCtx)
        val existed = current.any { it.id == ruleId }
        val updated = current.filterNot { it.id == ruleId }
        if (existed) {
            synchronized(lock) {
                val tombstones = readDeletedMap(appCtx).toMutableMap()
                tombstones[ruleId] = now
                writeDeletedMap(appCtx, tombstones, now)
            }
        }
        saveRules(appCtx, updated, notifySync = true)
        return updated
    }

    fun exportSyncBundle(context: Context): SyncTtsDictionaryBundlePayload {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val cutoff = now - TOMBSTONE_RETENTION_MS
        val rules: List<TtsPronunciationRule>
        val tombstones: Map<String, Long>
        synchronized(lock) {
            rules = getRules(appCtx)
            tombstones = readDeletedMap(appCtx).filterValues { it >= cutoff }
        }
        val activePayloads = rules.map { r ->
            TtsRuleSyncPayload(
                id = r.id,
                pattern = r.pattern,
                replacement = r.replacement,
                matchWholeWord = r.matchWholeWord,
                ignoreCase = r.ignoreCase,
                enabled = r.enabled,
                updatedAt = r.updatedAt,
                isDeleted = false
            )
        }
        val tombstonePayloads = tombstones.map { (id, deletedAt) ->
            TtsRuleSyncPayload(
                id = id,
                pattern = "",
                replacement = "",
                matchWholeWord = true,
                ignoreCase = true,
                enabled = false,
                updatedAt = deletedAt,
                isDeleted = true
            )
        }
        val lastMod = maxOf(
            getLastUpdatedAt(appCtx),
            activePayloads.maxOfOrNull { it.updatedAt } ?: 0L,
            tombstonePayloads.maxOfOrNull { it.updatedAt } ?: 0L
        )
        return SyncTtsDictionaryBundlePayload(
            version = 1,
            lastUpdated = if (lastMod > 0L) lastMod else now,
            rules = activePayloads + tombstonePayloads
        )
    }

    /**
     * Merges remote TTS dictionary bundle with local rules and tombstones using LWW per rule ID.
     * Returns Pair(localActiveRulesChanged, remoteNeedsUpload).
     */
    fun mergeRemoteBundle(
        context: Context,
        remote: SyncTtsDictionaryBundlePayload
    ): Pair<Boolean, Boolean> {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val cutoff = now - TOMBSTONE_RETENTION_MS

        var activeChanged = false
        var remoteNeedsUpload = false

        synchronized(lock) {
            val localRules = getRules(appCtx)
            val localTombstones = readDeletedMap(appCtx).filterValues { it >= cutoff }.toMutableMap()

            val localById = localRules.associateBy { it.id }.toMutableMap()
            val localByContentKey = HashMap<String, TtsPronunciationRule>(localRules.size)
            for (r in localRules) {
                localByContentKey[contentKey(r.pattern, r.replacement, r.matchWholeWord, r.ignoreCase)] = r
            }

            val remoteById = LinkedHashMap<String, TtsRuleSyncPayload>()
            for (r in remote.rules) {
                if (r.id.isBlank()) continue
                if (!r.isDeleted && r.pattern.isBlank()) continue
                val prev = remoteById[r.id]
                if (prev == null || r.updatedAt > prev.updatedAt) {
                    remoteById[r.id] = r
                }
            }

            val mergedRules = LinkedHashMap<String, TtsPronunciationRule>()
            val mergedTombstones = LinkedHashMap<String, Long>()
            val consumedLocalIds = HashSet<String>()

            for ((rId, rItem) in remoteById) {
                val contentKeyStr = if (!rItem.isDeleted) {
                    contentKey(rItem.pattern, rItem.replacement, rItem.matchWholeWord, rItem.ignoreCase)
                } else null

                val matchedLocal = localById[rId] ?: contentKeyStr?.let { localByContentKey[it] }
                val localDeletedTs = localTombstones[rId]
                    ?: matchedLocal?.id?.let { localTombstones[it] }
                    ?: 0L

                val effectiveLocalId = matchedLocal?.id ?: rId
                consumedLocalIds.add(effectiveLocalId)

                if (rItem.isDeleted) {
                    val localUpd = matchedLocal?.updatedAt ?: 0L
                    if (matchedLocal != null && localUpd > rItem.updatedAt) {
                        // Local edited after remote deletion -> keep local active rule
                        mergedRules[effectiveLocalId] = matchedLocal
                        remoteNeedsUpload = true
                    } else {
                        if (matchedLocal != null) {
                            activeChanged = true
                        }
                        val delTs = maxOf(rItem.updatedAt, localDeletedTs)
                        if (delTs >= cutoff) {
                            mergedTombstones[effectiveLocalId] = delTs
                        } else {
                            remoteNeedsUpload = true
                        }
                        if (localDeletedTs > rItem.updatedAt) {
                            remoteNeedsUpload = true
                        }
                    }
                } else {
                    if (localDeletedTs > rItem.updatedAt && matchedLocal == null) {
                        // Deleted locally after remote edit
                        if (localDeletedTs >= cutoff) {
                            mergedTombstones[rId] = localDeletedTs
                        }
                        remoteNeedsUpload = true
                    } else if (matchedLocal == null) {
                        val added = TtsPronunciationRule(
                            id = rId,
                            pattern = rItem.pattern.trim(),
                            replacement = rItem.replacement,
                            matchWholeWord = rItem.matchWholeWord,
                            ignoreCase = rItem.ignoreCase,
                            enabled = rItem.enabled,
                            updatedAt = if (rItem.updatedAt > 0L) rItem.updatedAt else now
                        )
                        mergedRules[rId] = added
                        activeChanged = true
                    } else {
                        val canonicalId = if (matchedLocal.id == rId) rId else {
                            remoteNeedsUpload = true
                            rId
                        }
                        if (rItem.updatedAt > matchedLocal.updatedAt) {
                            val updated = TtsPronunciationRule(
                                id = canonicalId,
                                pattern = rItem.pattern.trim(),
                                replacement = rItem.replacement,
                                matchWholeWord = rItem.matchWholeWord,
                                ignoreCase = rItem.ignoreCase,
                                enabled = rItem.enabled,
                                updatedAt = rItem.updatedAt
                            )
                            mergedRules[canonicalId] = updated
                            if (updated != matchedLocal) activeChanged = true
                        } else {
                            val preserved = matchedLocal.copy(id = canonicalId)
                            mergedRules[canonicalId] = preserved
                            if (preserved != matchedLocal) activeChanged = true
                            if (matchedLocal.updatedAt > rItem.updatedAt ||
                                matchedLocal.enabled != rItem.enabled ||
                                matchedLocal.replacement != rItem.replacement
                            ) {
                                remoteNeedsUpload = true
                            }
                        }
                    }
                }
            }

            // Remaining local rules not present in remote
            for (localRule in localRules) {
                if (localRule.id in consumedLocalIds) continue
                mergedRules[localRule.id] = localRule
                remoteNeedsUpload = true
            }

            // Remaining local tombstones not present in remote
            for ((delId, delTs) in localTombstones) {
                if (delId in consumedLocalIds || mergedRules.containsKey(delId)) continue
                if (delTs >= cutoff) {
                    mergedTombstones[delId] = delTs
                    if (!remoteById.containsKey(delId)) {
                        remoteNeedsUpload = true
                    }
                }
            }

            val finalRules = mergedRules.values.toList()
            if (activeChanged || mergedTombstones != localTombstones) {
                cachedRules = finalRules
                writeToDisk(appCtx, finalRules)
                writeDeletedMap(appCtx, mergedTombstones, now)
                val maxTs = maxOf(
                    remote.lastUpdated,
                    finalRules.maxOfOrNull { it.updatedAt } ?: 0L,
                    mergedTombstones.values.maxOrNull() ?: 0L
                )
                appCtx.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_LAST_MODIFIED, maxTs)
                    .apply()
            }
        }

        if (activeChanged) {
            SettingsManager.notifyTtsChanged()
        }
        return activeChanged to remoteNeedsUpload
    }

    private fun contentKey(
        pattern: String,
        replacement: String,
        matchWholeWord: Boolean,
        ignoreCase: Boolean
    ): String {
        return "${pattern.trim().lowercase()}|$replacement|$matchWholeWord|$ignoreCase"
    }

    private fun readDeletedMap(context: Context): Map<String, Long> {
        val prefs = context.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DELETED_RULES, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = LinkedHashMap<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val ts = obj.optLong(id, 0L)
                if (id.isNotBlank() && ts > 0L) {
                    result[id] = ts
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun writeDeletedMap(context: Context, map: Map<String, Long>, cutoffRefNow: Long) {
        val cutoff = cutoffRefNow - TOMBSTONE_RETENTION_MS
        val obj = JSONObject()
        for ((id, ts) in map) {
            if (id.isNotBlank() && ts >= cutoff) {
                obj.put(id, ts)
            }
        }
        context.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DELETED_RULES, obj.toString())
            .apply()
    }

    fun normalizeForSpeech(
        displayText: String,
        rules: List<TtsPronunciationRule>,
        isSmartCleanupEnabled: Boolean = true
    ): String {
        if (displayText.isBlank()) return ""
        var text = displayText

        if (isSmartCleanupEnabled) {
            text = applySmartCleanup(text)
        }

        val activeRules = rules
            .filter { it.enabled && it.pattern.isNotBlank() }
            .sortedByDescending { it.pattern.length }

        for (rule in activeRules) {
            val escapedPattern = Regex.escape(rule.pattern)
            val regexPattern = if (rule.matchWholeWord) {
                """(?<![\p{L}\p{N}_])$escapedPattern(?![\p{L}\p{N}_])"""
            } else {
                escapedPattern
            }
            val options = if (rule.ignoreCase) {
                setOf(RegexOption.IGNORE_CASE)
            } else {
                emptySet()
            }
            val regex = runCatching { Regex(regexPattern, options) }.getOrNull() ?: continue
            val replacement = Regex.escapeReplacement(rule.replacement)
            text = regex.replace(text, replacement)
        }

        text = text.replace(MULTI_SPACE_REGEX, " ").trim()
        return if (text.any { it.isLetterOrDigit() }) text else ""
    }

    private fun applySmartCleanup(input: String): String {
        var text = input

        // 1. Remove inline footnote markers: [1], [12], [1, 2], [*], {1}, ^1, unicode superscripts
        text = BRACKET_FOOTNOTE_REGEX.replace(text, "")
        text = BRACE_FOOTNOTE_REGEX.replace(text, "")
        text = CARET_FOOTNOTE_REGEX.replace(text, "")
        text = SUPERSCRIPT_DIGITS_REGEX.replace(text, "")

        // 2. Smooth out Cyrillic & Latin initials (e.g. "А. С. Пушкин" -> "А С Пушкин")
        text = INITIAL_PAIR_REGEX.replace(text, "$1 ")
        text = INITIAL_BEFORE_WORD_REGEX.replace(text, "$1 ")

        // 3. Literary & scientific abbreviations (Russian + common English)
        text = REGEX_I_T_D.replace(text, "и так далее")
        text = REGEX_T_D.replace(text, "так далее")
        text = REGEX_I_T_P.replace(text, "и тому подобное")
        text = REGEX_T_P.replace(text, "тому подобное")
        text = REGEX_T_E.replace(text, "то есть")
        text = REGEX_T_K.replace(text, "так как")
        text = REGEX_T_N.replace(text, "так называемый")
        text = REGEX_I_DR.replace(text, "и другие")
        text = REGEX_I_PR.replace(text, "и прочее")
        text = REGEX_DO_N_E.replace(text, "до нашей эры")
        text = REGEX_N_E.replace(text, "нашей эры")
        text = REGEX_STR.replace(text, "страница ")
        text = REGEX_PAGE_SHORT.replace(text, "страница ")
        text = REGEX_GLAVA.replace(text, "глава ")
        text = REGEX_RIS.replace(text, "рисунок ")
        text = REGEX_PRIM.replace(text, "примечание")
        text = REGEX_SM.replace(text, "смотри")
        text = REGEX_SR.replace(text, "сравни")
        text = REGEX_YEARS_RANGE.replace(text) { m -> "${m.groupValues[1]} годы" }
        text = REGEX_YEAR_SINGLE.replace(text) { m -> "${m.groupValues[1]} год" }
        text = REGEX_TYS.replace(text, "тысяч")
        text = REGEX_MLN.replace(text, "миллионов")
        text = REGEX_MLRD.replace(text, "миллиардов")
        text = REGEX_EN_EG.replace(text, "for example")
        text = REGEX_EN_IE.replace(text, "that is")
        text = REGEX_EN_ETC.replace(text, "and so on")

        // 4. Roman numerals with century / structural markers & multi-char Roman numerals
        text = REGEX_ROMAN_CENTURY_RANGE.replace(text) { m ->
            val r1 = romanToInt(m.groupValues[1])
            val r2 = romanToInt(m.groupValues[2])
            if (r1 != null && r2 != null) "$r1–$r2 века" else m.value
        }
        text = REGEX_ROMAN_CENTURY_SINGLE.replace(text) { m ->
            val r = romanToInt(m.groupValues[1])
            val unit = m.groupValues[2]
            val expandedUnit = when {
                unit.startsWith("вв", ignoreCase = true) -> "века"
                unit.equals("в.", ignoreCase = true) -> "век"
                else -> unit
            }
            if (r != null) "$r $expandedUnit" else m.value
        }
        text = REGEX_ROMAN_AFTER_LABEL.replace(text) { m ->
            val prefix = m.groupValues[1]
            val r = romanToInt(m.groupValues[2])
            if (r != null) "$prefix $r" else m.value
        }
        text = REGEX_STANDALONE_MULTI_ROMAN.replace(text) { m ->
            romanToInt(m.value)?.toString() ?: m.value
        }

        // 5. Clean up decorative scene separators & repeated punctuation
        text = DECORATIVE_STARS_REGEX.replace(text, " ")
        text = MULTI_DOTS_REGEX.replace(text, "…")
        text = SPACE_BEFORE_PUNCT_REGEX.replace(text, "$1")

        return text.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun romanToInt(raw: String): Int? {
        if (raw.isEmpty()) return null
        val s = raw.uppercase()
        if (!VALID_ROMAN_REGEX.matches(s)) return null
        var total = 0
        var prev = 0
        for (i in s.length - 1 downTo 0) {
            val v = when (s[i]) {
                'I' -> 1
                'V' -> 5
                'X' -> 10
                'L' -> 50
                else -> return null
            }
            if (v < prev) total -= v else total += v
            prev = v
        }
        return total.takeIf { it in 1..49 }
    }

    private fun loadFromDisk(context: Context): List<TtsPronunciationRule> {
        val file = File(context.filesDir, RULES_FILE_NAME)
        if (!file.exists()) return emptyList()
        val fallbackTs = context.getSharedPreferences(SYNC_META_PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_MODIFIED, 0L)
            .takeIf { it > 0L }
            ?: file.lastModified().takeIf { it > 0L }
            ?: System.currentTimeMillis()
        return runCatching {
            val raw = file.readText()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pattern = obj.optString("pattern").trim()
                    if (pattern.isEmpty()) continue
                    val upd = obj.optLong("updatedAt", 0L).takeIf { it > 0L } ?: fallbackTs
                    add(
                        TtsPronunciationRule(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            pattern = pattern,
                            replacement = obj.optString("replacement"),
                            matchWholeWord = obj.optBoolean("matchWholeWord", true),
                            ignoreCase = obj.optBoolean("ignoreCase", true),
                            enabled = obj.optBoolean("enabled", true),
                            updatedAt = upd
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeToDisk(context: Context, rules: List<TtsPronunciationRule>) {
        runCatching {
            val arr = JSONArray()
            for (rule in rules) {
                arr.put(
                    JSONObject().apply {
                        put("id", rule.id)
                        put("pattern", rule.pattern)
                        put("replacement", rule.replacement)
                        put("matchWholeWord", rule.matchWholeWord)
                        put("ignoreCase", rule.ignoreCase)
                        put("enabled", rule.enabled)
                        put("updatedAt", rule.updatedAt)
                    }
                )
            }
            val file = File(context.filesDir, RULES_FILE_NAME)
            val tmp = File(context.filesDir, "$RULES_FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val SPACE_BEFORE_PUNCT_REGEX = Regex("""\s+([,.;:!?…])""")
    private val BRACKET_FOOTNOTE_REGEX = Regex("""\[\s*(?:\d+(?:\s*[-–—,]\s*\d+)*|\*+)\s*\]""")
    private val BRACE_FOOTNOTE_REGEX = Regex("""\{\s*\d+\s*\}""")
    private val CARET_FOOTNOTE_REGEX = Regex("""(?<=[\p{L}\p{N}.,!?;:»"')\]])\^\d+""")
    private val SUPERSCRIPT_DIGITS_REGEX = Regex("""[\u00B9\u00B2\u00B3\u2070-\u2079]+""")
    private val DECORATIVE_STARS_REGEX = Regex("""(?:\*\s*){3,}""")
    private val MULTI_DOTS_REGEX = Regex("""\.{3,}""")

    private val INITIAL_PAIR_REGEX = Regex("""(?<![\p{L}])([А-ЯЁA-Z])\.\s*(?=[А-ЯЁA-Z]\.)""")
    private val INITIAL_BEFORE_WORD_REGEX = Regex("""(?<![\p{L}])([А-ЯЁA-Z])\.\s+(?=[А-ЯЁA-Z][\p{L}]{2,})""")

    private val REGEX_I_T_D = Regex("""(?<![\p{L}])и\s+т\.\s*д\.""", RegexOption.IGNORE_CASE)
    private val REGEX_T_D = Regex("""(?<![\p{L}])т\.\s*д\.""", RegexOption.IGNORE_CASE)
    private val REGEX_I_T_P = Regex("""(?<![\p{L}])и\s+т\.\s*п\.""", RegexOption.IGNORE_CASE)
    private val REGEX_T_P = Regex("""(?<![\p{L}])т\.\s*п\.""", RegexOption.IGNORE_CASE)
    private val REGEX_T_E = Regex("""(?<![\p{L}])т\.\s*е\.""", RegexOption.IGNORE_CASE)
    private val REGEX_T_K = Regex("""(?<![\p{L}])т\.\s*к\.""", RegexOption.IGNORE_CASE)
    private val REGEX_T_N = Regex("""(?<![\p{L}])т\.\s*н\.""", RegexOption.IGNORE_CASE)
    private val REGEX_I_DR = Regex("""(?<![\p{L}])и\s+др\.""", RegexOption.IGNORE_CASE)
    private val REGEX_I_PR = Regex("""(?<![\p{L}])и\s+пр\.""", RegexOption.IGNORE_CASE)
    private val REGEX_DO_N_E = Regex("""(?<![\p{L}])до\s+н\.\s*э\.""", RegexOption.IGNORE_CASE)
    private val REGEX_N_E = Regex("""(?<![\p{L}])н\.\s*э\.""", RegexOption.IGNORE_CASE)
    private val REGEX_STR = Regex("""(?<![\p{L}])стр\.\s*(?=\d)""", RegexOption.IGNORE_CASE)
    private val REGEX_PAGE_SHORT = Regex("""(?<![\p{L}])с\.\s*(?=\d)""", RegexOption.IGNORE_CASE)
    private val REGEX_GLAVA = Regex("""(?<![\p{L}])гл\.\s*(?=\d|[IVX])""", RegexOption.IGNORE_CASE)
    private val REGEX_RIS = Regex("""(?<![\p{L}])рис\.\s*(?=\d)""", RegexOption.IGNORE_CASE)
    private val REGEX_PRIM = Regex("""(?<![\p{L}])прим\.(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val REGEX_SM = Regex("""(?<![\p{L}])см\.(?=\s)""", RegexOption.IGNORE_CASE)
    private val REGEX_SR = Regex("""(?<![\p{L}])ср\.(?=\s)""", RegexOption.IGNORE_CASE)
    private val REGEX_YEARS_RANGE = Regex("""(\d{3,4})\s*гг\.""", RegexOption.IGNORE_CASE)
    private val REGEX_YEAR_SINGLE = Regex("""(\d{3,4})\s*г\.(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val REGEX_TYS = Regex("""(?<![\p{L}])тыс\.(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val REGEX_MLN = Regex("""(?<![\p{L}])млн\.?(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val REGEX_MLRD = Regex("""(?<![\p{L}])млрд\.?(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val REGEX_EN_EG = Regex("""(?<![\p{L}])e\.g\.""", RegexOption.IGNORE_CASE)
    private val REGEX_EN_IE = Regex("""(?<![\p{L}])i\.e\.""", RegexOption.IGNORE_CASE)
    private val REGEX_EN_ETC = Regex("""(?<![\p{L}])etc\.""", RegexOption.IGNORE_CASE)

    private val VALID_ROMAN_REGEX = Regex("""^(?:X{0,3})(?:IX|IV|V?I{0,3})$""")
    private val REGEX_ROMAN_CENTURY_RANGE = Regex("""(?<![\p{L}\p{N}])([IVX]{1,6})\s*[-–—]\s*([IVX]{1,6})\s+вв\.(?![\p{L}])""")
    private val REGEX_ROMAN_CENTURY_SINGLE = Regex("""(?<![\p{L}\p{N}])([IVX]{1,6})\s+(вв\.|века|веков|веке|век|в\.)(?![\p{L}])""")
    private val REGEX_ROMAN_AFTER_LABEL = Regex(
        """(?<![\p{L}])(глава|том|часть|книга|раздел|акт|сцена|chapter|part|book|volume)\s+([IVX]{1,6})(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val REGEX_STANDALONE_MULTI_ROMAN = Regex(
        """(?<![\p{L}\p{N}])(?:XXX|XX[IVX]{1,4}|X[IVX]{1,4}|IX|VIII|VII|VI|IV|III|II)(?![\p{L}\p{N}])"""
    )
}
