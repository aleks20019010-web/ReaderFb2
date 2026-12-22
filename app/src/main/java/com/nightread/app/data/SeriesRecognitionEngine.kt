package com.nightread.app.data

import java.util.Locale
import java.util.regex.Pattern

object SeriesRecognitionEngine {

    data class SeriesMatch(
        val seriesName: String,
        val seriesIndex: Float?
    )

    private val SERIES_PATTERNS = listOf(
        // e.g. "Series Name #3" or "Series Name 3"
        Pattern.compile("^(.*?)\\s+(?:book|volume|vol|том|книга|часть|part)\\s*#?([0-9]+(?:\\.[0-9]+)?)$", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE),
        // e.g. "Series Name (3)" or "Series Name [3]"
        Pattern.compile("^(.*?)\\s*[\\(\\[](?:book|volume|vol|том|книга|часть|part)?\\s*#?([0-9]+(?:\\.[0-9]+)?)[\\)\\]]$", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE),
        // e.g. "Series Name - 03" or "Series Name #3"
        Pattern.compile("^(.*?)\\s*[-#]\\s*([0-9]+(?:\\.[0-9]+)?)$", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    )

    fun extractSeries(title: String, filename: String? = null): SeriesMatch? {
        val candidates = listOfNotNull(title.trim(), filename?.substringBeforeLast('.')?.trim())
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            for (pattern in SERIES_PATTERNS) {
                val matcher = pattern.matcher(candidate)
                if (matcher.find()) {
                    val rawName = matcher.group(1)?.trim() ?: continue
                    val rawIndex = matcher.group(2)?.toFloatOrNull()
                    if (rawName.length >= 2) {
                        return SeriesMatch(
                            seriesName = cleanSeriesName(rawName),
                            seriesIndex = rawIndex
                        )
                    }
                }
            }
        }
        return null
    }

    private fun cleanSeriesName(name: String): String {
        return name
            .replace(Regex("[-–—:]+$"), "")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    fun applyAutoSeries(book: BookEntity): BookEntity {
        if (!book.series.isNullOrBlank()) return book
        val match = extractSeries(book.title, book.filePath?.substringAfterLast('/'))
        if (match != null) {
            return book.copy(
                series = match.seriesName,
                seriesIndex = match.seriesIndex?.toInt()
            )
        }
        return book
    }
}
