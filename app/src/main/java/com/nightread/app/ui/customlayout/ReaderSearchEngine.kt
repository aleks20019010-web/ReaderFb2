package com.nightread.app.ui.customlayout

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ReaderSearchResult(
    val sourceStartOffset: Int,
    val sourceEndOffset: Int,
    val contextBefore: String,
    val matchedText: String,
    val contextAfter: String
)

class ReaderSearchEngine(private val rawMainText: String) {

    companion object {
        private const val MAX_RESULTS = 300
        private val COMPLETE_MARKUP_OR_HTML_REGEX = Regex(
            "<[^>]*>|\\[/?(?:CHAPTER|ANNOTATION|PROLOGUE|CITE|SUP|NOTE)]",
            RegexOption.IGNORE_CASE
        )
        private val BRACKET_TAG_EXACT_REGEX = Regex(
            "^\\[/?(?:CHAPTER|ANNOTATION|PROLOGUE|CITE|SUP|NOTE)]$",
            RegexOption.IGNORE_CASE
        )
    }

    private fun isInsideMarkupTag(start: Int, end: Int): Boolean {
        // Check if inside <...> HTML tag on the same line
        val backLimit = maxOf(0, start - 600)
        var foundOpenAngle = false
        for (i in (start - 1) downTo backLimit) {
            val c = rawMainText[i]
            if (c == '>' || c == '\n') break
            if (c == '<') {
                foundOpenAngle = true
                break
            }
        }
        if (foundOpenAngle) {
            val fwdLimit = minOf(rawMainText.length, end + 600)
            for (i in end until fwdLimit) {
                val c = rawMainText[i]
                if (c == '<' || c == '\n') break
                if (c == '>') return true
            }
        }

        // Check if inside [CHAPTER] / [ANNOTATION] / etc.
        val bracketBack = maxOf(0, start - 20)
        var openBracketIdx = -1
        for (i in start downTo bracketBack) {
            val c = rawMainText[i]
            if (c == ']' && i < start) break
            if (c == '\n') break
            if (c == '[') {
                openBracketIdx = i
                break
            }
        }
        if (openBracketIdx != -1) {
            val bracketFwd = minOf(rawMainText.length, end + 20)
            for (i in maxOf(openBracketIdx + 1, end - 1) until bracketFwd) {
                val c = rawMainText[i]
                if (c == '[' && i > openBracketIdx) break
                if (c == '\n') break
                if (c == ']') {
                    val token = rawMainText.substring(openBracketIdx, i + 1)
                    if (BRACKET_TAG_EXACT_REGEX.matches(token)) return true
                    break
                }
            }
        }
        return false
    }

    private fun cleanContextBefore(raw: String): String {
        var cleaned = raw
            .replace(COMPLETE_MARKUP_OR_HTML_REGEX, " ")
            .replace(Regex("^[^<\\n]*>"), "")
            .replace(Regex("^[^\\[\\n]*]"), "")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex(" {2,}"), " ")
        if (cleaned.length > 42) {
            val trimmed = cleaned.takeLast(42)
            val spaceIdx = trimmed.indexOf(' ')
            cleaned = if (spaceIdx in 1..14) trimmed.substring(spaceIdx + 1) else trimmed
        }
        return cleaned.trimStart()
    }

    private fun cleanContextAfter(raw: String): String {
        var cleaned = raw
            .replace(COMPLETE_MARKUP_OR_HTML_REGEX, " ")
            .replace(Regex("<[^>\\n]*$"), "")
            .replace(Regex("\\[[^\\]\\n]*$"), "")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex(" {2,}"), " ")
        if (cleaned.length > 42) {
            val trimmed = cleaned.take(42)
            val spaceIdx = trimmed.lastIndexOf(' ')
            cleaned = if (spaceIdx >= 26) trimmed.substring(0, spaceIdx) else trimmed
        }
        return cleaned.trimEnd()
    }

    suspend fun search(
        query: String,
        ignoreCase: Boolean = true
    ): List<ReaderSearchResult> = withContext(Dispatchers.Default) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return@withContext emptyList()

        val results = mutableListOf<ReaderSearchResult>()
        var currentIndex = 0
        val step = maxOf(1, trimmedQuery.length)

        while (currentIndex < rawMainText.length && results.size < MAX_RESULTS) {
            val index = rawMainText.indexOf(trimmedQuery, currentIndex, ignoreCase = ignoreCase)
            if (index == -1) break

            val startOffset = index
            val endOffset = index + trimmedQuery.length

            if (isInsideMarkupTag(startOffset, endOffset)) {
                currentIndex = endOffset
                continue
            }

            val contextBeforeStart = maxOf(0, startOffset - 70)
            val contextAfterEnd = minOf(rawMainText.length, endOffset + 70)

            val contextBefore = cleanContextBefore(rawMainText.substring(contextBeforeStart, startOffset))
            val matchedText = rawMainText.substring(startOffset, endOffset).replace('\n', ' ')
            val contextAfter = cleanContextAfter(rawMainText.substring(endOffset, contextAfterEnd))

            results.add(
                ReaderSearchResult(
                    sourceStartOffset = startOffset,
                    sourceEndOffset = endOffset,
                    contextBefore = contextBefore,
                    matchedText = matchedText,
                    contextAfter = contextAfter
                )
            )

            currentIndex = startOffset + step
        }

        results
    }
}
