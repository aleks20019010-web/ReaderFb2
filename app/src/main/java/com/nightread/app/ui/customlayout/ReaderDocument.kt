package com.nightread.app.ui.customlayout

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ReaderChapter(
    val chapterIndex: Int,
    val title: String,
    val startOffset: Int,
    val endOffset: Int
)

object ReaderChapterExtractor {

    suspend fun parseChapters(mainText: String): List<ReaderChapter> = withContext(Dispatchers.Default) {
        if (mainText.isEmpty()) return@withContext emptyList()

        val chapters = mutableListOf<ReaderChapter>()
        var currentGlobalOffset = 0
        var chapterStartOffset = 0
        var currentChapterTitle = "Начало книги"
        var chapterIndex = 0
        var hasLinesInCurrentChapter = false
        val length = mainText.length

        while (currentGlobalOffset <= length) {
            val nextNewline = mainText.indexOf('\n', currentGlobalOffset)
            val isLastLine = nextNewline == -1
            val lineEnd = if (isLastLine) length else nextNewline

            val lineStart = currentGlobalOffset
            val lineLength = lineEnd - lineStart
            val line = mainText.substring(lineStart, lineEnd)
            currentGlobalOffset = lineEnd + 1

            var isBlank = true
            for (i in 0 until lineLength) {
                if (!line[i].isWhitespace()) {
                    isBlank = false
                    break
                }
            }
            if (isBlank) continue

            val trimmed = line.trim()
            val isChapterTitle = isChapterHeading(trimmed)

            if (isChapterTitle && hasLinesInCurrentChapter) {
                chapters.add(
                    ReaderChapter(
                        chapterIndex = chapterIndex,
                        title = currentChapterTitle,
                        startOffset = chapterStartOffset,
                        endOffset = lineStart
                    )
                )
                chapterIndex++
                hasLinesInCurrentChapter = false
                chapterStartOffset = lineStart
                currentChapterTitle = stripTags(line).trim().take(60)
                    .ifBlank { "Глава ${chapterIndex + 1}" }
            }

            val wasFirstLine = !hasLinesInCurrentChapter
            hasLinesInCurrentChapter = true

            if (isChapterTitle && wasFirstLine) {
                currentChapterTitle = stripTags(line).trim().take(60)
                    .ifBlank { "Глава ${chapterIndex + 1}" }
            }
        }

        if (hasLinesInCurrentChapter || chapters.isEmpty()) {
            chapters.add(
                ReaderChapter(
                    chapterIndex = chapterIndex,
                    title = currentChapterTitle,
                    startOffset = chapterStartOffset,
                    endOffset = length
                )
            )
        }

        chapters
    }

    private fun isChapterHeading(trimmed: String): Boolean {
        if (trimmed.startsWith("<h1") || trimmed.startsWith("<title") || trimmed.startsWith("[CHAPTER]")) {
            return true
        }
        if (trimmed.startsWith("<h1>") && trimmed.endsWith("</h1>")) {
            return true
        }
        if (trimmed.length < 80) {
            if (trimmed.startsWith("Глава") || trimmed.startsWith("Chapter")) {
                return true
            }
            val dotIdx = trimmed.indexOf('.')
            if (dotIdx > 0) {
                for (i in 0 until dotIdx) {
                    val c = trimmed[i]
                    if (!(c in '0'..'9' || c == 'I' || c == 'V' || c == 'X' || c == 'L' || c == 'C' || c == 'D' || c == 'M')) {
                        return false
                    }
                }
                return true
            }
        }
        return false
    }

    private fun stripTags(input: String): String {
        val sb = StringBuilder()
        var inTag = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '<') {
                inTag = true
                i++
            } else if (c == '>') {
                if (inTag) inTag = false else sb.append(c)
                i++
            } else if (input.startsWith("[CHAPTER]", i)) {
                i += "[CHAPTER]".length
            } else if (input.startsWith("[/CHAPTER]", i)) {
                i += "[/CHAPTER]".length
            } else {
                if (!inTag) sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
