package com.nightread.app.data

import java.util.Locale
import kotlin.math.abs

/**
 * Extracts and resolves short textual anchors around a reading position so progress,
 * bookmarks, and notes survive small character-offset shifts between parsers or book editions.
 */
object ReadingPositionAnchorHelper {

    private val MARKER_REGEX = Regex(
        """\[/?(?:CHAPTER|ANNOTATION)]|<[^>]+>|@@NR_SAFE_\d+@@""",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun extractSnippet(text: String, charOffset: Int, maxLength: Int = 60): String {
        if (text.isBlank()) return ""
        val safeOffset = charOffset.coerceIn(0, text.length)
        var start = safeOffset
        if (start > 0 && start < text.length) {
            val nextClose = text.indexOf('>', start)
            val nextOpen = text.indexOf('<', start)
            if (nextClose in start until (start + 48) && (nextOpen < 0 || nextClose < nextOpen)) {
                val prevOpen = text.lastIndexOf('<', start - 1)
                if (prevOpen >= 0 && start - prevOpen < 48) {
                    start = (nextClose + 1).coerceAtMost(text.length)
                }
            }
        }
        val end = (start + 240).coerceAtMost(text.length)
        val cleaned = cleanReadableText(text.substring(start, end))
        if (cleaned.length >= 18) {
            return cleaned.take(maxLength).trim()
        }
        val widerStart = (safeOffset - 250).coerceAtLeast(0)
        val widerEnd = (safeOffset + 400).coerceAtMost(text.length)
        return cleanReadableText(text.substring(widerStart, widerEnd)).take(maxLength).trim()
    }

    fun extractSnippetFromCacheOrPrefs(
        context: ContextHolder,
        sha1: String,
        charOffset: Int
    ): String {
        val raw = ReaderDocumentCache.getRawContent(sha1)
        if (!raw.isNullOrBlank()) {
            return extractSnippet(raw, charOffset)
        }
        return ""
    }

    fun getLastAnchorSnippet(context: android.content.Context, sha1: String): String {
        if (sha1.isBlank()) return ""
        return context.applicationContext
            .getSharedPreferences("reader_prefs", android.content.Context.MODE_PRIVATE)
            .getString("book_anchor_snippet_$sha1", "")
            ?.trim()
            .orEmpty()
    }

    fun saveLastAnchorSnippet(context: android.content.Context, sha1: String, snippet: String) {
        if (sha1.isBlank() || snippet.isBlank()) return
        context.applicationContext
            .getSharedPreferences("reader_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("book_anchor_snippet_$sha1", snippet.take(80))
            .apply()
    }

    fun cleanReadableText(raw: String): String {
        if (raw.isBlank()) return ""
        return MARKER_REGEX.replace(raw, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    /**
     * Resolves the closest matching raw character offset inside [mainText] using [anchorSnippet],
     * falling back to proportionally scaled [expectedOffset] when no reliable match is found.
     */
    fun resolveOffsetWithAnchor(
        mainText: String,
        expectedOffset: Int,
        totalChars: Int,
        anchorSnippet: String?
    ): Int {
        if (mainText.isEmpty()) return expectedOffset.coerceAtLeast(0)

        val scaledExpected = if (totalChars > 0 && abs(totalChars - mainText.length) > 120) {
            ((expectedOffset.toLong() * mainText.length.toLong()) / totalChars.toLong()).toInt()
        } else {
            expectedOffset
        }.coerceIn(0, mainText.length)

        val needleFull = normalizeForSearch(cleanReadableText(anchorSnippet.orEmpty()))
        if (needleFull.length < 12) {
            return scaledExpected
        }

        val radius = maxOf(25_000, mainText.length / 10)
        val windowStart = (scaledExpected - radius).coerceAtLeast(0)
        val windowEnd = (scaledExpected + radius).coerceAtMost(mainText.length)
        val windowRaw = mainText.substring(windowStart, windowEnd)

        val (normWindow, rawIndexMap) = normalizeWithRawMap(windowRaw)
        if (normWindow.isEmpty()) return scaledExpected

        val needleCandidates = listOfNotNull(
            needleFull.take(48).takeIf { it.length >= 12 },
            needleFull.take(28).takeIf { it.length >= 12 },
            if (needleFull.length > 26) needleFull.substring(needleFull.length / 4, minOf(needleFull.length, needleFull.length / 4 + 24)) else null
        ).distinct()

        for (needle in needleCandidates) {
            val matchIndices = mutableListOf<Int>()
            var searchFrom = 0
            while (true) {
                val found = normWindow.indexOf(needle, startIndex = searchFrom)
                if (found < 0) break
                matchIndices.add(found)
                searchFrom = found + maxOf(1, needle.length / 2)
                if (matchIndices.size >= 16) break
            }
            if (matchIndices.isNotEmpty()) {
                val bestNormIdx = matchIndices.minByOrNull { normIdx ->
                    val rawPos = windowStart + rawIndexMap[normIdx]
                    abs(rawPos - scaledExpected)
                }!!
                return (windowStart + rawIndexMap[bestNormIdx]).coerceIn(0, mainText.length)
            }
        }

        return scaledExpected
    }

    private fun normalizeForSearch(raw: String): String {
        val sb = StringBuilder(raw.length)
        var lastWasSpace = true
        for (ch in raw) {
            val lower = when (ch) {
                'ё', 'Ё' -> 'е'
                else -> ch.lowercaseChar()
            }
            if (lower.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(lower)
                lastWasSpace = false
            }
        }
        return sb.toString().trim()
    }

    private fun normalizeWithRawMap(raw: String): Pair<String, IntArray> {
        val sb = StringBuilder(raw.length)
        val rawMap = IntArray(raw.length)
        var mappedLen = 0
        var i = 0
        var lastWasSpace = true
        while (i < raw.length) {
            val c = raw[i]
            if (c == '<') {
                val close = raw.indexOf('>', i + 1)
                if (close in (i + 1) until minOf(raw.length, i + 120)) {
                    i = close + 1
                    continue
                }
            }
            if (c == '[' && (raw.startsWith("[CHAPTER]", i, ignoreCase = true) ||
                    raw.startsWith("[/CHAPTER]", i, ignoreCase = true) ||
                    raw.startsWith("[ANNOTATION]", i, ignoreCase = true) ||
                    raw.startsWith("[/ANNOTATION]", i, ignoreCase = true))
            ) {
                val close = raw.indexOf(']', i + 1)
                if (close > i) {
                    i = close + 1
                    continue
                }
            }
            if (c == '@' && raw.startsWith("@@NR_SAFE_", i)) {
                val close = raw.indexOf("@@", i + 10)
                if (close in (i + 10) until minOf(raw.length, i + 32)) {
                    i = close + 2
                    continue
                }
            }

            val lower = when (c) {
                'ё', 'Ё' -> 'е'
                else -> c.lowercaseChar()
            }
            if (lower.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append(' ')
                    rawMap[mappedLen++] = i
                    lastWasSpace = true
                }
            } else {
                sb.append(lower)
                rawMap[mappedLen++] = i
                lastWasSpace = false
            }
            i++
        }
        return sb.toString() to rawMap.copyOf(mappedLen)
    }

    // Marker object for static call clarity
    object ContextHolder
}
